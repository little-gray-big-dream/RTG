package com.maple.rtg.room;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import com.maple.rtg.game.Game;
import com.maple.rtg.game.GameType;
import com.maple.rtg.game.RuleViolation;
import com.maple.rtg.protocol.RoomEvent;

import static org.junit.jupiter.api.Assertions.*;

class RoomsTest {
    static final ObjectMapper JSON = new ObjectMapper();
    final AtomicLong clock = new AtomicLong(100);
    final Rooms rooms = new Rooms(List.of(new GameType("input", 2, InputProbe::new),
            new GameType("clock", 2, MatchmakingTest.Table::new)), clock::get);
    final Inbox a = new Inbox();
    final Inbox b = new Inbox();

    static class InputProbe implements Game {
        int inputs;
        public void input(int seat, ObjectNode action) { inputs++; }
        public Object view(int seat) { return inputs; }
        public boolean finished() { return false; }
    }

    static class Inbox implements Peer {
        final List<JsonNode> messages = new ArrayList<>();
        public void send(RoomEvent message) { messages.add(JSON.valueToTree(message)); }
        JsonNode last() { return messages.getLast(); }
        String token() { return messages.getFirst().get("token").asText(); }
    }

    @Test
    void reconnectResumesSameSeatAndRetriesAreIdempotent() {
        var room = rooms.create("input", a);
        rooms.join(room.code(), b);
        room.ready(a);
        room.ready(b);
        var move = JSON.createObjectNode();
        room.input(a, 1, move);
        room.input(a, 1, move);
        assertEquals(1, a.last().path("lastSeq").asInt());
        room.disconnect(a);
        assertTrue(b.last().path("paused").asBoolean());
        assertThrows(RuleViolation.class, () -> room.input(b, 1, move));
        var replacement = new Inbox();
        assertThrows(RuleViolation.class, () -> rooms.resume(room.code(), "wrong", replacement));
        rooms.resume(room.code(), a.token(), replacement);
        assertEquals(0, replacement.last().path("you").asInt());
        assertEquals(1, replacement.last().get("game").intValue());
        assertEquals(1, replacement.last().path("lastSeq").asInt());
        assertThrows(RuleViolation.class, () -> room.ready(a));
        assertFalse(b.messages.toString().contains(a.token()));
    }

    @Test
    void timeoutStopsTicksAndEmptyRoomIsReclaimed() {
        var room = rooms.match("clock", a);
        assertSame(room, rooms.match("clock", b));
        room.ready(a);
        room.ready(b);
        rooms.step();
        assertEquals(1, room.ticks());
        room.disconnect(b);
        clock.addAndGet(100);
        rooms.step();
        assertEquals(1, room.ticks());
        clock.addAndGet(60_000);
        assertThrows(RuleViolation.class, () -> rooms.resume(room.code(), b.token(), new Inbox()));
        rooms.step();
        assertEquals("TIMEOUT", a.last().path("end").asText());
        room.leave(a);
        rooms.step();
        assertEquals("ROOM_NOT_FOUND", assertThrows(RuleViolation.class,
                () -> rooms.join(room.code(), new Inbox())).getMessage());
    }

    @Test
    void parallelQuickMatchFillsRoomsWithoutMixingPrivateRooms() throws Exception {
        var privateRoom = rooms.create("input", a);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = IntStream.range(0, 24).mapToObj(i ->
                    pool.submit(() -> rooms.match("input", new Inbox()).code())).toList();
            var codes = new ArrayList<String>();
            for (var future : futures) codes.add(future.get());
            assertFalse(codes.contains(privateRoom.code()));
            assertEquals(12, codes.stream().distinct().count());
        }
    }

    @Test
    void fourSeatExtensionStartsOnceAndSendsIndividualViews() {
        var type = new GameType("four", 4, () -> new Game() {
            public void input(int seat, com.fasterxml.jackson.databind.node.ObjectNode action) {}
            public Object view(int seat) { return "hand-" + seat; }
            public boolean finished() { return false; }
        });
        var directory = new Rooms(List.of(type), clock::get);
        var players = List.of(a, b, new Inbox(), new Inbox());
        var room = directory.create("four", a);
        room.ready(a);
        for (int i = 1; i < 4; i++) {
            assertEquals("WAITING", a.last().path("phase").asText());
            directory.join(room.code(), players.get(i));
            room.ready(players.get(i));
        }
        var beforeTick = a.messages.size();
        directory.step();
        assertEquals(beforeTick, a.messages.size());
        for (int i = 0; i < 4; i++) {
            assertEquals("PLAYING", players.get(i).last().path("phase").asText());
            assertEquals("hand-" + i, players.get(i).last().path("game").asText());
        }
        assertThrows(RuleViolation.class, () -> directory.join(room.code(), new Inbox()));
        assertThrows(RuleViolation.class, () -> room.input(a, 2, JSON.createObjectNode()));
        assertEquals(0, a.last().path("lastSeq").asInt());
    }
}
