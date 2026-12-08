package com.supportchat.controller;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.supportchat.dto.ConversationDto;
import com.supportchat.dto.CreateConversationRequest;
import com.supportchat.dto.MessageDto;
import com.supportchat.dto.SendMessageRequest;
import com.supportchat.security.UserPrincipal;
import com.supportchat.service.ConversationService;
import com.supportchat.service.MessageService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

// @RestController: metodele intorc date, transformate automat in JSON
@Tag(name = "Conversatii", description = "Conversatii de suport si mesajele lor")
@RestController
@RequestMapping("/api/conversations")
public class ConversationController {

	private final ConversationService conversations;
	private final MessageService messages;

	public ConversationController(ConversationService conversations, MessageService messages) {
		this.conversations = conversations;
		this.messages = messages;
	}

	@Operation(summary = "Deschide o conversatie noua (USER)")
	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public ConversationDto create(@Valid @RequestBody CreateConversationRequest request,
			@AuthenticationPrincipal UserPrincipal user) {
		return conversations.create(user, request.subject());
	}

	@Operation(summary = "Conversatiile utilizatorului curent")
	@GetMapping
	public List<ConversationDto> myConversations(@AuthenticationPrincipal UserPrincipal user) {
		return conversations.myConversations(user);
	}

	@Operation(summary = "Coada de conversatii in asteptare (AGENT, ADMIN)")
	@GetMapping("/queue")
	public List<ConversationDto> waitingQueue() {
		return conversations.waitingQueue();
	}

	@Operation(summary = "Detaliile unei conversatii")
	@GetMapping("/{id}")
	public ConversationDto get(@PathVariable Long id, @AuthenticationPrincipal UserPrincipal user) {
		return conversations.get(id, user);
	}

	@Operation(summary = "Preia conversatia (AGENT)")
	@PostMapping("/{id}/assign")
	public ConversationDto assign(@PathVariable Long id, @AuthenticationPrincipal UserPrincipal user) {
		return conversations.assign(id, user);
	}

	@Operation(summary = "Inchide conversatia")
	@PostMapping("/{id}/close")
	public ConversationDto close(@PathVariable Long id, @AuthenticationPrincipal UserPrincipal user) {
		return conversations.close(id, user);
	}

	@Operation(summary = "Istoricul mesajelor")
	@GetMapping("/{id}/messages")
	public List<MessageDto> messages(@PathVariable Long id, @AuthenticationPrincipal UserPrincipal user) {
		return messages.history(id, user);
	}

	@Operation(summary = "Trimite un mesaj (USER, AGENT; ADMIN primeste 403)")
	@PostMapping("/{id}/messages")
	@ResponseStatus(HttpStatus.CREATED)
	public MessageDto send(@PathVariable Long id, @Valid @RequestBody SendMessageRequest request,
			@AuthenticationPrincipal UserPrincipal user) {
		return messages.send(id, user, request.content());
	}

	@Operation(summary = "Marcheaza mesajele primite ca citite (USER, AGENT; ADMIN primeste 403)")
	@PostMapping("/{id}/read")
	public Map<String, Integer> markAsRead(@PathVariable Long id, @AuthenticationPrincipal UserPrincipal user) {
		return Map.of("marked", messages.markAsRead(id, user));
	}
}
