package com.supportchat.service;

import java.util.List;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.supportchat.dto.MessageDto;
import com.supportchat.event.MessageSentEvent;
import com.supportchat.event.MessagesReadEvent;
import com.supportchat.exception.ConflictException;
import com.supportchat.exception.ForbiddenException;
import com.supportchat.model.Conversation;
import com.supportchat.model.ConversationStatus;
import com.supportchat.model.Message;
import com.supportchat.repository.MessageRepository;
import com.supportchat.repository.UserRepository;
import com.supportchat.security.UserPrincipal;

@Service
@Transactional(readOnly = true)
public class MessageService {

	private final MessageRepository messages;
	private final UserRepository users;
	private final ConversationService conversationService;
	private final ApplicationEventPublisher events;

	public MessageService(MessageRepository messages, UserRepository users,
			ConversationService conversationService, ApplicationEventPublisher events) {
		this.messages = messages;
		this.users = users;
		this.conversationService = conversationService;
		this.events = events;
	}

	@PreAuthorize("isAuthenticated()")
	public List<MessageDto> history(Long conversationId, UserPrincipal user) {
		ConversationService.checkAccess(conversationService.find(conversationId), user);
		return messages.findByConversationIdOrderBySentAtAsc(conversationId).stream()
				.map(MessageDto::from)
				.toList();
	}

	// Folosit de REST (POST /api/conversations/{id}/messages) si de WebSocket (ChatController);
	// in ambele cazuri mesajul ajunge live la abonati prin MessageSentEvent
	@Transactional
	@PreAuthorize("hasAnyRole('USER', 'AGENT')") // adminul doar citeste
	public MessageDto send(Long conversationId, UserPrincipal user, String content) {
		Conversation c = conversationService.find(conversationId);
		// adminul poate citi, dar nu scrie in conversatiile altora
		if (!c.hasParticipant(user.getId())) {
			throw new ForbiddenException("Nu faceti parte din conversatia " + conversationId);
		}
		if (c.getStatus() == ConversationStatus.CLOSED) {
			throw new ConflictException("Conversatia " + conversationId + " este inchisa");
		}
		Message m = messages.save(new Message(c, users.getReferenceById(user.getId()), content.trim()));
		MessageDto dto = MessageDto.from(m);
		events.publishEvent(new MessageSentEvent(dto));
		return dto;
	}

	@Transactional
	@PreAuthorize("hasAnyRole('USER', 'AGENT')")
	public int markAsRead(Long conversationId, UserPrincipal user) {
		Conversation c = conversationService.find(conversationId);
		if (!c.hasParticipant(user.getId())) {
			throw new ForbiddenException("Nu faceti parte din conversatia " + conversationId);
		}
		Long upToId = messages.lastUnreadId(conversationId, user.getId());
		if (upToId == null) {
			return 0;
		}
		int marked = messages.markAsRead(conversationId, user.getId(), upToId);
		if (marked > 0) {
			events.publishEvent(new MessagesReadEvent(conversationId, user.getId(), upToId));
		}
		return marked;
	}
}
