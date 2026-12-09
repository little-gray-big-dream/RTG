package example.arcade.games;

import com.fasterxml.jackson.databind.node.ObjectNode;
import rtg.game.Game;
import rtg.game.RuleViolation;

public final class TicTacToe implements Game {
    private static final int[][] LINES = {
            {0,1,2}, {3,4,5}, {6,7,8}, {0,3,6}, {1,4,7}, {2,5,8}, {0,4,8}, {2,4,6}
    };
    private final int[] board = new int[9];
    private int moves;
    private int winner = -1;

    @Override
    public void input(int seat, ObjectNode action) {
        if (finished() || seat != moves % 2) throw new RuleViolation("NOT_YOUR_TURN");
        var cell = action.path("cell");
        if (!cell.isInt() || cell.intValue() < 0 || cell.intValue() >= board.length) {
            throw new RuleViolation("INVALID_CELL");
        }
        if (board[cell.intValue()] != 0) throw new RuleViolation("CELL_OCCUPIED");
        int mark = seat + 1;
        board[cell.intValue()] = mark;
        moves++;
        for (int[] line : LINES) {
            if (board[line[0]] == mark && board[line[1]] == mark && board[line[2]] == mark) {
                winner = seat;
                break;
            }
        }
    }

    public record View(int[] board, int turn, int winner) {}

    @Override public View view(int seat) { return new View(board.clone(), moves % 2, winner); }
    @Override public boolean finished() { return winner >= 0 || moves == board.length; }
}
