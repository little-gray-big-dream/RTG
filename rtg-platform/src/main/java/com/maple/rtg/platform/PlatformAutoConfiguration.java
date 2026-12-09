package com.maple.rtg.platform;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.client.RestClient;
import redis.clients.jedis.JedisPooled;

import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

@AutoConfiguration
@EnableScheduling
public class PlatformAutoConfiguration {
    @Bean
    @ConditionalOnProperty("rtg.platform.redis-url")
    @ConditionalOnMissingBean(JedisPooled.class)
    JedisPooled rtgRedis(@Value("${rtg.platform.redis-url}") URI url) { return new JedisPooled(url); }

    private static HikariDataSource pool(Environment env, String role) {
        String prefix = "rtg.platform." + role + ".";
        var pool = new HikariDataSource();
        pool.setPoolName("rtg-platform-" + role);
        pool.setJdbcUrl(env.getRequiredProperty(prefix + "url"));
        pool.setUsername(env.getProperty(prefix + "username"));
        pool.setPassword(env.getProperty(prefix + "password"));
        return pool;
    }

    @Bean
    @ConditionalOnProperty("rtg.platform.data.url")
    HikariDataSource rtgDataSource(Environment env) { return pool(env, "data"); }

    @Bean
    @ConditionalOnProperty("rtg.platform.log.url")
    HikariDataSource rtgLogSource(Environment env) { return pool(env, "log"); }

    @Bean
    @ConditionalOnProperty("rtg.platform.log.url")
    GameLog rtgGameLog(@Qualifier("rtgLogSource") HikariDataSource data, ObjectMapper json) throws SQLException {
        return new GameLog(data, json);
    }

    @Bean
    @ConditionalOnMissingBean(PlatformStore.class)
    PlatformStore rtgPlatformStore(@Value("${rtg.platform.store:memory}") String mode, ObjectProvider<JedisPooled> redis,
                                   @Qualifier("rtgDataSource") ObjectProvider<HikariDataSource> data) throws SQLException {
        return switch (mode) {
            case "memory" -> new MemoryPlatformStore();
            case "redis" -> new RedisPlatformStore(redis.getObject());
            case "jdbc" -> new JdbcPlatformStore(data.getObject());
            default -> throw new IllegalArgumentException("Unknown rtg.platform.store: " + mode);
        };
    }

    @Bean
    @ConditionalOnMissingBean
    LobbyService rtgLobbyService(PlatformStore store, ObjectMapper json, @Value("${rtg.platform.config-dir:}") String path,
                                 @Value("${rtg.platform.server-number:0}") int number) {
        return new LobbyService(store, json, path.isBlank() ? null : Path.of(path), number);
    }

    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnMissingBean
    LobbyController rtgLobbyController(LobbyService lobby, @Value("${rtg.platform.admin-token:}") String token) {
        return new LobbyController(lobby, token);
    }

    @Bean
    PlatformRefresh rtgPlatformRefresh(List<CsvTable<?>> tables, LobbyService lobby, ApplicationEventPublisher events) {
        return new PlatformRefresh(tables, lobby, events);
    }

    private static RestClient http(Environment env) {
        int connect = env.getProperty("rtg.platform.connect-timeout-ms", Integer.class, 3000);
        int read = env.getProperty("rtg.platform.read-timeout-ms", Integer.class, 5000);
        var transport = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(connect)).build();
        var factory = new JdkClientHttpRequestFactory(transport);
        factory.setReadTimeout(Duration.ofMillis(read));
        return RestClient.builder().requestFactory(factory).build();
    }

    @Bean
    @ConditionalOnProperty("rtg.platform.base-url")
    @ConditionalOnMissingBean
    PlatformClient rtgPlatformClient(Environment env, @Value("${rtg.platform.base-url}") URI base) {
        return new PlatformClient(http(env), () -> base);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.cloud.client.discovery.DiscoveryClient")
    @ConditionalOnProperty("rtg.platform.discovery-service")
    static class DiscoveredPlatform {
        @Bean
        @ConditionalOnMissingBean
        PlatformClient rtgDiscoveredClient(DiscoveryClient discovery, Environment env,
                                           @Value("${rtg.platform.discovery-service}") String service) {
            return new PlatformClient(http(env), () -> {
                var instances = discovery.getInstances(service);
                if (instances.isEmpty()) throw new IllegalStateException("No available instances for " + service);
                return instances.get(ThreadLocalRandom.current().nextInt(instances.size())).getUri();
            });
        }
    }
}
