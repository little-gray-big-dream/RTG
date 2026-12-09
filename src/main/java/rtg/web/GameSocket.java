package rtg.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import rtg.game.RuleViolation;
import rtg.room.Room;
import rtg.room.Rooms;

@Component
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
                var msg = json.readTree(message.getPayload());
                if (!(msg instanceof ObjectNode)) throw new RuleViolation("BAD_MESSAGE");
                command(client, msg);
            } catch (JsonProcessingException e) {
                client.send(Map.of("type", "error", "code", "BAD_MESSAGE"));
            } catch (RuleViolation e) {
                client.send(Map.of("type", "error", "code", e.getMessage()));
            }
        }
    }

    private void command(Client client, JsonNode msg) {
        String op = text(msg, "op");
        switch (op) {
            case "create", "match", "join", "resume" -> {
                if (client.room != null) throw new RuleViolation("ALREADY_IN_ROOM");
                client.room = switch (op) {
                    case "create" -> rooms.create(text(msg, "game"), client);
                    case "match" -> rooms.match(text(msg, "game"), client);
                    case "join" -> rooms.join(text(msg, "room"), client);
                    default -> rooms.resume(text(msg, "room"), text(msg, "token"), client);
                };
            }
            case "ready" -> room(client).ready(client);
            case "input" -> {
                if (!msg.path("seq").isInt() || !(msg.get("action") instanceof ObjectNode action)) {
                    throw new RuleViolation("BAD_MESSAGE");
                }
                room(client).input(client, msg.get("seq").intValue(), action);
            }
            case "leave" -> {
                room(client).leave(client);
                client.room = null;
                client.send(Map.of("type", "left"));
            }
            default -> throw new RuleViolation("UNKNOWN_OP");
        }
    }

    private static String text(JsonNode msg, String key) {
        var value = msg.path(key);
        if (!value.isTextual() || value.textValue().isBlank()) throw new RuleViolation("BAD_MESSAGE");
        return value.textValue();
    }

    private static Room room(Client client) {
        if (client.room == null) throw new RuleViolation("NOT_IN_ROOM");
        return client.room;
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        var client = (Client) session.getAttributes().remove(CLIENT);
        if (client != null) client.disconnected();
    }
}
