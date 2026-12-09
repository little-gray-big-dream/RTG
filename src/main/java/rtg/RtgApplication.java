package rtg;

import java.util.List;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;
import rtg.game.GameType;
import rtg.games.Sprint;
import rtg.games.TicTacToe;
import rtg.room.Rooms;

@SpringBootApplication
@EnableScheduling
public class RtgApplication {
    public static void main(String[] args) {
        SpringApplication.run(RtgApplication.class, args);
    }

    @Bean GameType ticTacToe() { return new GameType("tic-tac-toe", 2, TicTacToe::new); }
    @Bean GameType sprint() { return new GameType("sprint", 2, Sprint::new); }
    @Bean Rooms rooms(List<GameType> games) { return new Rooms(games, System::currentTimeMillis); }
}
