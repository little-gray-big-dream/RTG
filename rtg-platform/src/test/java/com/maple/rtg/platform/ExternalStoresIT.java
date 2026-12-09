package com.maple.rtg.platform;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import redis.clients.jedis.JedisPooled;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Explicit integration test for disposable external databases. See docs/platform.md. */
class ExternalStoresIT {
    private final ApplicationContextRunner context = new ApplicationContextRunner().withBean(ObjectMapper.class)
            .withConfiguration(AutoConfigurations.of(PlatformAutoConfiguration.class));
    private final String scope = "it-" + UUID.randomUUID();

    @Test
    void mysqlKeysAndLogsSurviveContextRestart() {
        var runner = context.withPropertyValues("rtg.platform.store=jdbc",
                "rtg.platform.data.url=" + System.getenv("RTG_IT_MYSQL_URL"),
                "rtg.platform.log.url=" + System.getenv("RTG_IT_MYSQL_LOG_URL"),
                "rtg.platform.data.username=" + System.getenv("RTG_IT_MYSQL_USER"),
                "rtg.platform.log.username=" + System.getenv("RTG_IT_MYSQL_USER"),
                "rtg.platform.data.password=" + System.getenv().getOrDefault("RTG_IT_MYSQL_PASSWORD",""),
                "rtg.platform.log.password=" + System.getenv().getOrDefault("RTG_IT_MYSQL_PASSWORD",""));
        runner.run(ctx -> {
            var lobby = ctx.getBean(LobbyService.class);
            lobby.serverVersion(scope, "1");
            lobby.serverVersion(scope, "2");
            var config = ctx.getBean(ObjectMapper.class).createObjectNode().put("item","装备");
            lobby.saveConfig(scope, config);
            ctx.getBean(GameLog.class).append(scope, config);
        });
        runner.run(ctx -> {
            var lobby = ctx.getBean(LobbyService.class);
            assertThat(lobby.serverVersions()).containsEntry("ServerInfo:Version:" + scope, "2");
            assertThat(lobby.serverVersion(scope)).isEqualTo("2");
            assertThat(lobby.config(scope).path("item").asText()).isEqualTo("装备");
            assertThat(ctx.getBean(GameLog.class).recent(scope, 5)).hasSize(1);
        });
    }

    @Test
    void redisScanLoadsPersistedVersionsAndPublicClientSupportsGameStructures() {
        var runner = context.withPropertyValues("rtg.platform.store=redis",
                "rtg.platform.redis-url=" + System.getenv("RTG_IT_REDIS_URL"));
        runner.run(ctx -> {
            ctx.getBean(LobbyService.class).serverVersion(scope, "2");
            var redis = ctx.getBean(JedisPooled.class);
            redis.hset(scope + ":items","sword","5");
            redis.zadd(scope + ":rank", 100, "player");
            redis.rpush(scope + ":events", "joined");
            redis.sadd(scope + ":users", "user");
        });
        runner.run(ctx -> {
            var lobby = ctx.getBean(LobbyService.class);
            assertThat(lobby.serverVersions()).containsEntry("ServerInfo:Version:" + scope, "2");
            assertThat(lobby.serverVersion(scope)).isEqualTo("2");
            var redis = ctx.getBean(JedisPooled.class);
            assertThat(redis.hget(scope + ":items", "sword")).isEqualTo("5");
            assertThat(redis.zrank(scope + ":rank", "player")).isZero();
            assertThat(redis.lpop(scope + ":events")).isEqualTo("joined");
            assertThat(redis.smembers(scope + ":users")).containsExactly("user");
        });
    }
}
