package example.arcade;

import example.arcade.games.Sprint;
import example.arcade.games.TicTacToe;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import rtg.game.GameType;

@SpringBootApplication
public class ArcadeApplication {
    public static void main(String[] args) {
        SpringApplication.run(ArcadeApplication.class, args);
    }

    @Bean GameType ticTacToe() { return new GameType("tic-tac-toe", 2, TicTacToe::new); }
    @Bean GameType sprint() { return new GameType("sprint", 2, Sprint::new); }
}
