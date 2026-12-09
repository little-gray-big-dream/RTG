package rtg.room;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Arrays;
import java.util.UUID;
import java.util.function.LongSupplier;
import rtg.game.Game;
import rtg.game.GameType;
import rtg.game.RuleViolation;
import rtg.protocol.GameMode;
import rtg.protocol.RoomError;
import rtg.protocol.RoomEvent.End;
import rtg.protocol.RoomEvent.Joined;
import rtg.protocol.RoomEvent.Member;
import rtg.protocol.RoomEvent.Phase;
import rtg.protocol.RoomEvent.State;

public final class Room {
    private static final long GRACE_MILLIS = 60_000;
    private final String code;
    private final GameType type;
    private final boolean matched;
    private final LongSupplier now;
    private final Seat[] seats;
    private Phase phase = Phase.WAITING;
    private final Game game;
    private final GameMode mode;
    private End end;

    private static final class Seat {
        final String token = UUID.randomUUID().toString();
        Peer peer;
        boolean ready;
        long expiresAt;
        int lastSeq;

        Seat(Peer peer) { this.peer = peer; }
    }

    Room(String code, GameType type, boolean matched, LongSupplier now) {
        this.code = code;
        this.type = type;
        this.matched = matched;
        this.now = now;
        this.seats = new Seat[type.seats()];
        this.game = type.factory().get();
        this.mode = game instanceof Game.Realtime ? GameMode.REALTIME : GameMode.TURN_BASED;
    }

    public String code() { return code; }

    boolean matches(String id) { return matched && type.id().equals(id); }

    synchronized boolean tryJoin(Peer peer) {
        if (phase != Phase.WAITING) return false;
        for (int i = 0; i < seats.length; i++) {
            if (seats[i] == null) {
                seats[i] = new Seat(peer);
                welcome(i);
                return true;
            }
        }
        return false;
    }

    synchronized void resume(String token, Peer peer) {
        expire();
        for (int i = 0; i < seats.length; i++) {
            var seat = seats[i];
            if (seat == null || !seat.token.equals(token)) continue;
            if (seat.peer != null) throw new RuleViolation(RoomError.SEAT_ONLINE);
            seat.peer = peer;
            startIfReady();
            welcome(i);
            return;
        }
        throw new RuleViolation(RoomError.INVALID_TOKEN);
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
        if (phase == Phase.WAITING && Arrays.stream(seats).allMatch(s -> s != null && s.peer != null && s.ready)) {
            phase = Phase.PLAYING;
        }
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
        if (phase == Phase.PLAYING && game instanceof Game.Realtime realtime && !paused()) {
            realtime.tick();
            afterMove();
        }
    }

    public synchronized void disconnect(Peer peer) {
        for (Seat seat : seats) {
            if (seat != null && seat.peer == peer) {
                seat.peer = null;
                seat.expiresAt = now.getAsLong() + GRACE_MILLIS;
                broadcast();
                return;
            }
        }
    }

    public synchronized void leave(Peer peer) {
        remove(indexOf(peer), End.LEFT);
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
        if (changed) broadcast();
    }

    private void remove(int index, End reason) {
        seats[index] = null;
        if (phase == Phase.PLAYING || empty()) finish(reason);
    }

    private void finish(End reason) {
        phase = Phase.FINISHED;
        end = reason;
    }

    synchronized boolean empty() { return Arrays.stream(seats).allMatch(s -> s == null); }

    private boolean paused() {
        return phase == Phase.PLAYING && Arrays.stream(seats).anyMatch(s -> s == null || s.peer == null);
    }

    private int indexOf(Peer peer) {
        for (int i = 0; i < seats.length; i++) {
            if (seats[i] != null && seats[i].peer == peer) return i;
        }
        throw new RuleViolation(RoomError.NOT_IN_ROOM);
    }

    private void broadcast() {
        for (int i = 0; i < seats.length; i++) {
            if (seats[i] != null && seats[i].peer != null) sendState(i);
        }
    }

    private void sendState(int index) {
        var members = Arrays.stream(seats).map(s -> s == null ? null : new Member(s.peer != null, s.ready)).toList();
        var seat = seats[index];
        seat.peer.send(new State(code, type.id(), mode, phase, paused(), end, index, seat.lastSeq,
                members, phase == Phase.WAITING ? null : game.view(index)));
    }
}
