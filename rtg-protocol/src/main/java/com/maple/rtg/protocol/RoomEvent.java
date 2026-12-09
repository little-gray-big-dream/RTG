package com.maple.rtg.protocol;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.util.List;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = RoomEvent.Joined.class, name = "joined"),
        @JsonSubTypes.Type(value = RoomEvent.State.class, name = "state"),
        @JsonSubTypes.Type(value = RoomEvent.Left.class, name = "left"),
        @JsonSubTypes.Type(value = RoomEvent.Queued.class, name = "queued"),
        @JsonSubTypes.Type(value = RoomEvent.QueueLeft.class, name = "queueLeft"),
        @JsonSubTypes.Type(value = RoomEvent.Invite.class, name = "invite"),
        @JsonSubTypes.Type(value = RoomEvent.InviteRevoked.class, name = "inviteRevoked"),
        @JsonSubTypes.Type(value = RoomEvent.Chat.class, name = "chat"),
        @JsonSubTypes.Type(value = RoomEvent.Voice.class, name = "voice"),
        @JsonSubTypes.Type(value = SessionEvent.Login.class, name = "login"),
        @JsonSubTypes.Type(value = SessionEvent.Profile.class, name = "profile"),
        @JsonSubTypes.Type(value = SessionEvent.Logout.class, name = "logout"),
        @JsonSubTypes.Type(value = SessionEvent.Pong.class, name = "pong"),
        @JsonSubTypes.Type(value = SessionEvent.Heartbeat.class, name = "heartbeat"),
        @JsonSubTypes.Type(value = SessionEvent.Version.class, name = "version"),
        @JsonSubTypes.Type(value = SessionEvent.Location.class, name = "location"),
        @JsonSubTypes.Type(value = SessionEvent.Notice.class, name = "notice"),
        @JsonSubTypes.Type(value = RoomEvent.Error.class, name = "error")
})
public interface RoomEvent {
    enum Phase { WAITING, PLAYING, FINISHED }
    enum End { COMPLETED, LEFT, TIMEOUT, CLOSED }
    record Member(boolean online, boolean ready) {}

    record Joined(String room, int you, String token) implements RoomEvent {}
    record State(String room, String gameId, GameMode mode, Phase phase, boolean paused, End end,
                 int you, int lastSeq, List<Member> seats, Object game) implements RoomEvent {}
    record Left() implements RoomEvent {}
    record Queued(String game, String channel, int capacity, String invite, int waiting) implements RoomEvent {}
    record QueueLeft(String reason) implements RoomEvent {}
    record Invite(String code, String game, String channel, int capacity, long expiresAt) implements RoomEvent {}
    record InviteRevoked(String code) implements RoomEvent {}
    record Chat(String room, int seat, String playerId, String text, int contentType) implements RoomEvent {}
    record Voice(String room, int seat, String playerId, String body) implements RoomEvent {}
    record Error(String code) implements RoomEvent {}
}
