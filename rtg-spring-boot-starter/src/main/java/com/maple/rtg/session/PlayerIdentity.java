package com.maple.rtg.session;

import java.util.Objects;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.maple.rtg.platform.ChannelGames;
import com.maple.rtg.protocol.SessionEvent;

/** Stable platform identity. Login credentials are never part of the client profile. */
public record PlayerIdentity(String id, String nickname, String avatarUrl, String openId, String thirdId,
                             @JsonIgnore ChannelGames.Player channelPlayer, @JsonIgnore JsonNode platformData) {
    public PlayerIdentity(String id, String nickname, String avatarUrl, String openId, String thirdId) {
        this(id, nickname, avatarUrl, openId, thirdId, null, MissingNode.getInstance());
    }
    public PlayerIdentity {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("A stable player id is required");
        nickname = Objects.requireNonNullElse(nickname, "");
        avatarUrl = Objects.requireNonNullElse(avatarUrl, "");
        platformData = platformData.deepCopy();
    }

    public JsonNode platformData() { return platformData.deepCopy(); }
    @Override public String toString() { return "PlayerIdentity[id=" + id + "]"; }
    public SessionEvent.Profile profile() { return new SessionEvent.Profile(id, nickname, avatarUrl); }
}
