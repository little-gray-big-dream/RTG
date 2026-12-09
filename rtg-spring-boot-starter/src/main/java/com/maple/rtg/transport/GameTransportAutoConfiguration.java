package com.maple.rtg.transport;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
@ConditionalOnProperty(name = "rtg.transport.enabled", havingValue = "true")
public class GameTransportAutoConfiguration {
    @Bean(destroyMethod = "close")
    GameListener rtgGameListener(GameEndpoint endpoint, ObjectMapper json,
                                 @Value("${rtg.transport.host:127.0.0.1}") String host,
                                 @Value("${rtg.transport.port:9000}") int port) {
        return new GameListener(endpoint, json, host, port);
    }
}
