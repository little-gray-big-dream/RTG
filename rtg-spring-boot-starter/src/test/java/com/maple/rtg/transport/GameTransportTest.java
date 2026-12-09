package com.maple.rtg.transport;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import com.maple.rtg.game.Game;
import com.maple.rtg.game.GameType;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = GameTransportTest.App.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"rtg.transport.enabled=true", "rtg.transport.port=0"})
class GameTransportTest {
    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class App {
        @Bean GameType wireGame() {
            return new GameType("wire", 3, () -> new Game() {
                public void input(int seat, ObjectNode action) {}
                public Object view(int seat) { return seat; }
                public boolean finished() { return false; }
            });
        }
    }

    @Autowired GameListener listener;
    @Autowired ObjectMapper json;
    @LocalServerPort int springPort;

    static final class Client implements WebSocket.Listener, AutoCloseable {
        final LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();
        final CompletableFuture<Integer> closed = new CompletableFuture<>();
        final StringBuilder text = new StringBuilder();
        final WebSocket ws;

        Client(int port) {
            ws = HttpClient.newHttpClient().newWebSocketBuilder()
                    .buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws/v1"), this)
                    .orTimeout(5, TimeUnit.SECONDS).join();
        }

        public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            text.append(data);
            if (last) {
                messages.add(text.toString());
                text.setLength(0);
            }
            socket.request(1);
            return null;
        }

        public CompletionStage<?> onClose(WebSocket socket, int status, String reason) {
            closed.complete(status);
            return null;
        }

        public void close() { ws.abort(); }
    }

    @Test
    void tcpAndWebSocketsOnBothPortsJoinTheSameRoom() throws Exception {
        try (var tcp = new Socket("127.0.0.1", listener.port()); var browser = new Client(listener.port());
             var spring = new Client(springPort)) {
            tcp.setSoTimeout(5000);
            var data = "{\"op\":\"create\",\"game\":\"wire\"}".getBytes(StandardCharsets.UTF_8);
            var out = new DataOutputStream(tcp.getOutputStream());
            out.writeShort(0);
            out.flush();
            out.writeShort(data.length);
            out.write(data);
            var in = new DataInputStream(tcp.getInputStream());
            JsonNode joined = json.readTree(in.readNBytes(in.readInt()));
            assertEquals("joined", joined.path("type").asText(), joined::toString);
            browser.ws.sendText("{\"op\":\"join\",", false).join();
            browser.ws.sendText("\"room\":\"" + joined.get("room").asText() + "\"}", true).join();
            var guest = json.readTree(browser.messages.poll(5, TimeUnit.SECONDS));
            assertEquals("joined", guest.path("type").asText());
            assertEquals(joined.get("room"), guest.get("room"));
            assertEquals(1, guest.path("you").asInt());
            spring.ws.sendText("{\"op\":\"join\",\"room\":\"" + joined.get("room").asText() + "\"}", true).join();
            var third = json.readTree(spring.messages.poll(5, TimeUnit.SECONDS));
            assertEquals(joined.get("room"), third.get("room"));
            assertEquals(2, third.path("you").asInt());
        }
    }

    @Test
    void rejectsOversizedTcpLengthBeforeReadingPayload() throws Exception {
        try (var socket = new Socket("127.0.0.1", listener.port())) {
            socket.setSoTimeout(5000);
            new DataOutputStream(socket.getOutputStream()).writeInt(8193);
            assertEquals(-1, socket.getInputStream().read());
        }
    }

    @Test
    void refusesBinaryWebSocketMessages() throws Exception {
        try (var browser = new Client(listener.port())) {
            browser.ws.sendBinary(ByteBuffer.wrap(new byte[]{1}), true).join();
            assertEquals(1003, browser.closed.get(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void enforcesWebSocketLimitAcrossFragments() throws Exception {
        try (var browser = new Client(listener.port())) {
            browser.ws.sendText("x".repeat(4096), false).join();
            browser.ws.sendText("x".repeat(4097), true).join();
            assertEquals(1009, browser.closed.get(5, TimeUnit.SECONDS));
        }
    }
}
