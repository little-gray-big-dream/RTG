package rtg.transport;

import java.util.function.Consumer;
import rtg.protocol.RoomEvent;

public interface GameEndpoint {
    Connection connect(Consumer<RoomEvent> send, Runnable close);

    default Connection connect(Consumer<RoomEvent> send, Runnable close, String remoteIp) {
        return connect(send, close);
    }

    interface Connection {
        void receive(String json);
        void disconnect();
    }
}
