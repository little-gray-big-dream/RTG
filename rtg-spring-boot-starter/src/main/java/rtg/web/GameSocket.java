package rtg.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.InvalidTypeIdException;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import rtg.game.RuleViolation;
import rtg.protocol.RoomCommand;
import rtg.protocol.RoomError;
import rtg.protocol.RoomEvent;
import rtg.room.Room;
import rtg.room.Rooms;

public class GameSocket extends TextWebSocketHandler {
    private static final String CLIENT = Client.class.getName();
    private final ObjectMapper json;
    private final Rooms rooms;

    public GameSocket(ObjectMapper json, Rooms rooms) {
        this.json = json;
        this.rooms = rooms;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        session.setTextMessageSizeLimit(8192);
        session.getAttributes().put(CLIENT, new Client(session, json));
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        var client = (Client) session.getAttributes().get(CLIENT);
        if (client == null) return;
        synchronized (client) {
            if (client.closed()) return;
            try {
                RoomCommand msg = RoomCommand.READER.readValue(message.getPayload());
                if (msg == null) throw new RuleViolation(RoomError.BAD_MESSAGE);
                command(client, msg);
            } catch (InvalidTypeIdException e) {
                String op = e.getTypeId();
                var code = op == null || op.isBlank() ? RoomError.BAD_MESSAGE : RoomError.UNKNOWN_OP;
                client.send(new RoomEvent.Error(code.name()));
            } catch (JsonProcessingException e) {
                client.send(new RoomEvent.Error(RoomError.BAD_MESSAGE.name()));
            } catch (RuleViolation e) {
                client.send(new RoomEvent.Error(e.getMessage()));
            }
        }
    }

    private void command(Client client, RoomCommand msg) {
        switch (msg) {
            case RoomCommand.Create c -> {
                requireLobby(client);
                client.room = rooms.create(c.game(), client);
            }
            case RoomCommand.Match c -> {
                requireLobby(client);
                client.room = rooms.match(c.game(), client);
            }
            case RoomCommand.Join c -> {
                requireLobby(client);
                client.room = rooms.join(c.room(), client);
            }
            case RoomCommand.Resume c -> {
                requireLobby(client);
                client.room = rooms.resume(c.room(), c.token(), client);
            }
            case RoomCommand.Ready ignored -> room(client).ready(client);
            case RoomCommand.Input c -> room(client).input(client, c.seq(), c.action());
            case RoomCommand.Leave ignored -> {
                room(client).leave(client);
                client.room = null;
                client.send(new RoomEvent.Left());
            }
        }
    }

    private static void requireLobby(Client client) {
        if (client.room != null) throw new RuleViolation(RoomError.ALREADY_IN_ROOM);
    }

    private static Room room(Client client) {
        if (client.room == null) throw new RuleViolation(RoomError.NOT_IN_ROOM);
        return client.room;
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        var client = (Client) session.getAttributes().remove(CLIENT);
        if (client != null) client.disconnected();
    }
}
