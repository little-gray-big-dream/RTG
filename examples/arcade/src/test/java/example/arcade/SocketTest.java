package example.arcade;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SocketTest {
    static final ObjectMapper JSON = new ObjectMapper();
    static final HttpClient HTTP = HttpClient.newHttpClient();
    @LocalServerPort int port;

    final class Client implements WebSocket.Listener, AutoCloseable {
        final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        final StringBuilder buffer = new StringBuilder();
        final WebSocket ws = HTTP.newWebSocketBuilder()
                .buildAsync(URI.create("ws://localhost:" + port + "/ws/v1"), this).join();

        public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                messages.add(buffer.toString());
                buffer.setLength(0);
            }
            socket.request(1);
            return null;
        }

        void send(Map<String, ?> command) throws Exception {
            ws.sendText(JSON.writeValueAsString(command), true).join();
        }

        JsonNode until(Predicate<JsonNode> condition) throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (true) {
                var raw = messages.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                assertNotNull(raw, "Timed out waiting for WebSocket event");
                var msg = JSON.readTree(raw);
                if (condition.test(msg)) return msg;
                assertNotEquals("error", msg.path("type").asText(), raw);
            }
        }

        JsonNode event(String type) throws Exception { return until(m -> m.path("type").asText().equals(type)); }
        JsonNode phase(String phase) throws Exception { return until(m -> m.path("phase").asText().equals(phase)); }
        void move(int seq, int cell) throws Exception {
            send(Map.of("op", "input", "seq", seq, "action", Map.of("cell", cell)));
            until(m -> m.path("lastSeq").asInt() == seq);
        }
        public void close() { if (!ws.isOutputClosed()) ws.sendClose(1000, "bye").join(); }
    }

    @Test
    void twoClientsFinishBoardGameAcrossReconnect() throws Exception {
        try (var a = new Client(); var b = new Client()) {
            a.send(Map.of("op", "create", "game", "tic-tac-toe"));
            var ticket = a.event("joined");
            b.send(Map.of("op", "join", "room", ticket.get("room").asText()));
            b.event("joined");
            a.send(Map.of("op", "ready"));
            b.send(Map.of("op", "ready"));
            assertEquals("TURN_BASED", b.phase("PLAYING").path("mode").asText());
            a.move(1, 0);
            a.close();
            b.until(m -> m.path("paused").asBoolean());
            try (var back = new Client()) {
                back.send(Map.of("op", "resume", "room", ticket.get("room").asText(),
                        "token", ticket.get("token").asText()));
                assertEquals(1, back.phase("PLAYING").path("lastSeq").asInt());
                b.move(1, 3);
                back.move(2, 1);
                b.move(2, 4);
                back.move(3, 2);
                var finalState = b.phase("FINISHED");
                assertEquals("COMPLETED", finalState.path("end").asText());
                assertEquals(0, finalState.at("/game/winner").asInt());
            }
        }
    }

    @Test
    void serverClockFinishesRaceForMatchedClients() throws Exception {
        try (var a = new Client(); var b = new Client()) {
            a.send(Map.of("op", "match", "game", "sprint"));
            var ticket = a.event("joined");
            b.send(Map.of("op", "match", "game", "sprint"));
            assertEquals(ticket.get("room"), b.event("joined").get("room"));
            a.send(Map.of("op", "ready"));
            b.send(Map.of("op", "ready"));
            assertEquals("REALTIME", a.phase("PLAYING").path("mode").asText());
            a.send(Map.of("op", "input", "seq", 1, "action", Map.of("boost", true)));
            var result = a.phase("FINISHED");
            assertEquals(0, result.at("/game/winner").asInt());
            assertEquals(result.get("game"), b.phase("FINISHED").get("game"));
        }
    }

    @Test
    void joinValidatesRoomAndCapacityThenBroadcastsSeats() throws Exception {
        try (var host = new Client(); var guest = new Client(); var extra = new Client()) {
            guest.send(Map.of("op", "join", "room", "000000"));
            assertEquals("ROOM_NOT_FOUND", guest.event("error").path("code").asText());
            host.send(Map.of("op", "create", "game", "sprint"));
            String code = host.event("joined").path("room").asText();
            var initial = host.phase("WAITING");
            assertEquals("REALTIME", initial.path("mode").asText());
            assertTrue(initial.at("/seats/1").isNull());
            guest.send(Map.of("op", "join", "room", code));
            assertEquals(1, guest.event("joined").path("you").intValue());
            var updated = host.until(msg -> msg.at("/seats/1/online").asBoolean());
            assertEquals(updated.path("seats"), guest.phase("WAITING").path("seats"));
            extra.send(Map.of("op", "join", "room", code));
            assertEquals("ROOM_UNAVAILABLE", extra.event("error").path("code").asText());
        }
    }

    @Test
    void guestAccountReclaimsItsSeatAndRotatesItsCredential() throws Exception {
        try (var first = new Client(); var back = new Client(); var third = new Client()) {
            first.send(Map.of("op", "guest", "nickname", "阿棋"));
            var account = first.event("login");
            first.send(Map.of("op", "create", "game", "tic-tac-toe"));
            var room = first.event("joined").get("room").asText();
            back.send(Map.of("op", "relogin", "onlineToken", account.get("onlineToken").asText()));
            var replacement = back.event("login");
            assertEquals(account.get("playerId"), replacement.get("playerId"));
            assertNotEquals(account.get("onlineToken"), replacement.get("onlineToken"));
            assertEquals(room, back.event("joined").get("room").asText());
            assertEquals("REPLACED", first.event("logout").get("reason").asText());
            third.send(Map.of("op", "relogin", "onlineToken", account.get("onlineToken").asText()));
            assertEquals("INVALID_LOGIN", third.event("error").get("code").asText());
            back.send(Map.of("op", "locateRoom"));
            assertEquals(room, back.event("location").get("room").asText());
            back.send(Map.of("op", "userInfo"));
            assertEquals("阿棋", back.event("profile").get("nickname").asText());
        }
    }

    @Test
    void malformedInputReturnsErrorAndConnectionRemainsUsable() throws Exception {
        try (var client = new Client()) {
            client.ws.sendText("{", true).join();
            assertEquals("BAD_MESSAGE", client.event("error").get("code").asText());
            client.send(Map.of("op", "ready"));
            assertEquals("NOT_IN_ROOM", client.event("error").get("code").asText());
            client.send(Map.of("op", "create", "game", "sprint"));
            client.event("joined");
            client.send(Map.of("op", "create", "game", "tic-tac-toe"));
            assertEquals("ALREADY_IN_ROOM", client.event("error").get("code").asText());
            client.send(Map.of("op", "leave"));
            client.event("left");
        }
    }
}
