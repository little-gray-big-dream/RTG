package rtg.game;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import example.arcade.games.Sprint;
import example.arcade.games.TicTacToe;

import static org.junit.jupiter.api.Assertions.*;

class GamesTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private ObjectNode move(int cell) {
        return JSON.createObjectNode().put("cell", cell);
    }

    @Test
    void legalTurnsWinAndIllegalMovesLeaveBoardIntact() {
        var game = new TicTacToe();
        assertThrows(RuleViolation.class, () -> game.input(1, move(0)));
        assertThrows(RuleViolation.class, () -> game.input(0, move(9)));
        game.input(0, move(0));
        assertThrows(RuleViolation.class, () -> game.input(1, move(0)));
        game.input(1, move(3));
        game.input(0, move(1));
        game.input(1, move(4));
        game.input(0, move(2));
        assertTrue(game.finished());
        assertEquals(0, JSON.valueToTree(game.view(1)).path("winner").intValue());
    }

    @Test
    void fullBoardCanEndInADraw() {
        var game = new TicTacToe();
        int[] cells = {0, 1, 2, 4, 3, 5, 7, 6, 8};
        for (int i = 0; i < cells.length; i++) game.input(i % 2, move(cells[i]));
        assertTrue(game.finished());
        assertEquals(-1, JSON.valueToTree(game.view(0)).path("winner").intValue());
    }

    @Test
    void sprintChangesPositionOnlyOnServerTicks() {
        var game = new Sprint();
        game.input(1, JSON.createObjectNode().put("boost", true));
        assertEquals(0, JSON.valueToTree(game.view(0)).at("/distance/1").intValue());
        game.tick();
        var state = JSON.valueToTree(game.view(0));
        assertTrue(state.at("/distance/1").intValue() > state.at("/distance/0").intValue());
        for (int i = 0; i < 200 && !game.finished(); i++) game.tick();
        assertTrue(game.finished());
        assertEquals(1, JSON.valueToTree(game.view(0)).path("winner").intValue());
    }
}
