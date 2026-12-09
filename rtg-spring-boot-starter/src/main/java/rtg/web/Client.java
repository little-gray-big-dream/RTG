package rtg.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import rtg.room.Peer;
import rtg.protocol.RoomEvent;
import rtg.room.Room;

final class Client implements Peer {
    private final WebSocketSession socket;
    private final ObjectMapper json;
    private final ArrayBlockingQueue<RoomEvent> outbox = new ArrayBlockingQueue<>(64);
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Thread writer;
    Room room;

    Client(WebSocketSession socket, ObjectMapper json) {
        this.socket = socket;
        this.json = json;
        this.writer = Thread.ofVirtual().start(this::write);
    }

    @Override
    public void send(RoomEvent message) {
        if (!closed.get() && !outbox.offer(message) && closed.compareAndSet(false, true)) {
            Thread.startVirtualThread(() -> closeSocket(CloseStatus.SESSION_NOT_RELIABLE));
        }
    }

    private void write() {
        try {
            while (!closed.get()) {
                var message = outbox.take();
                socket.sendMessage(new TextMessage(json.writeValueAsString(message)));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException e) {
            closeSocket(CloseStatus.SERVER_ERROR);
        }
    }

    private void closeSocket(CloseStatus status) {
        try {
            socket.close(status);
        } catch (IOException ignored) {
            // A remote disconnect can close the transport first.
        }
    }

    synchronized void disconnected() {
        closed.set(true);
        writer.interrupt();
        if (room != null) room.disconnect(this);
        room = null;
    }

    boolean closed() { return closed.get(); }
}
