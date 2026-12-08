package com.supportchat.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import com.supportchat.security.StompAuthChannelInterceptor;

// STOMP peste WebSocket:
//   client -> /app/...   ajunge la metodele @MessageMapping (ChatController)
//   client <- /topic/... mesaje pentru toti abonatii (conversatie, coada de asteptare)
//   client <- /user/queue/... mesaje doar pentru un utilizator (lista lui, erorile lui)
// Autentificarea si verificarea abonarilor le face StompAuthChannelInterceptor.
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

	private final StompAuthChannelInterceptor authInterceptor;
	private final String[] allowedOrigins;

	public WebSocketConfig(StompAuthChannelInterceptor authInterceptor,
			@Value("${app.ws.allowed-origins:http://localhost:5173}") String[] allowedOrigins) {
		this.authInterceptor = authInterceptor;
		this.allowedOrigins = allowedOrigins;
	}

	@Override
	public void registerStompEndpoints(StompEndpointRegistry registry) {
		// Handshake-ul HTTP e permis oricui (SecurityConfig); token-ul se verifica la CONNECT.
		// Originile limiteaza ce site-uri pot deschide conexiunea din browser.
		registry.addEndpoint("/ws").setAllowedOrigins(allowedOrigins);
		// frame-urile unei sesiuni sunt procesate in ordinea sosirii (SUBSCRIBE inainte de SEND)
		registry.setPreserveReceiveOrder(true);
	}

	@Override
	public void configureMessageBroker(MessageBrokerRegistry registry) {
		registry.enableSimpleBroker("/topic", "/queue"); // broker in memorie
		registry.setApplicationDestinationPrefixes("/app");
		registry.setUserDestinationPrefix("/user");
		// mesajele catre o sesiune pleaca in ordinea publicarii (chat-ul ramane in ordine)
		registry.setPreservePublishOrder(true);
	}

	@Override
	public void configureClientInboundChannel(ChannelRegistration registration) {
		registration.interceptors(authInterceptor);
	}
}
