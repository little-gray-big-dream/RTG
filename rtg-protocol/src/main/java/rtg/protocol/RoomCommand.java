package rtg.protocol;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.type.LogicalType;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "op")
@JsonSubTypes({
        @JsonSubTypes.Type(value = RoomCommand.Create.class, name = "create"),
        @JsonSubTypes.Type(value = RoomCommand.Join.class, name = "join"),
        @JsonSubTypes.Type(value = RoomCommand.Match.class, name = "match"),
        @JsonSubTypes.Type(value = RoomCommand.Ready.class, name = "ready"),
        @JsonSubTypes.Type(value = RoomCommand.Input.class, name = "input"),
        @JsonSubTypes.Type(value = RoomCommand.Resume.class, name = "resume"),
        @JsonSubTypes.Type(value = RoomCommand.Leave.class, name = "leave")
})
public sealed interface RoomCommand {
    ObjectReader READER = JsonMapper.builder()
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT, DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
                    DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
                    DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .withCoercionConfig(LogicalType.Textual, config -> config
                    .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
            .build().readerFor(RoomCommand.class);

    record Create(String game) implements RoomCommand {
        public Create { requireText(game); }
    }
    record Join(String room) implements RoomCommand {
        public Join { requireText(room); }
    }
    record Match(String game) implements RoomCommand {
        public Match { requireText(game); }
    }
    record Ready() implements RoomCommand {}
    record Input(int seq, ObjectNode action) implements RoomCommand {
        public Input { if (action == null) throw new IllegalArgumentException("action is required"); }
    }
    record Resume(String room, String token) implements RoomCommand {
        public Resume { requireText(room); requireText(token); }
    }
    record Leave() implements RoomCommand {}

    private static void requireText(String text) {
        if (text == null || text.isBlank()) throw new IllegalArgumentException("Expected nonblank text");
    }
}
