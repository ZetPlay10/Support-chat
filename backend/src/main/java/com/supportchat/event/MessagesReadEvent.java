package com.supportchat.event;

// readerId a citit mesajele primite in conversatie (trimise de ceilalti) cu id <= upToMessageId
public record MessagesReadEvent(Long conversationId, Long readerId, Long upToMessageId) {
}
