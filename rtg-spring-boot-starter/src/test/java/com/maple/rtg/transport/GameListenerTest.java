package com.maple.rtg.transport;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import com.maple.rtg.protocol.RoomEvent;

import static org.junit.jupiter.api.Assertions.*;

class GameListenerTest {
    final ObjectMapper json = new ObjectMapper();

    @Test
    void closeFlushesLastEventAndPassesPeerAddress() throws Exception {
        var disconnected = new CountDownLatch(1);
        GameEndpoint endpoint = new GameEndpoint() {
            public Connection connect(Consumer<RoomEvent> send, Runnable close) { throw new AssertionError(); }

            public Connection connect(Consumer<RoomEvent> send, Runnable close, String remoteIp) {
                return new Connection() {
                    public void receive(String command) {
                        send.accept(new RoomEvent.Error(remoteIp));
                        close.run();
                    }

                    public void disconnect() { disconnected.countDown(); }
                };
            }
        };
        try (var listener = new GameListener(endpoint, json, "127.0.0.1", 0);
             var socket = new Socket("127.0.0.1", listener.port())) {
            socket.setSoTimeout(3000);
            new DataOutputStream(socket.getOutputStream()).writeInt(0);
            var in = new DataInputStream(socket.getInputStream());
            assertEquals("127.0.0.1", json.readTree(in.readNBytes(in.readInt())).path("code").asText());
            assertEquals(-1, in.read());
            assertTrue(disconnected.await(3, TimeUnit.SECONDS));
        }
    }

    @Test
    void stoppingListenerDetachesLiveSession() throws Exception {
        var received = new CountDownLatch(1);
        var disconnected = new CountDownLatch(1);
        GameEndpoint endpoint = (send, close) -> new GameEndpoint.Connection() {
            public void receive(String command) { received.countDown(); }
            public void disconnect() { disconnected.countDown(); }
        };
        try (var listener = new GameListener(endpoint, json, "127.0.0.1", 0);
             var socket = new Socket("127.0.0.1", listener.port())) {
            socket.setSoTimeout(3000);
            var data = "{}".getBytes(StandardCharsets.UTF_8);
            var out = new DataOutputStream(socket.getOutputStream());
            out.writeInt(data.length);
            out.write(data);
            assertTrue(received.await(3, TimeUnit.SECONDS));
            listener.close();
            assertEquals(0, disconnected.getCount());
            assertEquals(-1, socket.getInputStream().read());
        }
    }

    @Test
    void endpointStartupFailureClosesSocket() throws Exception {
        GameEndpoint endpoint = (send, close) -> { throw new IllegalStateException("test startup failure"); };
        try (var listener = new GameListener(endpoint, json, "127.0.0.1", 0);
             var socket = new Socket("127.0.0.1", listener.port())) {
            socket.setSoTimeout(1000);
            new DataOutputStream(socket.getOutputStream()).writeInt(0);
            assertEquals(-1, socket.getInputStream().read());
        }
    }
}
