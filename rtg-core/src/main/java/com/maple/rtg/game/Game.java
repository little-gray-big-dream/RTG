package com.maple.rtg.game;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;

/** One match. The room serializes all callbacks, including view generation. */
public interface Game {
    /** Called once, before seats are assigned or the game starts. */
    default void bind(RoomContext room) {}
    /** The actual seat indices in this match, in ascending order. */
    default void start(List<Integer> seats) {}
    void input(int seat, ObjectNode action);
    Object view(int seat);
    boolean finished();

    /** Periodic room callbacks, also available to turn-based games for deadlines and automatic moves. */
    interface Timed extends Game {
        void tick();
    }

    /** A timed game exposed to clients as REALTIME. */
    interface Realtime extends Timed {}

    /** A continuously running table opened by the game server with Rooms.openTable. */
    interface Table extends Realtime {
        void enter(int seat);
        void depart(int seat);
    }

    /** Epoch-aligned rounds shared by tables of the same roulette or slot game. */
    record Round(long id, int elapsedSeconds) {
        public static Round at(long epochMillis, int durationSeconds) {
            if (durationSeconds <= 0) throw new IllegalArgumentException("Expected a positive round duration");
            long seconds = Math.floorDiv(epochMillis, 1000);
            return new Round(Math.floorDiv(seconds, durationSeconds), Math.floorMod(seconds, durationSeconds));
        }
    }
}
