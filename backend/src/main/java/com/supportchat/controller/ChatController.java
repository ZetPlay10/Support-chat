package com.supportchat.controller;

import java.security.Principal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.handler.annotation.support.MethodArgumentNotValidException;
import org.springframework.messaging.simp.annotation.SendToUser;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.validation.FieldError;

import com.supportchat.dto.SendMessageRequest;
import com.supportchat.exception.ConflictException;
import com.supportchat.exception.ForbiddenException;
import com.supportchat.exception.NotFoundException;
import com.supportchat.security.UserPrincipal;
import com.supportchat.service.MessageService;
import com.supportchat.websocket.StompError;

import jakarta.validation.Valid;

// Mesajele trimise de browser pe WebSocket: SEND /app/conversations/{id}/send {"content": "..."}
// Nu intoarce nimic: mesajul salvat ajunge la toti abonatii prin MessageSentEvent -> ChatBroadcaster.
// Erorile ajung doar la sesiunea care a trimis, pe /user/queue/errors.
@Controller
public class ChatController {

	private static final Logger log = LoggerFactory.getLogger(ChatController.class);
	static final String ERRORS = "/queue/errors"; // devine /user/queue/errors

	private final MessageService messages;

	public ChatController(MessageService messages) {
		this.messages = messages;
	}

	@MessageMapping("/conversations/{id}/send")
	public void send(@DestinationVariable Long id, @Valid @Payload SendMessageRequest request, Principal principal) {
		// aceleasi verificari ca la REST: @PreAuthorize + participant + conversatie deschisa
		messages.send(id, userOf(principal), request.content());
	}

	// broadcast = false: doar sesiunea care a trimis frame-ul, nu toate tab-urile utilizatorului

	@MessageExceptionHandler(MethodArgumentNotValidException.class)
	@SendToUser(destinations = ERRORS, broadcast = false)
	public StompError invalid(MethodArgumentNotValidException ex) {
		FieldError field = ex.getBindingResult() == null ? null : ex.getBindingResult().getFieldError();
		String detail = field != null ? field.getDefaultMessage() : "Verificati campurile trimise";
		return new StompError(HttpStatus.BAD_REQUEST.value(), "Date invalide", detail);
	}

	@MessageExceptionHandler(MessageConversionException.class)
	@SendToUser(destinations = ERRORS, broadcast = false)
	public StompError unreadable(MessageConversionException ex) {
		return new StompError(HttpStatus.BAD_REQUEST.value(), "Date invalide", "Mesajul trebuie sa fie JSON valid");
	}

	@MessageExceptionHandler(NotFoundException.class)
	@SendToUser(destinations = ERRORS, broadcast = false)
	public StompError notFound(NotFoundException ex) {
		return new StompError(HttpStatus.NOT_FOUND.value(), "Resursa inexistenta", ex.getMessage());
	}

	// ForbiddenException: nu face parte din conversatie; AccessDeniedException: @PreAuthorize (ex.: adminul)
	@MessageExceptionHandler({ ForbiddenException.class, AccessDeniedException.class })
	@SendToUser(destinations = ERRORS, broadcast = false)
	public StompError forbidden(RuntimeException ex) {
		String detail = ex instanceof ForbiddenException ? ex.getMessage() : "Rolul dumneavoastra nu are voie";
		return new StompError(HttpStatus.FORBIDDEN.value(), "Acces interzis", detail);
	}

	@MessageExceptionHandler(ConflictException.class)
	@SendToUser(destinations = ERRORS, broadcast = false)
	public StompError conflict(ConflictException ex) {
		return new StompError(HttpStatus.CONFLICT.value(), "Conflict", ex.getMessage());
	}

	@MessageExceptionHandler(Exception.class)
	@SendToUser(destinations = ERRORS, broadcast = false)
	public StompError unexpected(Exception ex) {
		log.error("Eroare neasteptata pe WebSocket", ex);
		return new StompError(HttpStatus.INTERNAL_SERVER_ERROR.value(), "Eroare interna",
				"A aparut o eroare neasteptata");
	}

	// Principal-ul sesiunii e pus de StompAuthChannelInterceptor la CONNECT
	private static UserPrincipal userOf(Principal principal) {
		if (principal instanceof Authentication auth && auth.getPrincipal() instanceof UserPrincipal user) {
			return user;
		}
		throw new AccessDeniedException("Sesiune neautentificata");
	}
}
