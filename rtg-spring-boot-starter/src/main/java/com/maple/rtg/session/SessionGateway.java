package com.maple.rtg.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.exc.InvalidTypeIdException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import com.maple.rtg.game.RuleViolation;
import com.maple.rtg.protocol.RoomCommand;
import com.maple.rtg.protocol.RoomEvent;
import com.maple.rtg.protocol.SessionEvent;
import com.maple.rtg.room.Peer;
import com.maple.rtg.room.Rooms;
import com.maple.rtg.transport.GameEndpoint;

/** One account directory and command dispatcher for every transport in this JVM. */
public final class SessionGateway implements GameEndpoint {
    private static final long IDLE = 60_000;
    private static final long RETAIN = 600_000;
    private final Rooms rooms;
    private final ObjectReader requests;
    private final PlayerAuthenticator auth;
    private final Predicate<String> checkVersion;
    private final ApplicationEventPublisher events;
    private final LongSupplier clock;
    private final Map<String, ClientCommand> extensions;
    private final boolean requireLogin;
    private final Set<Link> connections = ConcurrentHashMap.newKeySet();
    private final Map<String, Account> accounts = new HashMap<>();
    private final Map<String, Account> tickets = new HashMap<>();
    // Only account-directory mutations hold this monitor. Room and business callbacks can re-enter the gateway.
    private final Object directory = new Object();

    private static final class Account {
        final Map<String, Object> attributes = new ConcurrentHashMap<>();
        volatile PlayerIdentity identity;
        String ticket;
        Link online;
        long offlineAt;
        boolean settlementPending;
    }

    public SessionGateway(Rooms rooms, ObjectMapper json, PlayerAuthenticator auth, Predicate<String> checkVersion,
                          ApplicationEventPublisher events, List<ClientCommand> extensions, LongSupplier clock) {
        this(rooms, json, auth, checkVersion, events, extensions, clock, false);
    }

    public SessionGateway(Rooms rooms, ObjectMapper json, PlayerAuthenticator auth, Predicate<String> checkVersion,
                          ApplicationEventPublisher events, List<ClientCommand> extensions, LongSupplier clock, boolean requireLogin) {
        this.rooms = rooms;
        this.requests = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.auth = auth;
        this.checkVersion = checkVersion;
        this.events = events;
        this.extensions = extensions.stream().collect(Collectors.toUnmodifiableMap(ClientCommand::op, c -> c));
        this.clock = clock;
        this.requireLogin = requireLogin;
    }

    @Override public Connection connect(Consumer<RoomEvent> send, Runnable close) {
        return connect(send, close, "");
    }

    @Override public Connection connect(Consumer<RoomEvent> send, Runnable close, String remoteIp) {
        var link = new Link(send, close, remoteIp);
        connections.add(link);
        return link;
    }

    private final class Link implements Connection, Peer {
        final Consumer<RoomEvent> output;
        final Runnable close;
        final String ip;
        volatile long lastSeen = clock.getAsLong();
        volatile boolean ended;
        volatile Account account;
        volatile PlayerIdentity identity;

        Link(Consumer<RoomEvent> output, Runnable close, String ip) {
            this.output = output;
            this.close = close;
            this.ip = ip;
        }

        @Override public String playerId() { return identity == null ? null : identity.id(); }
        @Override public boolean connected() { return !ended; }
        @Override public void send(RoomEvent event) { if (!ended) output.accept(event); }
        @Override public void disconnect() { end(this, null, false); }

        @Override public synchronized void receive(String payload) {
            if (ended) return;
            lastSeen = clock.getAsLong();
            try {
                if (!(requests.readTree(payload) instanceof ObjectNode request)) throw new RuleViolation("BAD_MESSAGE");
                String op = text(request, "op");
                switch (op) {
                    case "login", "guest", "relogin" -> {
                        if (requireLogin && op.equals("guest")) throw new RuleViolation("LOGIN_REQUIRED");
                        try {
                            login(this, op, request);
                        } catch (RuleViolation e) {
                            send(new RoomEvent.Error(e.getMessage()));
                            if (!"ALREADY_ACTIVE".equals(e.getMessage())) end(this, "LOGIN_REJECTED", false);
                        }
                    }
                    case "logout" -> end(this, "LOGOUT", true);
                    case "checkVersion" -> {
                        boolean accepted = checkVersion.test(text(request, "version"));
                        send(new SessionEvent.Version(accepted));
                        if (!accepted) end(this, "VERSION_REJECTED", false);
                    }
                    default -> dispatch(this, op, request);
                }
            } catch (InvalidTypeIdException e) {
                send(new RoomEvent.Error("UNKNOWN_OP"));
            } catch (IOException e) {
                send(new RoomEvent.Error("BAD_MESSAGE"));
            } catch (RuleViolation e) {
                send(new RoomEvent.Error(e.getMessage()));
            }
        }
    }

    private void dispatch(Link link, String op, ObjectNode request) throws IOException {
        switch (op) {
            case "ping" -> link.send(new SessionEvent.Pong(request.path("pingTime").asLong()));
            case "heartbeat" -> link.send(new SessionEvent.Heartbeat());
            case "userInfo", "locateRoom" -> {
                if (link.account == null) throw new RuleViolation("LOGIN_REQUIRED");
                if (op.equals("userInfo")) link.send(link.identity.profile());
                else {
                    var room = rooms.roomOfPlayer(link.playerId());
                    link.send(new SessionEvent.Location(room == null ? null : room.code()));
                }
            }
            default -> {
                if (requireLogin && link.account == null) throw new RuleViolation("LOGIN_REQUIRED");
                var extension = extensions.get(op);
                if (extension != null) extension.handle(link, request);
                else {
                    RoomCommand cmd = RoomCommand.READER.readValue(request);
                    if (!rooms.dispatch(link, cmd)) throw new RuleViolation("UNKNOWN_OP");
                }
            }
        }
    }

    private void login(Link link, String op, ObjectNode request) {
        if (link.account != null || !rooms.inLobby(link)) throw new RuleViolation("ALREADY_ACTIVE");
        PlayerIdentity profile = switch (op) {
            case "guest" -> new PlayerIdentity("guest-" + UUID.randomUUID(), text(request, "nickname"), "", null, null);
            case "login" -> auth.authenticate(request, link.ip);
            default -> null;
        };
        Link previous;
        String ticket;
        PlayerIdentity identity;
        synchronized (directory) {
            if (link.ended) return;
            Account account;
            if (op.equals("relogin")) {
                account = tickets.get(text(request, "onlineToken"));
                if (account == null || expired(account)) throw new RuleViolation("INVALID_LOGIN");
            } else {
                if (profile == null) throw new RuleViolation("INVALID_LOGIN");
                account = accounts.get(profile.id());
                if (account == null || expired(account)) {
                    if (account != null) tickets.remove(account.ticket);
                    account = new Account();
                    accounts.put(profile.id(), account);
                }
                if (account.settlementPending) throw new RuleViolation("SETTLEMENT_PENDING");
                account.identity = profile;
            }
            previous = account.online;
            if (previous != null) markEnded(previous, false);
            tickets.remove(account.ticket);
            account.ticket = UUID.randomUUID().toString();
            tickets.put(account.ticket, account);
            account.online = link;
            identity = account.identity;
            link.identity = identity;
            link.account = account;
            ticket = account.ticket;
        }
        if (previous != null) finishEnd(previous, "REPLACED");
        if (!link.connected()) return;
        events.publishEvent(new PlayerLifecycle(PlayerLifecycle.Kind.INITIALIZED, identity));
        link.send(new SessionEvent.Login(identity.id(), ticket));
        link.send(identity.profile());
        rooms.replacePlayer(identity.id(), link);
        if (link.connected()) events.publishEvent(new PlayerLifecycle(PlayerLifecycle.Kind.LOGIN, identity));
    }

    private boolean expired(Account account) {
        return account.online == null && !account.settlementPending && clock.getAsLong() - account.offlineAt >= RETAIN;
    }

    private void markEnded(Link link, boolean revoke) {
        link.ended = true;
        connections.remove(link);
        if (link.account != null && link.account.online == link) {
            if (revoke) tickets.remove(link.account.ticket);
            link.account.online = null;
            link.account.offlineAt = clock.getAsLong();
        }
    }

    private void finishEnd(Link link, String reason) {
        try {
            if (reason != null) link.output.accept(new SessionEvent.Logout(reason));
            rooms.disconnect(link);
            if (link.identity != null) events.publishEvent(new PlayerLifecycle(PlayerLifecycle.Kind.EXIT, link.identity));
        } finally {
            if (reason != null) link.close.run();
        }
    }

    private void end(Link link, String reason, boolean revoke) {
        synchronized (directory) {
            if (link.ended) return;
            markEnded(link, revoke);
        }
        finishEnd(link, reason);
    }

    public PlayerIdentity find(String playerId) {
        synchronized (directory) {
            var account = accounts.get(playerId);
            return account == null || expired(account) ? null : account.identity;
        }
    }

    public PlayerIdentity findOrLoad(long playerId) {
        var cached = find(Long.toString(playerId));
        if (cached != null) return cached;
        var loaded = auth.findById(playerId);
        if (loaded == null) return null;
        synchronized (directory) {
            var current = find(loaded.id());
            if (current != null) return current;
            var account = new Account();
            account.identity = loaded;
            account.offlineAt = clock.getAsLong();
            var previous = accounts.put(loaded.id(), account);
            if (previous != null) tickets.remove(previous.ticket);
        }
        events.publishEvent(new PlayerLifecycle(PlayerLifecycle.Kind.INITIALIZED, loaded));
        return loaded;
    }

    public PlayerIdentity findByOpenId(String openId) { return findExternal(openId, true); }
    public PlayerIdentity findByThirdId(String thirdId) { return findExternal(thirdId, false); }

    private PlayerIdentity findExternal(String key, boolean openId) {
        if (key == null || key.isBlank()) return null;
        synchronized (directory) {
            return accounts.values().stream().filter(a -> !expired(a)).map(a -> a.identity)
                    .filter(p -> key.equals(openId ? p.openId() : p.thirdId())).findFirst().orElse(null);
        }
    }

    public List<PlayerIdentity> onlinePlayers() {
        synchronized (directory) {
            return accounts.values().stream().filter(a -> a.online != null).map(a -> a.identity).toList();
        }
    }

    public Map<String, Object> attributes(String playerId) {
        synchronized (directory) {
            var account = accounts.get(playerId);
            if (account == null || expired(account)) throw new RuleViolation("UNKNOWN_PLAYER");
            return account.attributes;
        }
    }

    public void kick(String playerId) {
        Link active;
        synchronized (directory) {
            var account = accounts.get(playerId);
            if (account == null) return;
            tickets.remove(account.ticket);
            active = account.online;
            if (active != null) markEnded(active, false);
        }
        if (active != null) finishEnd(active, "ADMIN");
    }

    /** Protect an account while the business is completing a platform settlement. */
    public void settlementPending(String playerId, boolean pending) {
        synchronized (directory) {
            var account = accounts.get(playerId);
            if (account == null) throw new RuleViolation("UNKNOWN_PLAYER");
            account.settlementPending = pending;
        }
    }

    public void announce(String content, int level) {
        broadcast(player -> true, new SessionEvent.Notice(content, level));
    }

    public void broadcast(Predicate<PlayerIdentity> recipients, RoomEvent event) {
        for (Link link : connections) {
            if (link.identity != null && recipients.test(link.identity)) link.send(event);
        }
    }

    public boolean sendTo(String playerId, RoomEvent event) {
        Link link;
        synchronized (directory) {
            var account = accounts.get(playerId);
            link = account == null ? null : account.online;
        }
        if (link == null) return false;
        link.send(event);
        return true;
    }

    @Scheduled(fixedDelay = 5000)
    public void maintain() {
        long now = clock.getAsLong();
        for (Link link : connections) {
            if (now - link.lastSeen >= IDLE) end(link, "IDLE", false);
            else if (link.account != null) link.send(new SessionEvent.Heartbeat());
        }
        synchronized (directory) {
            accounts.values().removeIf(account -> {
                if (!expired(account)) return false;
                tickets.remove(account.ticket);
                return true;
            });
        }
    }

    private static String text(ObjectNode request, String field) {
        var v = request.path(field);
        if (!v.isTextual() || v.textValue().isBlank()) throw new RuleViolation("BAD_MESSAGE");
        return v.textValue();
    }
}
