package rtg.room;

import rtg.protocol.RoomEvent;

/** Enqueue one ordered message for this connection. Must return without waiting for network I/O. */
@FunctionalInterface
public interface Peer {
    void send(RoomEvent message);
}
