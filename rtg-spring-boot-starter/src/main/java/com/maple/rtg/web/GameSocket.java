package com.maple.rtg.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import com.maple.rtg.transport.GameEndpoint;

public class GameSocket extends TextWebSocketHandler {
    private static final String CLIENT = Client.class.getName();
    private final ObjectMapper json;
    private final GameEndpoint endpoint;

    public GameSocket(ObjectMapper json, GameEndpoint endpoint) {
        this.json = json;
        this.endpoint = endpoint;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession socket) {
        socket.setTextMessageSizeLimit(8192);
        socket.getAttributes().put(CLIENT, new Client(socket, json, endpoint));
    }

    @Override
    protected void handleTextMessage(WebSocketSession socket, TextMessage msg) throws IOException {
        if (msg.getPayloadLength() > 8192) {
            socket.close(CloseStatus.TOO_BIG_TO_PROCESS);
            return;
        }
        var client = (Client) socket.getAttributes().get(CLIENT);
        if (client != null) client.session.receive(msg.getPayload());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession socket, CloseStatus status) {
        var client = (Client) socket.getAttributes().remove(CLIENT);
        if (client != null) client.disconnected();
    }
}
