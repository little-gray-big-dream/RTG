package rtg.protocol;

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
}
