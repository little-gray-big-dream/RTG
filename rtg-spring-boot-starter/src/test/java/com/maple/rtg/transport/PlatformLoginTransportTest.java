package com.maple.rtg.transport;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = GameTransportTest.App.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"rtg.transport.enabled=true", "rtg.transport.port=0"})
class PlatformLoginTransportTest {
    static HttpServer platform;
    @Autowired ObjectMapper json;
    @Autowired GameListener listener;
    @LocalServerPort int springPort;

    @DynamicPropertySource
    static void configurePlatform(DynamicPropertyRegistry registry) throws IOException {
        platform = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        platform.createContext("/game/getUserInfo", exchange -> {
            var reply = "{\"code\":0,\"data\":{\"userId\":42,\"nickname\":\"moon\"}}".getBytes(StandardCharsets.UTF_8);
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, reply.length);
                exchange.getResponseBody().write(reply);
            }
        });
        platform.start();
        registry.add("rtg.platform.base-url", () -> "http://127.0.0.1:" + platform.getAddress().getPort());
    }

    @AfterAll static void stopPlatform() { platform.stop(0); }

    JsonNode event(GameTransportTest.Client client, String expected) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (true) {
            String raw = client.messages.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            assertNotNull(raw, expected);
            var message = json.readTree(raw);
            if (message.path("type").asText().equals(expected)) return message;
            assertNotEquals("error", message.path("type").asText(), raw);
        }
    }

    @Test void platformAccountReclaimsSameSeatAcrossTheTwoListeners() throws Exception {
        try (var original = new GameTransportTest.Client(springPort); var back = new GameTransportTest.Client(listener.port())) {
            original.ws.sendText("{\"op\":\"create\",\"game\":\"wire\"}", true).join();
            assertEquals("LOGIN_REQUIRED", event(original, "error").path("code").asText());
            original.ws.sendText("{\"op\":\"login\",\"gameId\":1,\"token\":\"test\",\"appKey\":\"arcade\"}", true).join();
            var login = event(original, "login");
            original.ws.sendText("{\"op\":\"create\",\"game\":\"wire\"}", true).join();
            var joined = event(original, "joined");
            back.ws.sendText(json.writeValueAsString(Map.of("op", "relogin", "onlineToken", login.get("onlineToken").asText())), true).join();
            assertEquals("REPLACED", event(original, "logout").path("reason").asText());
            assertEquals(login.get("playerId"), event(back, "login").get("playerId"));
            var recovered = event(back, "joined");
            assertEquals(joined.get("room"), recovered.get("room"));
            assertEquals(joined.get("you"), recovered.get("you"));
            assertNotEquals(joined.get("token"), recovered.get("token"));
        }
    }
}
