package rtg.protocol;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.util.List;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = RoomEvent.Joined.class, name = "joined"),
        @JsonSubTypes.Type(value = RoomEvent.State.class, name = "state"),
        @JsonSubTypes.Type(value = RoomEvent.Left.class, name = "left"),
        @JsonSubTypes.Type(value = RoomEvent.Error.class, name = "error")
})
public sealed interface RoomEvent {
    enum Phase { WAITING, PLAYING, FINISHED }
    enum End { COMPLETED, LEFT, TIMEOUT }
    record Member(boolean online, boolean ready) {}

    record Joined(String room, int you, String token) implements RoomEvent {}
    record State(String room, String gameId, GameMode mode, Phase phase, boolean paused, End end,
                 int you, int lastSeq, List<Member> seats, Object game) implements RoomEvent {}
    record Left() implements RoomEvent {}
    record Error(String code) implements RoomEvent {}
}
