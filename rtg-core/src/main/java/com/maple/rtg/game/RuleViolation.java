package com.maple.rtg.game;

import com.maple.rtg.protocol.RoomError;

/** Stable client-facing error code. */
public final class RuleViolation extends RuntimeException {
    public RuleViolation(RoomError code) {
        this(code.name());
    }

    public RuleViolation(String code) {
        super(code);
    }
}
