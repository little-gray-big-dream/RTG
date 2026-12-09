package rtg.protocol;

/** Common error codes. A game may also return its own rule violation codes. */
public enum RoomError {
    BAD_MESSAGE, UNKNOWN_OP, UNKNOWN_GAME, ALREADY_IN_ROOM, NOT_IN_ROOM,
    ROOM_NOT_FOUND, ROOM_UNAVAILABLE, ROOM_STARTED, ROOM_INACTIVE,
    SEAT_ONLINE, INVALID_TOKEN, INVALID_SEQ
}
