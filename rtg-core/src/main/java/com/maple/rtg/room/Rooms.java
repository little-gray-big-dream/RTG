package com.maple.rtg.room;

import java.security.SecureRandom;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import com.maple.rtg.game.GameType;
import com.maple.rtg.game.RuleViolation;
import com.maple.rtg.protocol.RoomCommand;
import com.maple.rtg.protocol.RoomError;
import com.maple.rtg.protocol.RoomEvent;

public final class Rooms {
    private static final System.Logger LOG = System.getLogger(Rooms.class.getName());
    private final Map<String, GameType> types;
    private final Map<String, Room> rooms = new ConcurrentHashMap<>();
    private final Map<Peer, Room> connections = Collections.synchronizedMap(new IdentityHashMap<>());
    private final Map<String, Room> players = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final LongSupplier now;
    private final Matchmaking matchmaking;

    public Rooms(List<GameType> games, LongSupplier now) {
        this.types = games.stream().collect(Collectors.toUnmodifiableMap(GameType::id, Function.identity()));
        this.now = now;
        this.matchmaking = new Matchmaking(this, now);
    }

    public synchronized Room create(String gameId, Peer peer) {
        return create(gameId, type(gameId).seats(), peer);
    }

    public synchronized Room create(String gameId, int capacity, Peer peer) {
        requireLobby(peer);
        return privateRoom(gameId, capacity, List.of(peer));
    }

    /** Provision an empty waiting room. Its game starts through the normal ready flow. */
    public synchronized Room create(String gameId, int capacity) {
        return privateRoom(gameId, capacity, List.of());
    }

    private Room privateRoom(String gameId, int capacity, List<Peer> participants) {
        var type = type(gameId);
        if (capacity != 0) validateCapacity(type, capacity);
        return open(type, capacity, false, null, participants);
    }

    public synchronized Room match(String gameId, Peer peer) {
        requireLobby(peer);
        for (Room room : rooms.values()) {
            if (room.matches(gameId) && room.tryJoin(peer)) return room;
        }
        var type = type(gameId);
        return open(type, type.seats(), true, null, List.of(peer));
    }

    public synchronized Room openTable(String gameId, int capacity) {
        var type = type(gameId);
        validateCapacity(type, capacity);
        var room = newRoom(type, capacity, false, null);
        room.openTable();
        rooms.put(room.code(), room);
        return room;
    }

    public synchronized void close(String code) {
        var room = get(code);
        rooms.remove(code, room);
        room.close();
    }

    Room open(GameType type, int capacity, boolean matched, String channel, List<Peer> peers) {
        var room = newRoom(type, capacity, matched, channel);
        if (!peers.isEmpty()) room.joinGroup(peers);
        rooms.put(room.code(), room);
        return room;
    }

    private Room newRoom(GameType type, int capacity, boolean matched, String channel) {
        return new Room(number(6, rooms), type, capacity, matched, channel, now, this);
    }

    String number(int digits, Map<String, ?> assigned) {
        int lower = (int) Math.pow(10, digits - 1);
        for (int i = 0; i < 100; i++) {
            String code = Integer.toString(random.nextInt(lower, lower * 10));
            if (!assigned.containsKey(code)) return code;
        }
        throw new RuleViolation(RoomError.ROOM_UNAVAILABLE);
    }

    GameType type(String gameId) {
        var type = types.get(gameId);
        if (type == null) throw new RuleViolation(RoomError.UNKNOWN_GAME);
        return type;
    }

    static void validateCapacity(GameType type, int capacity) {
        if (capacity < type.minimumSeats() || capacity > type.seats()) throw new RuleViolation(RoomError.INVALID_CAPACITY);
    }

    void requireLobby(Peer peer) {
        requireConnected(peer);
        if (roomOf(peer) != null || roomOfPlayer(peer.playerId()) != null) throw new RuleViolation(RoomError.ALREADY_IN_ROOM);
        if (matchmaking.queued(peer)) throw new RuleViolation(RoomError.ALREADY_QUEUED);
    }

    public synchronized boolean inLobby(Peer peer) {
        return roomOf(peer) == null && roomOfPlayer(peer.playerId()) == null && !matchmaking.queued(peer);
    }

    public synchronized Room join(String code, Peer peer) {
        requireLobby(peer);
        var room = get(code);
        if (!room.tryJoin(peer)) throw new RuleViolation(RoomError.ROOM_UNAVAILABLE);
        return room;
    }

    public synchronized Room resume(String code, String token, Peer peer) {
        requireConnected(peer);
        if (roomOf(peer) != null) throw new RuleViolation(RoomError.ALREADY_IN_ROOM);
        if (matchmaking.queued(peer)) throw new RuleViolation(RoomError.ALREADY_QUEUED);
        var room = get(code);
        Room existing = roomOfPlayer(peer.playerId());
        if (existing != null && existing != room) throw new RuleViolation(RoomError.ALREADY_IN_ROOM);
        room.resume(token, peer);
        return room;
    }

    /** Called after authenticating a replacement connection. */
    public synchronized Room replacePlayer(String playerId, Peer peer) {
        requireConnected(peer);
        if (playerId == null || !playerId.equals(peer.playerId())) throw new RuleViolation(RoomError.INVALID_TOKEN);
        Room room = roomOfPlayer(playerId);
        if (room == null) return null;
        Room active = roomOf(peer);
        if (active != null && active != room) throw new RuleViolation(RoomError.ALREADY_IN_ROOM);
        return room.replace(playerId, peer) ? room : null;
    }

    /** Trusted game-server operation for transferring an occupied seat to another participant. */
    public synchronized void replaceSeat(String code, int seat, Peer replacement) {
        requireLobby(replacement);
        get(code).replaceSeat(seat, replacement);
    }

    public synchronized boolean removeSeat(String code, int seat) { return get(code).removeSeat(seat); }

    public synchronized boolean removePlayer(String playerId) {
        var room = roomOfPlayer(playerId);
        return room != null && room.removePlayer(playerId);
    }

    public Room get(String code) {
        var room = rooms.get(code);
        if (room == null) throw new RuleViolation(RoomError.ROOM_NOT_FOUND);
        return room;
    }

    public Room roomOf(Peer peer) { return connections.get(peer); }
    public Room roomOfPlayer(String id) { return id == null ? null : players.get(id); }
    public List<Room> all() { return List.copyOf(rooms.values()); }
    public synchronized List<RoomEvent.Queued> queues() { return matchmaking.queues(); }

    public synchronized List<String> queueMembers(String game, String channel, int capacity, String invite) {
        return matchmaking.members(game, channel, capacity, invite);
    }

    void attached(Room room, Peer peer) {
        connections.put(peer, room);
        if (peer.playerId() != null) players.put(peer.playerId(), room);
    }

    void detached(Room room, Peer peer, String playerId) {
        if (peer != null) connections.remove(peer, room);
        if (playerId != null) players.remove(playerId, room);
    }

    public synchronized void disconnect(Peer peer) {
        matchmaking.disconnect(peer);
        var room = roomOf(peer);
        if (room != null) room.disconnect(peer);
    }

    public void step() {
        synchronized (this) { matchmaking.expire(); }
        for (Room room : rooms.values()) {
            try {
                room.step();
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.WARNING, "Room " + room.code() + " failed during its scheduled step", e);
            }
            if (room.reclaimable()) rooms.remove(room.code(), room);
        }
    }

    /** Dispatches room messages from any transport and returns false for extension commands. */
    public boolean dispatch(Peer peer, RoomCommand command) {
        switch (command) {
            case RoomCommand.Create c -> create(c.game(), peer);
            case RoomCommand.CreateSized c -> create(c.game(), c.capacity(), peer);
            case RoomCommand.Match c -> match(c.game(), peer);
            case RoomCommand.Join c -> join(c.room(), peer);
            case RoomCommand.Resume c -> resume(c.room(), c.token(), peer);
            case RoomCommand.Ready ignored -> active(peer).ready(peer);
            case RoomCommand.Input c -> active(peer).input(peer, c.seq(), c.action());
            case RoomCommand.Chat c -> active(peer).chat(peer, c.text(), c.contentType());
            case RoomCommand.Voice c -> active(peer).voice(peer, c.body());
            case RoomCommand.Leave ignored -> {
                active(peer).leave(peer);
                peer.send(new RoomEvent.Left());
            }
            default -> {
                synchronized (this) {
                    requireConnected(peer);
                    return matchmaking.dispatch(peer, command);
                }
            }
        }
        return true;
    }

    private Room active(Peer peer) {
        var room = roomOf(peer);
        if (room == null) throw new RuleViolation(RoomError.NOT_IN_ROOM);
        return room;
    }

    private static void requireConnected(Peer peer) {
        if (!peer.connected()) throw new RuleViolation(RoomError.NOT_IN_ROOM);
    }
}
