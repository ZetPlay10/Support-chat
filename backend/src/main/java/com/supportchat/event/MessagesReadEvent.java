package com.supportchat.event;

// readerId a citit mesajele primite in conversatie (cele trimise de ceilalti participanti)
public record MessagesReadEvent(Long conversationId, Long readerId, int count) {
}
