package com.maple.rtg.platform;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Requires the nacos-it Maven profile and a dedicated config published to the test registry. */
class NacosIT {
    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class FixtureApplication {
        @Bean UserApi users() { return new UserApi(); }
    }

    @RestController
    static class UserApi {
        @GetMapping("/game/getUserInfoById")
        Map<String,?> getUser(@RequestParam long userId) {
            return Map.of("code", 0, "data", Map.of("userId", userId));
        }
    }

    @Test
    void bootImportsRemoteConfigAndCallsRegisteredService() {
        String address = System.getenv("RTG_IT_NACOS_ADDR");
        String service = "rtg-it-" + UUID.randomUUID();
        try (var app = new SpringApplicationBuilder(FixtureApplication.class).run(
                "--server.port=0", "--server.address=127.0.0.1", "--spring.application.name=" + service,
                "--spring.cloud.nacos.config.server-addr=" + address, "--spring.cloud.nacos.discovery.server-addr=" + address,
                "--spring.cloud.nacos.discovery.ip=127.0.0.1", "--spring.config.import=nacos:rtg-it.properties",
                "--rtg.platform.discovery-service=" + service)) {
            assertThat(app.getEnvironment().getProperty("rtg.fixture.marker")).isEqualTo("nacos-test");
            var client = app.getBean(PlatformClient.class);
            await().ignoreExceptions().atMost(20, TimeUnit.SECONDS).untilAsserted(() ->
                    assertThat(client.getUserInfoById(741).at("/data/userId").asInt()).isEqualTo(741));
        }
    }
}
