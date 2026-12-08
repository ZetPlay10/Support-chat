package com.supportchat.websocket;

// Ce primeste browserul pe /topic/... si /user/queue/conversations: {type, payload}
public record RealtimeEvent(String type, Object payload) {

	public static final String MESSAGE_SENT = "MESSAGE_SENT";
	public static final String CONVERSATION_CHANGED = "CONVERSATION_CHANGED";
	public static final String MESSAGES_READ = "MESSAGES_READ";
}
