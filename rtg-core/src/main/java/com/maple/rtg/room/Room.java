package com.maple.rtg.room;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.LongSupplier;
import java.util.stream.IntStream;
import com.maple.rtg.game.Game;
import com.maple.rtg.game.GameType;
import com.maple.rtg.game.RoomContext;
import com.maple.rtg.game.RuleViolation;
import com.maple.rtg.protocol.GameMode;
import com.maple.rtg.protocol.RoomError;
import com.maple.rtg.protocol.RoomEvent;
import com.maple.rtg.protocol.RoomEvent.End;
import com.maple.rtg.protocol.RoomEvent.Joined;
import com.maple.rtg.protocol.RoomEvent.Member;
import com.maple.rtg.protocol.RoomEvent.Phase;
import com.maple.rtg.protocol.RoomEvent.State;

public final class Room {
    private static final long GRACE_MILLIS = 60_000;
    private final String code;
    private final GameType type;
    private final boolean matched;
    private final int startSize;
    private final Rooms directory;
    private final LongSupplier now;
    private final Seat[] seats;
    private Phase phase = Phase.WAITING;
    private final Game game;
    private final GameMode mode;
    private Game.Table table;
    private End end;
    private long ticks;
    private long nextTickAt = Long.MIN_VALUE;

    public record Player(int seat, String playerId, boolean online) {}

    private static final class Seat {
        String token = UUID.randomUUID().toString();
        String playerId;
        Peer peer;
        boolean ready;
        long expiresAt;
        int lastSeq;

        Seat(Peer peer) {
            this.peer = peer;
            this.playerId = peer.playerId();
        }
    }

    Room(String code, GameType type, int capacity, boolean matched, String channel, LongSupplier now, Rooms directory) {
        this.code = code;
        this.type = type;
        this.matched = matched;
        this.now = now;
        this.directory = directory;
        this.startSize = capacity == 0 ? type.minimumSeats() : capacity;
        this.seats = new Seat[capacity == 0 ? type.seats() : capacity];
        this.game = Objects.requireNonNull(type.factory().get(), "Game factory returned null");
        this.mode = game instanceof Game.Realtime ? GameMode.REALTIME : GameMode.TURN_BASED;
        game.bind(new RoomContext() {
            public String code() { return code; }
            public String channel() { return channel; }
            public String playerId(int index) { return seatPlayer(index); }
        });
    }

    private synchronized String seatPlayer(int index) {
        return index >= 0 && index < seats.length && seats[index] != null ? seats[index].playerId : null;
    }

    public String code() { return code; }
    public GameType type() { return type; }
    public synchronized long ticks() { return ticks; }
    public synchronized List<Player> players() {
        return IntStream.range(0, seats.length).filter(i -> seats[i] != null)
                .mapToObj(i -> new Player(i, seats[i].playerId, seats[i].peer != null)).toList();
    }

    boolean matches(String id) { return matched && type.id().equals(id); }

    void openTable() {
        if (!(game instanceof Game.Table persistent)) throw new IllegalArgumentException("An open table requires Game.Table");
        table = persistent;
        game.start(List.of());
        phase = Phase.PLAYING;
    }

    synchronized boolean tryJoin(Peer peer) {
        if (phase != Phase.WAITING && !(table != null && phase == Phase.PLAYING)) return false;
        int index = assign(peer);
        if (index < 0) return false;
        welcome(index);
        return true;
    }

    synchronized void joinGroup(List<Peer> peers) {
        for (Peer peer : peers) {
            int i = assign(peer);
            peer.send(new Joined(code, i, seats[i].token));
        }
        broadcast();
    }

    private int assign(Peer peer) {
        int[] free = IntStream.range(0, seats.length).filter(i -> seats[i] == null).toArray();
        if (free.length == 0) return -1;
        int i = free[type.randomSeating() ? ThreadLocalRandom.current().nextInt(free.length) : 0];
        seats[i] = new Seat(peer);
        if (table != null) {
            try { table.enter(i); }
            catch (RuntimeException ex) { seats[i] = null; throw ex; }
            seats[i].ready = true;
        }
        directory.attached(this, peer);
        return i;
    }

    synchronized void resume(String token, Peer peer) {
        expire();
        for (int i = 0; i < seats.length; i++) {
            var seat = seats[i];
            if (seat == null || !seat.token.equals(token)) continue;
            if (seat.playerId != null && !seat.playerId.equals(peer.playerId())) throw new RuleViolation(RoomError.INVALID_TOKEN);
            if (seat.playerId == null && directory.roomOfPlayer(peer.playerId()) != null) throw new RuleViolation(RoomError.ALREADY_IN_ROOM);
            if (seat.peer != null) throw new RuleViolation(RoomError.SEAT_ONLINE);
            attach(i, peer);
            return;
        }
        throw new RuleViolation(RoomError.INVALID_TOKEN);
    }

    synchronized boolean replace(String playerId, Peer peer) {
        expire();
        for (int i = 0; i < seats.length; i++) {
            if (seats[i] != null && playerId.equals(seats[i].playerId)) {
                replaceSeat(i, peer);
                return true;
            }
        }
        return false;
    }

    synchronized void replaceSeat(int index, Peer peer) {
        if (index < 0 || index >= seats.length || seats[index] == null) throw new RuleViolation(RoomError.NOT_IN_ROOM);
        var seat = seats[index];
        directory.detached(this, seat.peer, seat.playerId);
        if (seat.peer != null && seat.peer != peer) seat.peer.send(new RoomEvent.Left());
        seat.token = UUID.randomUUID().toString();
        attach(index, peer);
    }

    private void attach(int index, Peer peer) {
        var seat = seats[index];
        seat.peer = peer;
        seat.playerId = peer.playerId();
        directory.attached(this, peer);
        startIfReady();
        welcome(index);
    }

    private void welcome(int index) {
        var seat = seats[index];
        seat.peer.send(new Joined(code, index, seat.token));
        broadcast();
    }

    public synchronized void ready(Peer peer) {
        int index = indexOf(peer);
        if (phase != Phase.WAITING) throw new RuleViolation(RoomError.ROOM_STARTED);
        seats[index].ready = true;
        startIfReady();
        broadcast();
    }

    private void startIfReady() {
        if (phase != Phase.WAITING) return;
        var occupied = IntStream.range(0, seats.length).filter(i -> seats[i] != null).boxed().toList();
        if (occupied.size() < startSize || occupied.stream().anyMatch(i -> seats[i].peer == null || !seats[i].ready)) return;
        game.start(occupied);
        phase = Phase.PLAYING;
    }

    public synchronized void input(Peer peer, int seq, ObjectNode action) {
        int index = indexOf(peer);
        var seat = seats[index];
        if (seq < 1) throw new RuleViolation(RoomError.INVALID_SEQ);
        if (seq <= seat.lastSeq) {
            sendState(index);
            return;
        }
        if (seq != (long) seat.lastSeq + 1) throw new RuleViolation(RoomError.INVALID_SEQ);
        if (phase != Phase.PLAYING || paused()) throw new RuleViolation(RoomError.ROOM_INACTIVE);
        game.input(index, action);
        seat.lastSeq = seq;
        afterMove();
    }

    private void afterMove() {
        if (game.finished()) finish(End.COMPLETED);
        broadcast();
    }

    synchronized void step() {
        expire();
        long time = now.getAsLong();
        if (phase == Phase.PLAYING && game instanceof Game.Timed timed && !paused() && time >= nextTickAt) {
            long interval = type.tickMillis();
            long lateBy = nextTickAt == Long.MIN_VALUE ? 0 : (time - nextTickAt) % interval;
            long delay = interval - lateBy;
            nextTickAt = time > Long.MAX_VALUE - delay ? Long.MAX_VALUE : time + delay;
            timed.tick();
            ticks++;
            afterMove();
        }
    }

    public synchronized void disconnect(Peer peer) {
        for (Seat seat : seats) {
            if (seat != null && seat.peer == peer) {
                directory.detached(this, peer, null);
                seat.peer = null;
                seat.expiresAt = now.getAsLong() + GRACE_MILLIS;
                broadcast();
                return;
            }
        }
    }

    public synchronized void leave(Peer peer) {
        leave(indexOf(peer));
    }

    synchronized boolean removePlayer(String playerId) {
        for (int i = 0; i < seats.length; i++) {
            if (seats[i] != null && playerId.equals(seats[i].playerId)) return removeSeat(i);
        }
        return false;
    }

    synchronized boolean removeSeat(int index) {
        if (index < 0 || index >= seats.length || seats[index] == null) return false;
        var peer = seats[index].peer;
        leave(index);
        if (peer != null) peer.send(new RoomEvent.Left());
        return true;
    }

    private void leave(int index) {
        remove(index, End.LEFT);
        startIfReady();
        broadcast();
    }

    private void expire() {
        boolean changed = false;
        long time = now.getAsLong();
        for (int i = 0; i < seats.length; i++) {
            var seat = seats[i];
            if (seat != null && seat.peer == null && time >= seat.expiresAt) {
                remove(i, End.TIMEOUT);
                changed = true;
            }
        }
        if (changed) {
            startIfReady();
            broadcast();
        }
    }

    private void remove(int index, End reason) {
        var seat = seats[index];
        try {
            if (table != null) table.depart(index);
        } finally {
            directory.detached(this, seat.peer, seat.playerId);
            seats[index] = null;
        }
        if (table == null && (phase == Phase.PLAYING || empty())) finish(reason);
    }

    private void finish(End reason) {
        phase = Phase.FINISHED;
        end = reason;
    }

    synchronized boolean empty() { return Arrays.stream(seats).allMatch(s -> s == null); }

    synchronized boolean reclaimable() { return phase == Phase.FINISHED && empty(); }

    synchronized void close() {
        finish(End.CLOSED);
        RuntimeException failure = null;
        for (int i = 0; i < seats.length; i++) {
            var seat = seats[i];
            if (seat == null) continue;
            try {
                try {
                    if (seat.peer != null) seat.peer.send(new RoomEvent.Left());
                } finally {
                    remove(i, End.CLOSED);
                }
            } catch (RuntimeException ex) {
                if (failure == null) failure = ex;
                else if (failure != ex) failure.addSuppressed(ex);
            }
        }
        if (failure != null) throw failure;
    }

    private boolean paused() {
        return table == null && phase == Phase.PLAYING && Arrays.stream(seats).anyMatch(s -> s != null && s.peer == null);
    }

    private int indexOf(Peer peer) {
        for (int i = 0; i < seats.length; i++) {
            if (seats[i] != null && seats[i].peer == peer) return i;
        }
        throw new RuleViolation(RoomError.NOT_IN_ROOM);
    }

    private void broadcast() {
        var members = members();
        for (int i = 0; i < seats.length; i++) {
            if (seats[i] != null && seats[i].peer != null) sendState(i, members);
        }
    }

    public synchronized void broadcast(RoomEvent event) {
        for (Seat seat : seats) {
            if (seat != null && seat.peer != null) seat.peer.send(event);
        }
    }

    public synchronized void chat(Peer peer, String text, int contentType) {
        int i = indexOf(peer);
        broadcast(new RoomEvent.Chat(code, i, seats[i].playerId, text, contentType));
    }

    public synchronized void voice(Peer peer, String body) {
        int i = indexOf(peer);
        broadcast(new RoomEvent.Voice(code, i, seats[i].playerId, body));
    }

    private void sendState(int index) {
        sendState(index, members());
    }

    private List<Member> members() {
        return Arrays.stream(seats).map(s -> s == null ? null : new Member(s.peer != null, s.ready)).toList();
    }

    private void sendState(int index, List<Member> members) {
        var seat = seats[index];
        seat.peer.send(new State(code, type.id(), mode, phase, paused(), end, index, seat.lastSeq,
                members, phase == Phase.WAITING ? null : game.view(index)));
    }
}
