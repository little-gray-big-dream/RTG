package com.maple.rtg.protocol;

public interface SessionEvent extends RoomEvent {
    record Login(String playerId, String onlineToken) implements SessionEvent {}
    record Profile(String playerId, String nickname, String avatarUrl) implements SessionEvent {}
    record Logout(String reason) implements SessionEvent {}
    record Pong(long pingTime) implements SessionEvent {}
    record Heartbeat() implements SessionEvent {}
    record Version(boolean accepted) implements SessionEvent {}
    record Location(String room) implements SessionEvent {}
    record Notice(String content, int level) implements SessionEvent {}
}
