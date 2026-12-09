package com.maple.rtg.protocol;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RoomProtocolTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void joinUsesExistingWireFormatInBothDirections() throws Exception {
        var command = new RoomCommand.Join("123456");
        var wire = "{\"op\":\"join\",\"room\":\"123456\"}";
        assertEquals(json.readTree(wire), json.valueToTree(command));
        assertEquals(command, RoomCommand.READER.readValue(wire));
        var reply = new RoomEvent.Joined("123456", 1, "seat-token");
        var event = json.readTree(json.writeValueAsBytes(reply));
        assertEquals("joined", event.get("type").asText());
        assertEquals(reply, json.treeToValue(event, RoomEvent.class));
    }

    @Test
    void malformedFieldsAreRejectedBeforeRoomDispatch() {
        for (var wire : new String[]{
                "{\"op\":\"join\"}", "{\"op\":\"join\",\"room\":123456}", "{\"op\":\"join\",\"room\":\" \"}",
                "{\"op\":\"input\",\"seq\":1.5,\"action\":{}}", "{\"op\":\"input\",\"seq\":\"1\",\"action\":{}}",
                "{\"op\":\"input\",\"seq\":1,\"action\":null}"}) {
            assertThrows(JsonProcessingException.class, () -> RoomCommand.READER.readValue(wire), wire);
        }
    }

    @Test
    void roomExtensionsRoundTripAcrossTransports() throws Exception {
        var commands = java.util.List.of(new RoomCommand.CreateSized("rummy", 4),
                new RoomCommand.Enqueue("rummy", "east", 3), new RoomCommand.EnqueueInvite("123456"),
                new RoomCommand.Assemble(), new RoomCommand.CancelQueue(),
                new RoomCommand.InviteCreate("rummy", "east", 4, 60, 6), new RoomCommand.InviteLookup("123456"),
                new RoomCommand.InviteRenew("123456", 120), new RoomCommand.InviteRevoke("123456"),
                new RoomCommand.Chat("hi", 1), new RoomCommand.Voice("AQID"));
        for (var command : commands) {
            assertEquals(command, RoomCommand.READER.readValue(json.writeValueAsBytes(command)));
        }
        var events = java.util.List.of(new RoomEvent.Invite("123456", "rummy", "east", 4, 1000),
                new RoomEvent.Queued("rummy", "east", 4, null, 2), new RoomEvent.QueueLeft("cancelled"),
                new RoomEvent.InviteRevoked("123456"), new RoomEvent.Chat("123456", 1, "alice", "hi", 1),
                new RoomEvent.Voice("123456", 1, "alice", "AQID"));
        for (var event : events) {
            assertEquals(event, json.readValue(json.writeValueAsBytes(event), RoomEvent.class));
        }
        assertThrows(JsonProcessingException.class,
                () -> RoomCommand.READER.readValue("{\"op\":\"voice\",\"body\":\"?\"}"));
        assertThrows(IllegalArgumentException.class, () -> new RoomCommand.Resume("123456", "a".repeat(129)));
        assertThrows(IllegalArgumentException.class, () -> new RoomCommand.Chat("a".repeat(8193), 0));
    }
}
