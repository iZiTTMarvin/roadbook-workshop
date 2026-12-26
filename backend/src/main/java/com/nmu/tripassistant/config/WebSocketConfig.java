package com.nmu.tripassistant.config;

import com.nmu.tripassistant.ws.AuthHandshakeInterceptor;
import com.nmu.tripassistant.ws.TripWebSocketHandler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

import java.util.Arrays;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final TripWebSocketHandler handler;
    private final AuthHandshakeInterceptor interceptor;
    private final String[] allowedOrigins;

    public WebSocketConfig(TripWebSocketHandler handler,
                           AuthHandshakeInterceptor interceptor,
                           @Value("${trip.cors.origins:http://localhost:5173,http://127.0.0.1:5173}") String origins) {
        this.handler = handler;
        this.interceptor = interceptor;
        this.allowedOrigins = Arrays.stream(origins.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toArray(String[]::new);
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, "/ws/trip/{taskId}")
                .addInterceptors(interceptor)
                .setAllowedOrigins(allowedOrigins);
    }
}
