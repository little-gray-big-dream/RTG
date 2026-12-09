package rtg.game;

import com.fasterxml.jackson.databind.node.ObjectNode;

/** One match. The room serializes all callbacks, including view generation. */
public interface Game {
    void input(int seat, ObjectNode action);
    Object view(int seat);
    boolean finished();

    /** Implement this interface for games that advance at 10 steps per second. */
    interface Realtime extends Game {
        void tick();
    }
}
