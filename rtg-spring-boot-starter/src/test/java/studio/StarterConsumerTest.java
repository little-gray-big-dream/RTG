package studio;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import rtg.game.Game;
import rtg.game.GameType;
import rtg.game.RuleViolation;
import rtg.room.Rooms;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = StarterConsumerTest.BusinessApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class StarterConsumerTest {
    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class BusinessApp {
        @Bean GameType buzzer() { return new GameType("buzzer", 2, Buzzer::new); }
    }

    static class Buzzer implements Game {
        int winner = -1;
        public void input(int seat, ObjectNode action) { winner = seat; }
        public Object view(int seat) { return winner; }
        public boolean finished() { return winner >= 0; }
    }

    @Test
    void independentAppGetsOwnGameWithoutDemoContent(@Autowired Rooms rooms) {
        assertNotNull(rooms.create("buzzer", event -> {}));
        var error = assertThrows(RuleViolation.class, () -> rooms.create("sprint", event -> {}));
        assertEquals("UNKNOWN_GAME", error.getMessage());
        assertNull(getClass().getClassLoader().getResource("static/index.html"));
    }
}
