package com.nmu.tripassistant.ws;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.util.UriTemplate;

import java.net.URI;
import java.util.Map;

@Component
public class TripWebSocketHandler extends TextWebSocketHandler {

    private static final UriTemplate TEMPLATE = new UriTemplate("/ws/trip/{taskId}");
    private final TripProgressHub hub;

    public TripWebSocketHandler(TripProgressHub hub) {
        this.hub = hub;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        String taskId = taskId(session);
        if (taskId != null) {
            hub.register(taskId, session);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        String taskId = taskId(session);
        if (taskId != null) {
            hub.unregister(taskId, session);
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        // 进度通道只下行
    }

    private String taskId(WebSocketSession session) {
        URI uri = session.getUri();
        if (uri == null) {
            return null;
        }
        Map<String, String> vars = TEMPLATE.match(uri.getPath());
        return vars.get("taskId");
    }
}
