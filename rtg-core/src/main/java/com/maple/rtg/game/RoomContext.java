package com.maple.rtg.game;

/** Read-only information about the room that owns this game instance. */
public interface RoomContext {
    String code();
    /** Matchmaking channel, or null for a room created outside a channel queue. */
    String channel();
    /** Current account id, or null for an empty, unknown or anonymous seat. */
    String playerId(int seat);
}
