package com.maple.rtg.platform;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = PlatformAutoConfiguration.class)
@ConditionalOnBean(PlatformClient.class)
public class ChannelGamesAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    ChannelGames rtgChannelGames(PlatformClient client, ObjectMapper json) { return new ChannelGames(client, json); }
}
