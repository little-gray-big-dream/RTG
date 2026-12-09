package rtg.room;

import java.security.SecureRandom;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import rtg.game.GameType;
import rtg.game.RuleViolation;
import rtg.protocol.RoomError;

public final class Rooms {
    private final Map<String, GameType> types;
    private final Map<String, Room> rooms = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final LongSupplier now;

    public Rooms(List<GameType> games, LongSupplier now) {
        this.types = games.stream().collect(Collectors.toUnmodifiableMap(GameType::id, Function.identity()));
        this.now = now;
    }

    public synchronized Room create(String gameId, Peer peer) {
        return open(gameId, false, peer);
    }

    public synchronized Room match(String gameId, Peer peer) {
        for (Room room : rooms.values()) {
            if (room.matches(gameId) && room.tryJoin(peer)) return room;
        }
        return open(gameId, true, peer);
    }

    private Room open(String gameId, boolean matched, Peer peer) {
        var type = types.get(gameId);
        if (type == null) throw new RuleViolation(RoomError.UNKNOWN_GAME);
        String code;
        do {
            code = Integer.toString(random.nextInt(100_000, 1_000_000));
        } while (rooms.containsKey(code));
        var room = new Room(code, type, matched, now);
        room.tryJoin(peer);
        rooms.put(code, room);
        return room;
    }

    public Room join(String code, Peer peer) {
        var room = get(code);
        if (!room.tryJoin(peer)) throw new RuleViolation(RoomError.ROOM_UNAVAILABLE);
        return room;
    }

    public Room resume(String code, String token, Peer peer) {
        var room = get(code);
        room.resume(token, peer);
        return room;
    }

    private Room get(String code) {
        var room = rooms.get(code);
        if (room == null) throw new RuleViolation(RoomError.ROOM_NOT_FOUND);
        return room;
    }

    public void step() {
        for (Room room : rooms.values()) {
            room.step();
            if (room.empty()) rooms.remove(room.code(), room);
        }
    }
}
