package com.maple.rtg.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import com.maple.rtg.protocol.RoomEvent;
import com.maple.rtg.transport.GameEndpoint;

final class Client {
    private final WebSocketSession socket;
    private final ObjectMapper json;
    private final ArrayBlockingQueue<Object> outbox = new ArrayBlockingQueue<>(64);
    private final Thread writer;
    final GameEndpoint.Connection session;
    private volatile boolean closing;

    Client(WebSocketSession socket, ObjectMapper json, GameEndpoint endpoint) {
        this.socket = socket;
        this.json = json;
        var remote = socket.getRemoteAddress();
        this.session = endpoint.connect(this::send, this::close, remote == null ? "" : remote.getAddress().getHostAddress());
        this.writer = Thread.ofVirtual().start(this::write);
    }

    private synchronized void send(RoomEvent message) {
        if (!closing && !outbox.offer(message)) {
            closing = true;
            Thread.startVirtualThread(() -> closeSocket(CloseStatus.SESSION_NOT_RELIABLE));
        }
    }

    private synchronized void close() {
        if (closing) return;
        closing = true;
        if (!outbox.offer(CloseStatus.NORMAL)) {
            Thread.startVirtualThread(() -> closeSocket(CloseStatus.SESSION_NOT_RELIABLE));
        }
    }

    private void write() {
        try {
            while (true) {
                var item = outbox.take();
                if (item instanceof CloseStatus status) {
                    closeSocket(status);
                    return;
                }
                socket.sendMessage(new TextMessage(json.writeValueAsString(item)));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException e) {
            closeSocket(CloseStatus.SERVER_ERROR);
        }
    }

    private void closeSocket(CloseStatus status) {
        try { socket.close(status); } catch (IOException ignored) { /* peer disconnected */ }
    }

    void disconnected() {
        closing = true;
        writer.interrupt();
        session.disconnect();
    }
}
