package rtg.web;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import rtg.room.Rooms;

@Configuration
@EnableWebSocket
public class SocketConfig implements WebSocketConfigurer {
    private final GameSocket socket;
    private final Rooms rooms;

    public SocketConfig(GameSocket socket, Rooms rooms) {
        this.socket = socket;
        this.rooms = rooms;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(socket, "/ws/v1");
    }

    @Scheduled(fixedRate = 100)
    public void tick() { rooms.step(); }
}
