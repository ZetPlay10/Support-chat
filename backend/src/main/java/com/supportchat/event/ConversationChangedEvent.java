package com.supportchat.event;

import com.supportchat.dto.ConversationDto;

// Conversatie deschisa, preluata de un agent sau inchisa: starea ei noua
public record ConversationChangedEvent(ConversationDto conversation) {
}
