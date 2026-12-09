package com.maple.rtg.room;

import com.maple.rtg.protocol.RoomEvent;

/** Enqueue one ordered message for this connection. Must return without waiting for network I/O. */
@FunctionalInterface
public interface Peer {
    void send(RoomEvent message);

    default boolean connected() { return true; }

    /** A verified application identity, or null for a guest. Stable while seated or queued. */
    default String playerId() { return null; }
}
