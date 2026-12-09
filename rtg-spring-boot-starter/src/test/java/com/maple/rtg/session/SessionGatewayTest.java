package com.maple.rtg.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import com.maple.rtg.game.Game;
import com.maple.rtg.game.GameType;
import com.maple.rtg.platform.PlatformClient;
import com.maple.rtg.protocol.RoomEvent;
import com.maple.rtg.protocol.SessionEvent;
import com.maple.rtg.room.Peer;
import com.maple.rtg.room.Rooms;
import com.maple.rtg.transport.GameEndpoint;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class SessionGatewayTest {
    static final String LOGIN = "{\"op\":\"login\",\"appKey\":\"app\",\"gameId\":3,\"token\":\"fixture-token\"}";
    static final String INFO = "{\"code\":0,\"data\":{\"userId\":42,\"openId\":\"ext\",\"accountNum\":\"abc\",\"platformId\":5,\"coinRate\":20}}";
    final ObjectMapper json = new ObjectMapper();
    final AtomicLong now = new AtomicLong();
    final List<PlayerLifecycle.Kind> events = new ArrayList<>();
    final List<PlayerLifecycle> history = new ArrayList<>();
    final Rooms rooms = new Rooms(List.of(new GameType("demo", 2, () -> new Game() {
        public void input(int seat, ObjectNode action) {}
        public Object view(int seat) { return seat; }
        public boolean finished() { return false; }
    })), now::get);
    final RestClient.Builder builder = RestClient.builder();
    final MockRestServiceServer upstream = MockRestServiceServer.bindTo(builder).build();
    final PlatformClient platform = new PlatformClient(builder.build(), () -> java.net.URI.create("http://platform.test"));
    final AtomicReference<SessionGateway> gateway = new AtomicReference<>();

    SessionGatewayTest() {
        var freeze = new ClientCommand() {
            public String op() { return "freezeTest"; }
            public void handle(Peer sender, ObjectNode request) {
                gateway.get().settlementPending(sender.playerId(), true);
            }
        };
        gateway.set(new SessionGateway(rooms, json, new PlatformAuthenticator(platform, json),
                "ok"::equals, e -> {
                    var event = (PlayerLifecycle) e;
                    events.add(event.kind());
                    history.add(event);
                }, List.of(freeze), now::get));
    }

    class Client {
        final List<RoomEvent> received = new ArrayList<>();
        boolean closed;
        final GameEndpoint.Connection connection = gateway.get().connect(received::add, () -> closed = true, "127.0.0.1");
        void send(String request) { connection.receive(request); }
        <T> T last(Class<T> type) {
            return received.reversed().stream().filter(type::isInstance).map(type::cast).findFirst().orElseThrow();
        }
    }

    @Test void platformLoginResumesSeatAndIndexesBusinessIdentity() throws Exception {
        upstream.expect(requestTo("http://platform.test/game/getUserInfo")).andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.ip").value("127.0.0.1")).andExpect(jsonPath("$.isInit").value(true))
                .andRespond(withSuccess(INFO, MediaType.APPLICATION_JSON));
        var first = new Client();
        first.send(LOGIN);
        var original = first.last(SessionEvent.Login.class);
        var player = gateway.get().findByOpenId("ext");
        assertSame(player, gateway.get().findByThirdId("5_abc"));
        assertEquals("fixture-token", player.channelPlayer().token());
        assertFalse(json.writeValueAsString(player).contains("fixture-token"));
        assertFalse(player.toString().contains("fixture-token"));
        assertEquals(20, player.platformData().path("coinRate").asInt());
        gateway.get().attributes("42").put("score", 18);
        first.send("{\"op\":\"create\",\"game\":\"demo\"}");
        var seat = first.last(RoomEvent.Joined.class);
        var back = new Client();
        back.send(json.writeValueAsString(java.util.Map.of("op","relogin","onlineToken",original.onlineToken())));
        assertTrue(first.closed);
        assertEquals(seat.you(), back.last(RoomEvent.Joined.class).you());
        assertEquals(seat.room(), back.last(RoomEvent.Joined.class).room());
        assertEquals(18, gateway.get().attributes("42").get("score"));
        assertTrue(gateway.get().sendTo("42", new SessionEvent.Notice("维护", 102)));
        assertEquals("维护", back.last(SessionEvent.Notice.class).content());
        gateway.get().broadcast(p -> p.platformData().path("platformId").asInt() == 5, new SessionEvent.Notice("渠道升级", 102));
        assertEquals("渠道升级", back.last(SessionEvent.Notice.class).content());
        first.send("{\"op\":\"leave\"}");
        assertEquals(1, rooms.get(seat.room()).players().size());
        assertEquals(List.of(PlayerLifecycle.Kind.INITIALIZED, PlayerLifecycle.Kind.LOGIN, PlayerLifecycle.Kind.EXIT,
                PlayerLifecycle.Kind.INITIALIZED, PlayerLifecycle.Kind.LOGIN), events);
        assertFalse(json.writeValueAsString(first.received).contains("fixture-token"));
        upstream.verify();
    }

    @Test void protectedDeploymentRequiresItsConfiguredAuthenticator() {
        var protectedGateway = new SessionGateway(rooms, json, new PlatformAuthenticator(platform, json),
                "ok"::equals, e -> {}, List.of(), now::get, true);
        var replies = new ArrayList<RoomEvent>();
        var link = protectedGateway.connect(replies::add, () -> {});
        link.receive("{\"op\":\"create\",\"game\":\"demo\"}");
        link.receive("{\"op\":\"guest\",\"nickname\":\"abc\"}");
        assertEquals(2, replies.stream().filter(new RoomEvent.Error("LOGIN_REQUIRED")::equals).count());
        assertTrue(rooms.all().isEmpty());
    }

    @Test void offlineLookupLoadsOnceAndDoesNotIssueSession() {
        upstream.expect(requestTo("http://platform.test/game/getUserInfoById?userId=42"))
                .andRespond(withSuccess(INFO, MediaType.APPLICATION_JSON));
        assertSame(gateway.get().findOrLoad(42), gateway.get().findOrLoad(42));
        assertEquals("42", gateway.get().findByOpenId("ext").id());
        assertTrue(gateway.get().onlinePlayers().isEmpty());
        assertEquals(List.of(PlayerLifecycle.Kind.INITIALIZED), events);
        upstream.verify();
    }

    @Test void replacedConnectionExitsUsingItsOriginalPlatformCredentials() {
        upstream.expect(org.springframework.test.web.client.ExpectedCount.twice(), requestTo("http://platform.test/game/getUserInfo"))
                .andRespond(withSuccess(INFO, MediaType.APPLICATION_JSON));
        var first = new Client();
        first.send(LOGIN);
        new Client().send(LOGIN.replace("fixture-token", "new-fixture"));
        var exit = history.stream().filter(e -> e.kind() == PlayerLifecycle.Kind.EXIT).findFirst().orElseThrow();
        assertEquals("fixture-token", exit.player().channelPlayer().token());
        assertEquals("new-fixture", gateway.get().find("42").channelPlayer().token());
    }

    @Test void loginRejectionAndUnavailableUpstreamCloseTheConnection() {
        upstream.expect(requestTo("http://platform.test/game/getUserInfo"))
                .andRespond(withSuccess("{\"code\":328}", MediaType.APPLICATION_JSON));
        upstream.expect(requestTo("http://platform.test/game/getUserInfo"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        upstream.expect(requestTo("http://platform.test/game/getUserInfo"))
                .andRespond(withException(new java.net.SocketTimeoutException()));
        for (String code : List.of("PLATFORM_328", "PLATFORM_UNAVAILABLE", "PLATFORM_UNAVAILABLE")) {
            var client = new Client();
            client.send(LOGIN);
            assertEquals(code, client.last(RoomEvent.Error.class).code());
            assertTrue(client.closed);
        }
        upstream.verify();
    }

    @Test void businessCommandCanFreezeAccountWhileTokenReconnectRemainsAvailable() throws Exception {
        upstream.expect(org.springframework.test.web.client.ExpectedCount.twice(), requestTo("http://platform.test/game/getUserInfo"))
                .andRespond(withSuccess(INFO, MediaType.APPLICATION_JSON));
        var first = new Client();
        first.send(LOGIN);
        var account = first.last(SessionEvent.Login.class);
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> first.send("{\"op\":\"freezeTest\"}"));
        var blocked = new Client();
        blocked.send(LOGIN);
        assertEquals("SETTLEMENT_PENDING", blocked.last(RoomEvent.Error.class).code());
        assertTrue(blocked.closed);
        var back = new Client();
        back.send(json.writeValueAsString(java.util.Map.of("op","relogin","onlineToken",account.onlineToken())));
        assertEquals(account.playerId(), back.last(SessionEvent.Login.class).playerId());
    }

    @Test void idleAndOfflineExpiryUseDifferentClocks() {
        var client = new Client();
        client.send("{\"op\":\"guest\",\"nickname\":\"a\"}");
        String id = client.last(SessionEvent.Login.class).playerId();
        now.set(59_999);
        gateway.get().maintain();
        assertNotNull(client.last(SessionEvent.Heartbeat.class));
        now.incrementAndGet();
        gateway.get().maintain();
        assertEquals("IDLE", client.last(SessionEvent.Logout.class).reason());
        assertNotNull(gateway.get().find(id));
        now.addAndGet(600_000);
        gateway.get().maintain();
        assertNull(gateway.get().find(id));
    }
}
