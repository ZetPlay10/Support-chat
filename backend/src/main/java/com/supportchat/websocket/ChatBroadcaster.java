package com.supportchat.websocket;

import org.springframework.messaging.simp.SimpMessageSendingOperations;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import com.supportchat.dto.ConversationDto;
import com.supportchat.event.ConversationChangedEvent;
import com.supportchat.event.MessageSentEvent;
import com.supportchat.event.MessagesReadEvent;

// Trimite evenimentele din service-uri catre browsere.
// @TransactionalEventListener (AFTER_COMMIT): trimitem doar ce s-a salvat; daca tranzactia
// face rollback, nimeni nu vede un mesaj care nu exista in baza de date.
@Component
public class ChatBroadcaster {

	static final String QUEUE_TOPIC = "/topic/queue";
	static final String USER_CONVERSATIONS = "/queue/conversations"; // devine /user/queue/conversations

	private final SimpMessageSendingOperations messaging;

	public ChatBroadcaster(SimpMessageSendingOperations messaging) {
		this.messaging = messaging;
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

	// Pagina conversatiei, coada (agentii si adminul) si listele clientului si agentului
	@TransactionalEventListener
	public void onConversationChanged(ConversationChangedEvent event) {
		ConversationDto c = event.conversation();
		RealtimeEvent payload = new RealtimeEvent(RealtimeEvent.CONVERSATION_CHANGED, c);
		messaging.convertAndSend(conversationTopic(c.id()), payload);
		messaging.convertAndSend(QUEUE_TOPIC, payload);
		messaging.convertAndSendToUser(c.client().username(), USER_CONVERSATIONS, payload);
		if (c.agent() != null) {
			messaging.convertAndSendToUser(c.agent().username(), USER_CONVERSATIONS, payload);
		}
	}
}
