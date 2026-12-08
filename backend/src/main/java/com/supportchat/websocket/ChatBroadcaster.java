package com.supportchat.websocket;

import java.security.Principal;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.user.SimpSubscription;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import com.supportchat.dto.ConversationDto;
import com.supportchat.event.ConversationChangedEvent;
import com.supportchat.event.MessageSentEvent;
import com.supportchat.event.MessagesReadEvent;
import com.supportchat.model.ConversationStatus;
import com.supportchat.model.Role;
import com.supportchat.security.UserPrincipal;
import com.supportchat.service.ConversationService;

// Trimite evenimentele din service-uri catre browsere.
// @TransactionalEventListener (AFTER_COMMIT): trimitem doar ce s-a salvat; daca tranzactia
// face rollback, nimeni nu vede un mesaj care nu exista in baza de date.
@Component
public class ChatBroadcaster {

	private static final Logger log = LoggerFactory.getLogger(ChatBroadcaster.class);
	static final String QUEUE_TOPIC = "/topic/queue";
	static final String USER_CONVERSATIONS = "/queue/conversations"; // devine /user/queue/conversations

	private final SimpMessagingTemplate messaging;
	private final SimpUserRegistry users; // cine e conectat acum si la ce e abonat

	public ChatBroadcaster(SimpMessagingTemplate messaging, SimpUserRegistry users) {
		this.messaging = messaging;
		this.users = users;
	}

	static String conversationTopic(Long id) {
		return "/topic/conversations/" + id;
	}

	@TransactionalEventListener
	public void onMessageSent(MessageSentEvent event) {
		messaging.convertAndSend(conversationTopic(event.message().conversationId()),
				new RealtimeEvent(RealtimeEvent.MESSAGE_SENT, event.message()));
	}

	@TransactionalEventListener
	public void onMessagesRead(MessagesReadEvent event) {
		messaging.convertAndSend(conversationTopic(event.conversationId()),
				new RealtimeEvent(RealtimeEvent.MESSAGES_READ, event));
	}

	@TransactionalEventListener
	public void onConversationChanged(ConversationChangedEvent event) {
		ConversationDto c = event.conversation();
		RealtimeEvent full = new RealtimeEvent(RealtimeEvent.CONVERSATION_CHANGED, c);

		// pagina conversatiei: doar abonatii care au trecut de verificarea de la SUBSCRIBE
		messaging.convertAndSend(conversationTopic(c.id()), full);
		revokeLostSubscriptions(c);

		// Coada o vad toti agentii: detalii complete doar cat timp conversatia asteapta (le pot vedea
		// oricum prin REST); dupa preluare / inchidere afla doar ca a iesit din coada
		messaging.convertAndSend(QUEUE_TOPIC, c.status() == ConversationStatus.WAITING ? full
				: new RealtimeEvent(RealtimeEvent.CONVERSATION_CHANGED, Map.of("id", c.id(), "status", c.status())));

		// listele personale: clientul, agentul si adminii conectati (adminul vede toate conversatiile)
		messaging.convertAndSendToUser(c.client().username(), USER_CONVERSATIONS, full);
		if (c.agent() != null) {
			messaging.convertAndSendToUser(c.agent().username(), USER_CONVERSATIONS, full);
		}
		for (SimpUser user : users.getUsers()) {
			UserPrincipal principal = principalOf(user.getPrincipal());
			if (principal != null && principal.getRole() == Role.ADMIN) {
				messaging.convertAndSendToUser(user.getName(), USER_CONVERSATIONS, full);
			}
		}
	}

	// Accesul se verifica la SUBSCRIBE; dupa o schimbare (ex.: alt agent a preluat conversatia din coada)
	// scoatem din broker abonarile celor care nu o mai pot vedea, chiar daca browserul lor nu se dezaboneaza
	private void revokeLostSubscriptions(ConversationDto c) {
		String topic = conversationTopic(c.id());
		for (SimpSubscription subscription : users.findSubscriptions(s -> topic.equals(s.getDestination()))) {
			UserPrincipal principal = principalOf(subscription.getSession().getUser().getPrincipal());
			if (principal != null && ConversationService.canView(c, principal)) {
				continue;
			}
			log.info("Abonare revocata: {} la {}", subscription.getSession().getUser().getName(), topic);
			SimpMessageHeaderAccessor unsubscribe = SimpMessageHeaderAccessor.create(SimpMessageType.UNSUBSCRIBE);
			unsubscribe.setSessionId(subscription.getSession().getId());
			unsubscribe.setSubscriptionId(subscription.getId());
			// brokerul in memorie primeste si mesajele de pe brokerChannel, inclusiv UNSUBSCRIBE
			messaging.getMessageChannel().send(MessageBuilder.createMessage(new byte[0],
					unsubscribe.getMessageHeaders()));
		}
	}

	private static UserPrincipal principalOf(Principal principal) {
		return principal instanceof Authentication auth && auth.getPrincipal() instanceof UserPrincipal user
				? user
				: null;
	}
}
