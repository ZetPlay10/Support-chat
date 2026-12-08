package com.supportchat.websocket;

// Eroare trimisa doar expeditorului, pe /user/queue/errors (aceleasi status/title ca ProblemDetail la REST)
public record StompError(int status, String title, String detail) {
}
