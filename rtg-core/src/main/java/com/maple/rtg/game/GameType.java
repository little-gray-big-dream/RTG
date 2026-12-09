package com.maple.rtg.game;

import java.util.function.Supplier;

public record GameType(String id, int seats, Supplier<Game> factory, int minimumSeats,
                       boolean randomSeating, GameFamily family, long tickMillis) {
    public GameType(String id, int seats, Supplier<Game> factory) {
        this(id, seats, factory, seats, false, GameFamily.CUSTOM, 100);
    }

    public GameType {
        if (id == null || id.isBlank() || minimumSeats < 1 || seats < minimumSeats
                || factory == null || family == null || tickMillis <= 0) {
            throw new IllegalArgumentException("Invalid game id, seating range, factory, family or tick interval");
        }
    }
}
