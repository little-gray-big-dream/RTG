package com.maple.rtg.room;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import com.maple.rtg.game.Game;
import com.maple.rtg.game.GameFamily;
import com.maple.rtg.game.GameType;
import com.maple.rtg.game.RoomSettings;
import com.maple.rtg.game.RoomContext;
import com.maple.rtg.game.RuleViolation;
import com.maple.rtg.protocol.RoomCommand;
import com.maple.rtg.protocol.RoomEvent;

import static org.junit.jupiter.api.Assertions.*;

class MatchmakingTest {
    final AtomicLong now = new AtomicLong(10_000);
    static class Table implements Game.Realtime {
        long ticks;
        List<Integer> started;
        public void start(List<Integer> seats) { started = seats; }
        public void input(int seat, ObjectNode action) {}
        public Object view(int seat) { return ticks; }
        public boolean finished() { return false; }
        public void tick() { ticks++; }
    }
    final Table table = new Table();
    final Rooms rooms = new Rooms(List.of(new GameType("table", 6, () -> table, 2, true, GameFamily.ROULETTE, 500),
            new GameType("fixed", 3, Table::new)), now::get);
    record User(String playerId, List<RoomEvent> inbox) implements Peer {
        User(String id) { this(id, new ArrayList<>()); }
        public void send(RoomEvent event) { inbox.add(event); }
        @Override public int hashCode() { return System.identityHashCode(this); }
        @Override public boolean equals(Object other) { return this == other; }
        <T> T last(Class<T> type) { return inbox.reversed().stream().filter(type::isInstance).map(type::cast).findFirst().orElseThrow(); }
    }
    final User a = new User("a"), b = new User("b"), c = new User("c");

    @Test void precreatedWaitingRoomSurvivesEmptyPollsAndStillRequiresReadiness() {
        var room = rooms.create("table", 2);
        now.addAndGet(60_000);
        rooms.step();
        assertSame(room, rooms.get(room.code()));
        assertEquals(0, table.ticks);
        rooms.join(room.code(), a);
        rooms.join(room.code(), b);
        room.ready(a);
        assertEquals(RoomEvent.Phase.WAITING, b.last(RoomEvent.State.class).phase());
        room.ready(b);
        assertEquals(RoomEvent.Phase.PLAYING, b.last(RoomEvent.State.class).phase());
        room.leave(a);
        room.leave(b);
        rooms.step();
        assertThrows(RuleViolation.class, () -> rooms.get(room.code()));
    }

    @Test void administrativeRemovalReleasesBothOnlineAndReservedSeats() {
        var room = rooms.create("fixed", a);
        rooms.join(room.code(), b);
        var token = b.last(RoomEvent.Joined.class).token();
        rooms.disconnect(b);
        assertTrue(rooms.removePlayer("b"));
        assertNull(rooms.roomOfPlayer("b"));
        assertThrows(RuleViolation.class, () -> rooms.resume(room.code(), token, new User("b")));
        assertFalse(rooms.removePlayer("b"));
        int index = a.last(RoomEvent.Joined.class).you();
        assertTrue(rooms.removeSeat(room.code(), index));
        assertNotNull(a.last(RoomEvent.Left.class));
        assertTrue(rooms.inLobby(a));
        assertFalse(rooms.removeSeat(room.code(), index));
    }

    @Test void queueMemberSnapshotsAreOrderedIsolatedAndImmutable() {
        var normal = new RoomCommand.Enqueue("table", "east", 5);
        rooms.dispatch(a, normal);
        rooms.dispatch(b, normal);
        rooms.dispatch(c, new RoomCommand.InviteCreate("table", "east", 5, 30, 6));
        var code = c.last(RoomEvent.Invite.class).code();
        rooms.dispatch(c, new RoomCommand.EnqueueInvite(code));
        var snapshot = rooms.queueMembers("table", "east", 5, null);
        assertEquals(List.of("a", "b"), snapshot);
        assertThrows(UnsupportedOperationException.class, snapshot::clear);
        rooms.dispatch(a, new RoomCommand.CancelQueue());
        assertEquals(List.of("a", "b"), snapshot);
        assertEquals(List.of("b"), rooms.queueMembers("table", "east", 5, null));
        assertEquals(List.of("c"), rooms.queueMembers("table", "east", 5, code));
        now.addAndGet(30_000);
        assertTrue(rooms.queueMembers("table", "east", 5, code).isEmpty());
    }

    @Test void timedTurnBasedGamesResolveSeatsAndChannelsInTheirOwnRooms() throws Exception {
        class TurnTimer implements Game.Timed {
            RoomContext context;
            String timedOut;
            public void bind(RoomContext room) { context = room; }
            public void input(int seat, ObjectNode action) {}
            public void tick() { timedOut = context.playerId(0); }
            public Object view(int seat) { return List.of(context.code(), context.channel(), timedOut == null ? "" : timedOut); }
            public boolean finished() { return timedOut != null; }
        }
        var directory = new Rooms(List.of(new GameType("uno", 1, TurnTimer::new, 1, false, GameFamily.UNO, 50)), now::get);
        try (var tasks = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var one = tasks.submit(() -> directory.dispatch(a, new RoomCommand.Enqueue("uno", "east", 1)));
            var two = tasks.submit(() -> directory.dispatch(b, new RoomCommand.Enqueue("uno", "west", 1)));
            assertTrue(one.get());
            assertTrue(two.get());
        }
        directory.roomOf(a).ready(a);
        directory.roomOf(b).ready(b);
        directory.step();
        var east = a.last(RoomEvent.State.class);
        var west = b.last(RoomEvent.State.class);
        assertEquals(com.maple.rtg.protocol.GameMode.TURN_BASED, east.mode());
        assertEquals(RoomEvent.Phase.FINISHED, east.phase());
        assertEquals(List.of(east.room(), "east", "a"), east.game());
        assertEquals(List.of(west.room(), "west", "b"), west.game());
        assertNotEquals(east.room(), west.room());
    }

    @Test void fullQueueIsolatesChannelsAndCapacitiesAndReleasesCancelledPeers() {
        var east = new RoomCommand.Enqueue("table", "east", 2);
        rooms.dispatch(a, east);
        rooms.dispatch(b, new RoomCommand.Enqueue("table", "west", 2));
        rooms.dispatch(c, new RoomCommand.Enqueue("table", "east", 3));
        assertNull(rooms.roomOf(a));
        assertFalse(rooms.inLobby(a));
        assertThrows(RuleViolation.class, () -> rooms.dispatch(new User("a"), east));
        rooms.dispatch(b, new RoomCommand.CancelQueue());
        rooms.dispatch(b, east);
        assertSame(rooms.roomOf(a), rooms.roomOfPlayer("b"));
        assertNotNull(rooms.roomOf(b));
        assertNull(rooms.roomOf(c));
        rooms.disconnect(c);
        assertTrue(rooms.inLobby(c));
        assertNotEquals(a.last(RoomEvent.Joined.class).you(), b.last(RoomEvent.Joined.class).you());
    }

    @Test void participantsCanAssembleAtRegisteredMinimumAndTickAtGameCadence() {
        var queue = new RoomCommand.Enqueue("table", "east", 5);
        rooms.dispatch(a, queue);
        assertThrows(RuleViolation.class, () -> rooms.dispatch(a, new RoomCommand.Assemble()));
        rooms.dispatch(b, queue);
        rooms.dispatch(a, new RoomCommand.Assemble());
        rooms.dispatch(a, new RoomCommand.Ready());
        rooms.dispatch(b, new RoomCommand.Ready());
        assertEquals(2, table.started.size());
        rooms.step();
        now.addAndGet(499);
        rooms.step();
        assertEquals(1, table.ticks);
        now.incrementAndGet();
        rooms.step();
        assertEquals(2, table.ticks);
        assertEquals(GameFamily.ROULETTE, rooms.roomOf(a).type().family());
        assertEquals(new Game.Round(11, 5), Game.Round.at(115_999, 10));
    }

    @Test void openCapacityAndTypedSettings() {
        rooms.dispatch(a, new RoomCommand.CreateSized("table", 0));
        rooms.join(rooms.roomOf(a).code(), b);
        rooms.dispatch(a, new RoomCommand.Ready());
        rooms.dispatch(b, new RoomCommand.Ready());
        assertEquals(2, table.started.size());
        var settings = RoomSettings.fromGames(Map.of(
                "dg", Map.of("df", Map.of("dr", "fallback")),
                "3g4g", Map.of("1f,2f", Map.of("2r3r", "custom", "dr", "default room"))));
        assertEquals("custom", settings.get(4, 2, 2));
        assertEquals("default room", settings.get(4, 2, 9));
        assertEquals("fallback", settings.get(18, 4, 3));
        assertEquals(999, RoomSettings.ticketPrice(new java.math.BigDecimal("99.99"), 10));
        assertEquals("99.90", RoomSettings.dollars(999, 10).toPlainString());
    }

    @Test void invitesAreIsolatedRenewableAndReleaseQueuesOnExpiryAndRevocation() {
        var create = new RoomCommand.InviteCreate("table", "channel", 3, 2, 6);
        rooms.dispatch(a, create);
        var invite = a.last(RoomEvent.Invite.class);
        assertEquals(6, invite.code().length());
        rooms.dispatch(b, new RoomCommand.InviteLookup(invite.code()));
        assertEquals(invite, b.last(RoomEvent.Invite.class));
        rooms.dispatch(b, new RoomCommand.EnqueueInvite(invite.code()));
        rooms.dispatch(c, new RoomCommand.Enqueue("table", "channel", 3));
        assertThrows(RuleViolation.class, () -> rooms.dispatch(b, new RoomCommand.InviteRevoke(invite.code())));
        rooms.dispatch(a, new RoomCommand.InviteRenew(invite.code(), 5));
        now.addAndGet(2_000);
        rooms.step();
        assertFalse(rooms.inLobby(b));
        now.addAndGet(3_000);
        rooms.step();
        assertTrue(rooms.inLobby(b));
        assertFalse(rooms.inLobby(c));
        assertThrows(RuleViolation.class, () -> rooms.dispatch(b, new RoomCommand.InviteLookup(invite.code())));
        rooms.dispatch(a, create);
        var next = a.last(RoomEvent.Invite.class).code();
        rooms.dispatch(b, new RoomCommand.EnqueueInvite(next));
        rooms.dispatch(a, new RoomCommand.InviteRevoke(next));
        assertTrue(rooms.inLobby(b));
    }

    @Test void replacementPreservesSeatAndAuthenticatedRoomMessagesStayInRoom() {
        var room = rooms.create("table", a);
        rooms.join(room.code(), b);
        var original = a.last(RoomEvent.Joined.class);
        var replacement = new User("a");
        assertSame(room, rooms.replacePlayer("a", replacement));
        assertEquals(original.you(), replacement.last(RoomEvent.Joined.class).you());
        assertNotEquals(original.token(), replacement.last(RoomEvent.Joined.class).token());
        assertNull(rooms.roomOf(a));
        rooms.disconnect(a);
        rooms.dispatch(replacement, new RoomCommand.Chat("hello", 0));
        assertEquals("a", b.last(RoomEvent.Chat.class).playerId());
        rooms.dispatch(b, new RoomCommand.Voice("AQID"));
        assertEquals("AQID", replacement.last(RoomEvent.Voice.class).body());
        assertTrue(c.inbox.isEmpty());
        rooms.disconnect(replacement);
        assertThrows(RuleViolation.class, () -> rooms.resume(room.code(), original.token(), new User("a")));
        assertThrows(RuleViolation.class, () -> rooms.resume(room.code(), replacement.last(RoomEvent.Joined.class).token(), c));
        assertSame(room, rooms.replacePlayer("a", new User("a")));
    }

    @Test void persistentTablesTickBeforeJoinAndReleaseEverySeatWhenClosed() {
        class PublicTable extends Table implements Game.Table {
            final List<Integer> entered = new ArrayList<>(), departed = new ArrayList<>();
            public void enter(int seat) { entered.add(seat); }
            public void depart(int seat) { departed.add(seat); }
        }
        var game = new PublicTable();
        var directory = new Rooms(List.of(new GameType("open", 2, () -> game)), now::get);
        var room = directory.openTable("open", 2);
        directory.step();
        assertEquals(1, room.ticks());
        directory.join(room.code(), a);
        directory.join(room.code(), b);
        assertEquals(List.of(0, 1), game.entered);
        assertEquals(RoomEvent.Phase.PLAYING, b.last(RoomEvent.State.class).phase());
        directory.disconnect(a);
        room.leave(b);
        now.addAndGet(100);
        directory.step();
        assertEquals(2, room.ticks());
        directory.close(room.code());
        assertEquals(List.of(1, 0), game.departed);
        assertNull(directory.roomOfPlayer("a"));
        assertThrows(RuleViolation.class, () -> directory.get(room.code()));
    }

    @Test void replacementOfPlayerByServerSupportsABotAndRemovesOldIdentity() {
        var room = rooms.create("table", a);
        int seat = a.last(RoomEvent.Joined.class).you();
        rooms.replaceSeat(room.code(), seat, c);
        assertEquals(seat, c.last(RoomEvent.Joined.class).you());
        assertNull(rooms.roomOfPlayer("a"));
        assertSame(room, rooms.roomOfPlayer("c"));
    }

    @Test void registeredIdentityKeepsOnlyOneSeatOnTokenResume() {
        var guest = new User(null);
        var room = rooms.create("fixed", guest);
        rooms.join(room.code(), a);
        rooms.disconnect(guest);
        rooms.disconnect(a);
        assertThrows(RuleViolation.class, () -> rooms.resume(room.code(), guest.last(RoomEvent.Joined.class).token(), new User("a")));
        assertEquals(2, room.players().size());
    }

    @Test void readyParticipantsCanStartOpenRoomWhenUnreadySeatLeaves() {
        rooms.dispatch(a, new RoomCommand.CreateSized("table", 0));
        var room = rooms.roomOf(a);
        rooms.join(room.code(), b);
        rooms.join(room.code(), c);
        room.ready(a);
        room.ready(b);
        room.leave(c);
        assertEquals(RoomEvent.Phase.PLAYING, a.last(RoomEvent.State.class).phase());
    }

    @Test void tickScheduleKeepsItsPhaseAcrossLatePolls() {
        rooms.dispatch(a, new RoomCommand.CreateSized("table", 2));
        var room = rooms.roomOf(a);
        rooms.join(room.code(), b);
        room.ready(a);
        room.ready(b);
        rooms.step();
        now.addAndGet(510);
        rooms.step();
        now.addAndGet(490);
        rooms.step();
        assertEquals(3, room.ticks());
    }

    @Test void failingGameCallbacksDoNotBlockOtherTablesOrLeakSeatsOnClosure() {
        class Broken extends Table implements Game.Table {
            public void enter(int seat) {}
            public void depart(int seat) { throw new IllegalStateException("departure failed"); }
            public void tick() { throw new IllegalStateException("tick failed"); }
        }
        var directory = new Rooms(List.of(new GameType("broken", 2, Broken::new),
                new GameType("healthy", 1, Table::new)), now::get);
        var broken = directory.openTable("broken", 2);
        directory.join(broken.code(), a);
        directory.join(broken.code(), b);
        var healthy = directory.create("healthy", c);
        healthy.ready(c);
        directory.step();
        assertEquals(1, healthy.ticks());
        assertThrows(IllegalStateException.class, () -> directory.close(broken.code()));
        assertTrue(directory.inLobby(a));
        assertTrue(directory.inLobby(b));
    }

    @Test void tickIntervalSupportsMillisecondAndLongRunningFamilyTimers() {
        for (long interval : List.of(5L, 3_456_000_000L)) {
            var game = new Table();
            var directory = new Rooms(List.of(new GameType("timed", 1, () -> game, 1,
                    false, GameFamily.FISHING, interval)), now::get);
            var room = directory.create("timed", a);
            room.ready(a);
            directory.step();
            now.addAndGet(interval - 1);
            directory.step();
            assertEquals(1, room.ticks());
            now.incrementAndGet();
            directory.step();
            assertEquals(2, room.ticks());
        }
    }
}
