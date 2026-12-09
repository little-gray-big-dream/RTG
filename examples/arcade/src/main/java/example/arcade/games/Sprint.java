package example.arcade.games;

import com.fasterxml.jackson.databind.node.ObjectNode;
import rtg.game.Game;
import rtg.game.RuleViolation;

public final class Sprint implements Game.Realtime {
    private static final int GOAL = 100;
    private static final int MAX_ENERGY = 12;
    private final int[] distance = new int[2];
    private final int[] energy = {MAX_ENERGY, MAX_ENERGY};
    private final boolean[] boost = new boolean[2];

    @Override
    public void input(int seat, ObjectNode action) {
        if (!action.path("boost").isBoolean()) throw new RuleViolation("INVALID_BOOST");
        boost[seat] = action.get("boost").booleanValue();
    }

    @Override
    public void tick() {
        for (int seat = 0; seat < distance.length; seat++) {
            distance[seat]++;
            if (boost[seat] && energy[seat] > 0) {
                distance[seat] += 2;
                energy[seat]--;
            } else if (!boost[seat]) {
                energy[seat] = Math.min(MAX_ENERGY, energy[seat] + 1);
            }
        }
    }

    public record View(int goal, int[] distance, int[] energy, boolean[] boost, int winner) {}

    @Override
    public View view(int seat) {
        int winner = -1;
        if (finished() && distance[0] != distance[1]) winner = distance[0] > distance[1] ? 0 : 1;
        return new View(GOAL, distance.clone(), energy.clone(), boost.clone(), winner);
    }

    @Override public boolean finished() { return distance[0] >= GOAL || distance[1] >= GOAL; }
}
