package rtg.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;
import rtg.game.GameType;
import rtg.room.Rooms;

@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableScheduling
@Import(SocketConfig.class)
public class RtgAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    Rooms rtgRooms(List<GameType> games) {
        return new Rooms(games, System::currentTimeMillis);
    }

    @Bean
    GameSocket rtgGameSocket(ObjectMapper json, Rooms rooms) {
        return new GameSocket(json, rooms);
    }
}
