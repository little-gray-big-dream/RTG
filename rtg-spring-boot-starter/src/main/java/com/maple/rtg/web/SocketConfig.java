package com.maple.rtg.web;

import java.time.Duration;
import java.util.List;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import com.maple.rtg.room.Rooms;
import com.maple.rtg.game.GameType;

@EnableWebSocket
public class SocketConfig implements WebSocketConfigurer, SchedulingConfigurer {
    private final GameSocket socket;
    private final Rooms rooms;

    private final Duration stepInterval;

    public SocketConfig(GameSocket socket, Rooms rooms, List<GameType> games) {
        this.socket = socket;
        this.rooms = rooms;
        long interval = 100;
        for (var type : games) interval = gcd(interval, type.tickMillis());
        this.stepInterval = Duration.ofMillis(interval);
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(socket, "/ws/v1");
    }

    @Override public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedRateTask(rooms::step, stepInterval);
    }

    private static long gcd(long a, long b) {
        while (b != 0) {
            long remainder = a % b;
            a = b;
            b = remainder;
        }
        return a;
    }
}
