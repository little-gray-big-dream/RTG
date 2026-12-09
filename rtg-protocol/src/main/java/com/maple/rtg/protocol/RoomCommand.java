package com.maple.rtg.protocol;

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
        @JsonSubTypes.Type(value = RoomCommand.CreateSized.class, name = "createSized"),
        @JsonSubTypes.Type(value = RoomCommand.Enqueue.class, name = "enqueue"),
        @JsonSubTypes.Type(value = RoomCommand.EnqueueInvite.class, name = "enqueueInvite"),
        @JsonSubTypes.Type(value = RoomCommand.CancelQueue.class, name = "cancelQueue"),
        @JsonSubTypes.Type(value = RoomCommand.Assemble.class, name = "assemble"),
        @JsonSubTypes.Type(value = RoomCommand.InviteCreate.class, name = "inviteCreate"),
        @JsonSubTypes.Type(value = RoomCommand.InviteLookup.class, name = "inviteLookup"),
        @JsonSubTypes.Type(value = RoomCommand.InviteRenew.class, name = "inviteRenew"),
        @JsonSubTypes.Type(value = RoomCommand.InviteRevoke.class, name = "inviteRevoke"),
        @JsonSubTypes.Type(value = RoomCommand.Chat.class, name = "chat"),
        @JsonSubTypes.Type(value = RoomCommand.Voice.class, name = "voice"),
        @JsonSubTypes.Type(value = RoomCommand.Ready.class, name = "ready"),
        @JsonSubTypes.Type(value = RoomCommand.Input.class, name = "input"),
        @JsonSubTypes.Type(value = RoomCommand.Resume.class, name = "resume"),
        @JsonSubTypes.Type(value = RoomCommand.Leave.class, name = "leave")
})
public interface RoomCommand {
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
    record CreateSized(String game, int capacity) implements RoomCommand {
        public CreateSized { requireText(game); }
    }
    record Enqueue(String game, String channel, int capacity) implements RoomCommand {
        public Enqueue { requireText(game); requireText(channel); }
    }
    record EnqueueInvite(String code) implements RoomCommand {
        public EnqueueInvite { requireText(code); }
    }
    record CancelQueue() implements RoomCommand {}
    record Assemble() implements RoomCommand {}
    record InviteCreate(String game, String channel, int capacity, int ttlSeconds, int digits) implements RoomCommand {
        public InviteCreate { requireText(game); requireText(channel); }
    }
    record InviteLookup(String code) implements RoomCommand {
        public InviteLookup { requireText(code); }
    }
    record InviteRenew(String code, int ttlSeconds) implements RoomCommand {
        public InviteRenew { requireText(code); }
    }
    record InviteRevoke(String code) implements RoomCommand {
        public InviteRevoke { requireText(code); }
    }
    record Chat(String text, int contentType) implements RoomCommand {
        public Chat { requireText(text, 8192); }
    }
    record Voice(String body) implements RoomCommand {
        public Voice {
            requireText(body, 8192);
            java.util.Base64.getDecoder().decode(body);
        }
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
        requireText(text, 128);
    }

    private static void requireText(String text, int limit) {
        if (text == null || text.length() > limit || text.isBlank()) throw new IllegalArgumentException("Invalid text");
    }
}
