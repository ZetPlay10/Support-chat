package com.supportchat.event;

import com.supportchat.dto.MessageDto;

// Un mesaj nou a fost salvat (din REST sau din WebSocket)
public record MessageSentEvent(MessageDto message) {
}
