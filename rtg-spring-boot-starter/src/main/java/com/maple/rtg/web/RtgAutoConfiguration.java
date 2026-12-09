package com.maple.rtg.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.EnableScheduling;
import com.maple.rtg.game.GameType;
import com.maple.rtg.room.Rooms;
import com.maple.rtg.platform.LobbyService;
import com.maple.rtg.platform.PlatformClient;
import com.maple.rtg.platform.PlatformAutoConfiguration;
import com.maple.rtg.game.RuleViolation;
import com.maple.rtg.session.ClientCommand;
import com.maple.rtg.session.PlatformAuthenticator;
import com.maple.rtg.session.PlayerAuthenticator;
import com.maple.rtg.session.SessionGateway;
import com.maple.rtg.transport.GameEndpoint;

@AutoConfiguration(after = PlatformAutoConfiguration.class)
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
    @ConditionalOnMissingBean
    @ConditionalOnBean(PlatformClient.class)
    PlayerAuthenticator rtgAuthenticator(PlatformClient client, ObjectMapper json) {
        return new PlatformAuthenticator(client, json);
    }

    @Bean
    SessionGateway rtgGateway(Rooms rooms, ObjectMapper json, Optional<PlayerAuthenticator> authenticator,
                              LobbyService lobby, ApplicationEventPublisher events, List<ClientCommand> extensions,
                              Environment environment) {
        return new SessionGateway(rooms, json, authenticator.orElse((request, ip) -> {
            throw new RuleViolation("PLATFORM_UNCONFIGURED");
        }), lobby::checkVersion, events, extensions, System::currentTimeMillis,
                environment.getProperty("rtg.session.require-login", Boolean.class, authenticator.isPresent()));
    }

    @Bean
    GameSocket rtgGameSocket(ObjectMapper json, GameEndpoint endpoint) {
        return new GameSocket(json, endpoint);
    }
}
