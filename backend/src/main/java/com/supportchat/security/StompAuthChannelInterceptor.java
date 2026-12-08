package com.supportchat.security;

import java.security.Principal;
import java.time.Instant;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

import com.supportchat.exception.ForbiddenException;
import com.supportchat.exception.NotFoundException;
import com.supportchat.model.Role;
import com.supportchat.service.ConversationService;

// Securitatea pe WebSocket, pe canalul de intrare (frame-urile trimise de browser):
//   CONNECT   -> token-ul din header-ul STOMP "Authorization: Bearer <jwt>", validat ca la REST;
//                fara token valid trimitem un frame ERROR, dupa care Spring inchide conexiunea;
//                la fel, mai tarziu, daca token-ul sesiunii expira (verificat la fiecare frame)
//   SUBSCRIBE -> fiecare destinatie are regula ei; o abonare nepermisa e ignorata (return null),
//                conexiunea ramane deschisa
//   SEND      -> doar catre /app/** (altfel oricine ar putea publica direct in /topic/...)
// Browserul nu poate pune header-ul Authorization pe handshake-ul WebSocket, de aceea
// token-ul vine in frame-ul CONNECT.
@Component
public class StompAuthChannelInterceptor implements ExecutorChannelInterceptor {

	private static final Logger log = LoggerFactory.getLogger(StompAuthChannelInterceptor.class);
	// cel mult 18 cifre: intra mereu intr-un Long
	private static final Pattern CONVERSATION_TOPIC = Pattern.compile("^/topic/conversations/(\\d{1,18})$");
	// prefixul mesajului din frame-ul ERROR; frontend-ul face logout cand il vede
	static final String UNAUTHENTICATED = "Neautentificat: ";
	private static final String BEARER = "Bearer ";

	private final JwtDecoder jwtDecoder;
	private final JwtUserPrincipalConverter converter = new JwtUserPrincipalConverter();
	private final ConversationService conversations;
	private final MessageChannel clientOutbound;

	// @Lazy: canalul de iesire e creat de aceeasi configurare WebSocket care foloseste acest interceptor
	public StompAuthChannelInterceptor(JwtDecoder jwtDecoder, ConversationService conversations,
			@Lazy @Qualifier("clientOutboundChannel") MessageChannel clientOutbound) {
		this.jwtDecoder = jwtDecoder;
		this.conversations = conversations;
		this.clientOutbound = clientOutbound;
	}

	@Override
	public Message<?> preSend(Message<?> message, MessageChannel channel) {
		StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
		if (accessor == null || accessor.getCommand() == null) {
			return message; // heartbeat
		}
		StompCommand command = accessor.getCommand();
		// STOMP e numele din STOMP 1.2 pentru CONNECT; Spring le trateaza la fel
		if (command == StompCommand.CONNECT || command == StompCommand.STOMP) {
			try {
				// utilizatorul pus aici ramane pe sesiune pentru toate frame-urile urmatoare
				accessor.setUser(authenticate(accessor.getFirstNativeHeader("Authorization")));
				return message;
			} catch (BadCredentialsException ex) {
				reject(accessor.getSessionId(), ex.getMessage());
				return null;
			}
		}
		if (command == StompCommand.DISCONNECT || command == StompCommand.UNSUBSCRIBE) {
			return message;
		}
		Authentication auth = authentication(accessor.getUser());
		if (auth == null) {
			log.warn("{} fara CONNECT autentificat, ignorat", command);
			return null;
		}
		// la REST un token expirat da 401; pe WebSocket inchidem sesiunea pornita cu el
		if (isExpired(auth)) {
			reject(accessor.getSessionId(), "token expirat");
			return null;
		}
		String destination = accessor.getDestination();
		if (command == StompCommand.SUBSCRIBE && !canSubscribe(auth, destination)) {
			log.warn("Abonare refuzata: {} la {}", auth.getName(), destination);
			return null;
		}
		if (command == StompCommand.SEND && (destination == null || !destination.startsWith("/app/"))) {
			log.warn("SEND refuzat: {} catre {}", auth.getName(), destination);
			return null;
		}
		return message;
	}

	private Authentication authenticate(String header) {
		if (header == null || !header.startsWith(BEARER)) {
			throw new BadCredentialsException("lipseste header-ul Authorization: Bearer <token>");
		}
		try {
			// aceeasi verificare ca la REST: semnatura, "exp", "iss", apoi uid + role
			return converter.convert(jwtDecoder.decode(header.substring(BEARER.length())));
		} catch (JwtException ex) {
			throw new BadCredentialsException("token invalid sau expirat", ex);
		}
	}

	// O exceptie aruncata aici ar fi doar scrisa in log (cu setPreserveReceiveOrder), fara raspuns
	// pentru client; de aceea trimitem noi frame-ul ERROR. Dupa un ERROR, Spring inchide conexiunea.
	private void reject(String sessionId, String reason) {
		log.warn("Sesiune WebSocket refuzata ({}): {}", sessionId, reason);
		StompHeaderAccessor error = StompHeaderAccessor.create(StompCommand.ERROR);
		error.setMessage(UNAUTHENTICATED + reason);
		error.setSessionId(sessionId);
		clientOutbound.send(MessageBuilder.createMessage(new byte[0], error.getMessageHeaders()));
	}

	private boolean canSubscribe(Authentication auth, String destination) {
		if (destination == null) {
			return false;
		}
		UserPrincipal user = (UserPrincipal) auth.getPrincipal();
		if (destination.startsWith("/user/queue/")) {
			return true; // fiecare primeste doar ce e trimis pe numele lui
		}
		if (destination.equals("/topic/queue")) {
			return user.getRole() == Role.AGENT || user.getRole() == Role.ADMIN;
		}
		Matcher m = CONVERSATION_TOPIC.matcher(destination);
		if (m.matches()) {
			return canViewConversation(auth, Long.valueOf(m.group(1)));
		}
		return false; // orice alta destinatie (ex.: /queue/... direct) e interzisa
	}

	// Aceleasi reguli ca GET /api/conversations/{id}: apelam chiar ConversationService.get.
	// preSend ruleaza inainte de beforeHandle, deci punem temporar utilizatorul in context
	// ca @PreAuthorize din service sa il gaseasca.
	private boolean canViewConversation(Authentication auth, Long id) {
		SecurityContext previous = SecurityContextHolder.getContext();
		SecurityContextHolder.setContext(contextOf(auth));
		try {
			conversations.get(id, (UserPrincipal) auth.getPrincipal());
			return true;
		} catch (NotFoundException | ForbiddenException | AccessDeniedException ex) {
			return false;
		} finally {
			SecurityContextHolder.setContext(previous);
		}
	}

	// Pentru fiecare frame procesat (ex.: @MessageMapping), pe firul care il proceseaza:
	// @PreAuthorize din service-uri vede utilizatorul sesiunii, ca la REST
	@Override
	public Message<?> beforeHandle(Message<?> message, MessageChannel channel, MessageHandler handler) {
		Authentication auth = authentication(SimpMessageHeaderAccessor.getUser(message.getHeaders()));
		if (auth != null) {
			SecurityContextHolder.setContext(contextOf(auth));
		}
		return message;
	}

	@Override
	public void afterMessageHandled(Message<?> message, MessageChannel channel, MessageHandler handler,
			Exception ex) {
		SecurityContextHolder.clearContext();
	}

	// Credentialele sesiunii sunt chiar JWT-ul de la CONNECT (JwtUserPrincipalConverter)
	private static boolean isExpired(Authentication auth) {
		return auth.getCredentials() instanceof Jwt jwt && jwt.getExpiresAt() != null
				&& Instant.now().isAfter(jwt.getExpiresAt());
	}

	private static Authentication authentication(Principal principal) {
		return principal instanceof Authentication auth && auth.getPrincipal() instanceof UserPrincipal
				? auth
				: null;
	}

	private static SecurityContext contextOf(Authentication auth) {
		SecurityContext context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(auth);
		return context;
	}
}
