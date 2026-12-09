package studio;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import com.maple.rtg.game.Game;
import com.maple.rtg.game.GameType;
import com.maple.rtg.game.RuleViolation;
import com.maple.rtg.room.Rooms;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = StarterConsumerTest.BusinessApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class StarterConsumerTest {
    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class BusinessApp {
        @Bean GameType inputProbe() { return new GameType("input", 2, InputProbe::new); }
        @Bean GameType clockProbe() { return new GameType("clock", 2, ClockProbe::new); }
    }

    static class InputProbe implements Game {
        int inputs;
        public void input(int seat, ObjectNode action) { inputs++; }
        public Object view(int seat) { return inputs; }
        public boolean finished() { return inputs == 2; }
    }

    static class ClockProbe extends InputProbe implements Game.Realtime {
        boolean tickedAfterInput;
        public void tick() { tickedAfterInput = inputs > 0; }
        public boolean finished() { return tickedAfterInput; }
    }

    @Test
    void independentAppGetsOwnGameWithoutDemoContent(@Autowired Rooms rooms) {
        assertNotNull(rooms.create("input", event -> {}));
        var error = assertThrows(RuleViolation.class, () -> rooms.create("unregistered", event -> {}));
        assertEquals("UNKNOWN_GAME", error.getMessage());
        assertNull(getClass().getClassLoader().getResource("static/index.html"));
    }
}
