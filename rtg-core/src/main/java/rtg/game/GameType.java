package rtg.game;

import java.util.function.Supplier;

public record GameType(String id, int seats, Supplier<Game> factory) {
    public GameType {
        if (id == null || id.isBlank() || seats < 2 || factory == null) {
            throw new IllegalArgumentException("A game needs an id, two or more seats and a factory");
        }
    }
}
