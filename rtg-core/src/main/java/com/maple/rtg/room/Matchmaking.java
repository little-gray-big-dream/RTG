package com.maple.rtg.room;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;
import com.maple.rtg.game.RuleViolation;
import com.maple.rtg.protocol.RoomCommand;
import com.maple.rtg.protocol.RoomError;
import com.maple.rtg.protocol.RoomEvent;

/** All access is serialized by the owning Rooms directory. */
final class Matchmaking {
    private record Key(String game, String channel, int capacity, String code) {
        RoomEvent.Queued status(int count) { return new RoomEvent.Queued(game, channel, capacity, code, count); }
    }
    private record Invitation(Object owner, Key key, long expiresAt) {
        RoomEvent.Invite info() { return new RoomEvent.Invite(key.code, key.game, key.channel, key.capacity, expiresAt); }
    }
    private record Guest(Peer peer) {
        @Override public boolean equals(Object other) { return other instanceof Guest guest && peer == guest.peer; }
        @Override public int hashCode() { return System.identityHashCode(peer); }
    }

    private final Rooms rooms;
    private final LongSupplier now;
    private final Map<String, Invitation> invites = new HashMap<>();
    private final Map<Key, LinkedHashMap<Object, Peer>> queues = new HashMap<>();
    private final Map<Object, Key> waiting = new HashMap<>();

    Matchmaking(Rooms rooms, LongSupplier now) {
        this.rooms = rooms;
        this.now = now;
    }

    boolean dispatch(Peer peer, RoomCommand command) {
        switch (command) {
            case RoomCommand.Enqueue c -> enqueue(peer, key(c.game(), c.channel(), c.capacity(), null));
            case RoomCommand.EnqueueInvite c -> enqueue(peer, invite(c.code()).key);
            case RoomCommand.Assemble ignored -> assemble(ownQueue(peer));
            case RoomCommand.CancelQueue ignored -> {
                remove(peer, ownQueue(peer));
                peer.send(new RoomEvent.QueueLeft("cancelled"));
            }
            case RoomCommand.InviteCreate c -> {
                if (c.digits() < 4 || c.digits() > 9) throw new RuleViolation(RoomError.INVALID_INVITE);
                if (invites.size() >= 4096) throw new RuleViolation(RoomError.INVITE_UNAVAILABLE);
                long expiresAt = expiry(c.ttlSeconds());
                String code = rooms.number(c.digits(), invites);
                var invitation = new Invitation(identity(peer), key(c.game(), c.channel(), c.capacity(), code), expiresAt);
                invites.put(code, invitation);
                peer.send(invitation.info());
            }
            case RoomCommand.InviteLookup c -> peer.send(invite(c.code()).info());
            case RoomCommand.InviteRenew c -> {
                var old = ownedInvite(peer, c.code());
                var updated = new Invitation(old.owner, old.key, expiry(c.ttlSeconds()));
                invites.put(c.code(), updated);
                peer.send(updated.info());
            }
            case RoomCommand.InviteRevoke c -> {
                retire(ownedInvite(peer, c.code()), "revoked");
                peer.send(new RoomEvent.InviteRevoked(c.code()));
            }
            default -> { return false; }
        }
        return true;
    }

    private Key key(String game, String channel, int capacity, String code) {
        Rooms.validateCapacity(rooms.type(game), capacity);
        return new Key(game, channel, capacity, code);
    }

    private long expiry(int seconds) {
        if (seconds < 1 || seconds > 86_400) throw new RuleViolation(RoomError.INVALID_INVITE);
        return now.getAsLong() + 1000L * seconds;
    }

    private Object identity(Peer peer) { return peer.playerId() == null ? new Guest(peer) : peer.playerId(); }

    private Invitation ownedInvite(Peer peer, String code) {
        var entry = invite(code);
        if (!entry.owner.equals(identity(peer))) throw new RuleViolation(RoomError.INVITE_FORBIDDEN);
        return entry;
    }

    private Invitation invite(String code) {
        var entry = invites.get(code);
        if (entry != null && entry.expiresAt <= now.getAsLong()) {
            retire(entry, "expired");
            entry = null;
        }
        if (entry == null) throw new RuleViolation(RoomError.INVALID_INVITE);
        return entry;
    }

    void expire() {
        long time = now.getAsLong();
        invites.values().stream().filter(i -> i.expiresAt <= time).toList().forEach(i -> retire(i, "expired"));
    }

    private void retire(Invitation invite, String reason) {
        invites.remove(invite.key.code);
        var members = queues.remove(invite.key);
        if (members == null) return;
        members.forEach((id, peer) -> {
            waiting.remove(id);
            peer.send(new RoomEvent.QueueLeft(reason));
        });
    }

    boolean queued(Peer peer) {
        Key key = waiting.get(identity(peer));
        if (key == null) return false;
        if (key.code != null) {
            var invite = invites.get(key.code);
            if (invite.expiresAt <= now.getAsLong()) {
                retire(invite, "expired");
                return false;
            }
        }
        return true;
    }

    private Key ownQueue(Peer peer) {
        Object id = identity(peer);
        Key key = waiting.get(id);
        if (!queued(peer) || queues.get(key).get(id) != peer) throw new RuleViolation(RoomError.NOT_QUEUED);
        return key;
    }

    private void enqueue(Peer peer, Key key) {
        rooms.requireLobby(peer);
        if (waiting.size() >= 65_536) throw new RuleViolation(RoomError.QUEUE_FULL);
        var members = queues.computeIfAbsent(key, ignored -> new LinkedHashMap<>());
        Object id = identity(peer);
        members.put(id, peer);
        waiting.put(id, key);
        if (members.size() == key.capacity) {
            // Game factories may fail. Keep earlier participants queued and let the last entrant retry.
            try {
                assemble(key);
            } catch (RuntimeException ex) {
                remove(peer, key);
                throw ex;
            }
        } else {
            notifyWaiting(key, members);
        }
    }

    private void assemble(Key key) {
        var members = queues.get(key);
        var type = rooms.type(key.game);
        if (members.size() < type.minimumSeats()) throw new RuleViolation(RoomError.TOO_FEW_PLAYERS);
        rooms.open(type, members.size(), false, key.channel, List.copyOf(members.values()));
        members.keySet().forEach(waiting::remove);
        queues.remove(key);
    }

    void disconnect(Peer peer) {
        Object id = identity(peer);
        Key key = waiting.get(id);
        if (key != null && queues.get(key).get(id) == peer) remove(peer, key);
        if (peer.playerId() == null) {
            invites.values().stream().filter(invite -> invite.owner.equals(id)).toList().forEach(invite -> retire(invite, "revoked"));
        }
    }

    private void remove(Peer peer, Key key) {
        var members = queues.get(key);
        Object id = identity(peer);
        waiting.remove(id);
        members.remove(id);
        if (members.isEmpty()) queues.remove(key);
        else notifyWaiting(key, members);
    }

    private void notifyWaiting(Key key, Map<Object, Peer> members) {
        var status = key.status(members.size());
        members.values().forEach(peer -> peer.send(status));
    }

    List<RoomEvent.Queued> queues() {
        expire();
        return queues.entrySet().stream().map(group -> group.getKey().status(group.getValue().size())).toList();
    }

    List<String> members(String game, String channel, int capacity, String invite) {
        expire();
        var group = queues.get(new Key(game, channel, capacity, invite));
        return group == null ? List.of() : group.values().stream().map(Peer::playerId).toList();
    }
}
