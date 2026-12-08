package com.supportchat.service;

import java.time.Instant;
import java.util.List;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.supportchat.dto.ConversationDto;
import com.supportchat.event.ConversationChangedEvent;
import com.supportchat.exception.ConflictException;
import com.supportchat.exception.ForbiddenException;
import com.supportchat.exception.NotFoundException;
import com.supportchat.model.Conversation;
import com.supportchat.model.ConversationStatus;
import com.supportchat.model.Role;
import com.supportchat.repository.ConversationRepository;
import com.supportchat.repository.UserRepository;
import com.supportchat.security.UserPrincipal;

// Rolul e verificat a doua oara aici (@PreAuthorize), indiferent daca apelul vine din REST sau WebSocket;
// apartenenta la conversatie o verifica checkAccess, pentru ca depinde de datele din baza
// Service-urile intorc DTO-uri: cu open-in-view=false, entitatile LAZY nu mai pot fi citite in controller
// Fiecare schimbare publica un ConversationChangedEvent; ChatBroadcaster il trimite pe WebSocket dupa commit
@Service
@Transactional(readOnly = true)
public class ConversationService {

	private final ConversationRepository conversations;
	private final UserRepository users;
	private final ApplicationEventPublisher events;

	public ConversationService(ConversationRepository conversations, UserRepository users,
			ApplicationEventPublisher events) {
		this.conversations = conversations;
		this.users = users;
		this.events = events;
	}

	@Transactional
	@PreAuthorize("hasRole('USER')") // doar clientii deschid conversatii
	public ConversationDto create(UserPrincipal user, String subject) {
		// getReferenceById nu face SELECT: avem nevoie doar de cheia straina
		Conversation c = new Conversation(subject.trim(), users.getReferenceById(user.getId()));
		return changed(conversations.save(c));
	}

	// Clientul isi vede conversatiile deschise, agentul pe cele preluate, adminul pe toate
	@PreAuthorize("isAuthenticated()")
	public List<ConversationDto> myConversations(UserPrincipal user) {
		List<Conversation> result = switch (user.getRole()) {
			case USER -> conversations.findByClientIdOrderByCreatedAtDesc(user.getId());
			case AGENT -> conversations.findByAgentIdOrderByCreatedAtDesc(user.getId());
			case ADMIN -> conversations.findAllByOrderByCreatedAtDesc();
		};
		return result.stream().map(ConversationDto::from).toList();
	}

	@PreAuthorize("hasAnyRole('AGENT', 'ADMIN')")
	public List<ConversationDto> waitingQueue() {
		return conversations.findByStatusOrderByCreatedAtAsc(ConversationStatus.WAITING).stream()
				.map(ConversationDto::from)
				.toList();
	}

	@PreAuthorize("isAuthenticated()")
	public ConversationDto get(Long id, UserPrincipal user) {
		ConversationDto c = ConversationDto.from(find(id));
		if (!canView(c, user)) {
			throw new ForbiddenException("Nu faceti parte din conversatia " + id);
		}
		return c;
	}

	// Cine poate vedea o conversatie (GET, abonarea pe WebSocket si pastrarea abonarii dupa o schimbare):
	// adminul, participantii si agentii, cat timp conversatia asteapta in coada
	public static boolean canView(ConversationDto c, UserPrincipal user) {
		boolean participant = c.client().id().equals(user.getId())
				|| (c.agent() != null && c.agent().id().equals(user.getId()));
		boolean inQueue = user.getRole() == Role.AGENT && c.status() == ConversationStatus.WAITING;
		return user.getRole() == Role.ADMIN || participant || inQueue;
	}

	@Transactional
	@PreAuthorize("hasRole('AGENT')")
	public ConversationDto assign(Long id, UserPrincipal agent) {
		find(id); // 404 daca nu exista
		if (conversations.assignIfWaiting(id, users.getReferenceById(agent.getId())) == 0) {
			throw new ConflictException("Conversatia " + id + " a fost deja preluata sau inchisa");
		}
		return changed(find(id));
	}

	@Transactional
	@PreAuthorize("isAuthenticated()")
	public ConversationDto close(Long id, UserPrincipal user) {
		Conversation c = find(id);
		checkAccess(c, user);
		if (c.getStatus() == ConversationStatus.CLOSED) {
			throw new ConflictException("Conversatia " + id + " este deja inchisa");
		}
		// Entitatea e "managed": modificarile se scriu la commit (dirty checking), fara save()
		c.setStatus(ConversationStatus.CLOSED);
		c.setClosedAt(Instant.now());
		return changed(c);
	}

	private ConversationDto changed(Conversation c) {
		ConversationDto dto = ConversationDto.from(c);
		events.publishEvent(new ConversationChangedEvent(dto));
		return dto;
	}

	Conversation find(Long id) {
		return conversations.findWithParticipantsById(id)
				.orElseThrow(() -> new NotFoundException("Conversatia " + id + " nu exista"));
	}

	// Doar clientul, agentul conversatiei si adminul au acces
	static void checkAccess(Conversation c, UserPrincipal user) {
		if (user.getRole() != Role.ADMIN && !c.hasParticipant(user.getId())) {
			throw new ForbiddenException("Nu faceti parte din conversatia " + c.getId());
		}
	}
}
