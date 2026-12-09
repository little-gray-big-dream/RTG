package com.maple.rtg.session;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Map;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import com.fasterxml.jackson.databind.JsonNode;
import com.maple.rtg.game.RuleViolation;
import com.maple.rtg.platform.PlatformClient;
import com.maple.rtg.platform.ChannelGames;

public final class PlatformAuthenticator implements PlayerAuthenticator {
    private static final TypeReference<Map<String, Object>> FIELDS = new TypeReference<>() {};
    private final PlatformClient client;
    private final ObjectMapper json;

    public PlatformAuthenticator(PlatformClient client, ObjectMapper json) {
        this.client = client;
        this.json = json;
    }

    @Override
    public PlayerIdentity authenticate(ObjectNode credentials, String remoteIp) {
        var channelFields = channelFields(credentials);
        var fields = ChannelGames.userInfoExtensions(json, channelFields);
        for (String field : new String[]{"appKey", "token"}) {
            if (!credentials.path(field).isTextual() || credentials.get(field).textValue().isBlank()) {
                throw new RuleViolation("BAD_MESSAGE");
            }
            fields.put(field, credentials.get(field).textValue());
        }
        if (!credentials.path("gameId").isInt()) throw new RuleViolation("BAD_MESSAGE");
        fields.put("gameId", credentials.get("gameId").intValue());
        fields.put("ip", remoteIp);
        fields.put("isInit", true);
        JsonNode result;
        try {
            result = client.getUserInfo(fields);
        } catch (RestClientResponseException e) {
            throw platformFailure(e);
        } catch (RestClientException | IllegalStateException e) {
            throw new RuleViolation("PLATFORM_UNAVAILABLE");
        }
        Integer code = businessCode(result);
        if (code == null) throw new RuleViolation("INVALID_LOGIN");
        if (code != 0) throw new RuleViolation("PLATFORM_" + code);
        JsonNode data = result.path("data");
        long userId = data.path("userId").asLong(0);
        if (userId <= 0) throw new RuleViolation("INVALID_LOGIN");
        var player = new ChannelGames.Player(userId, credentials.get("token").textValue(), credentials.get("appKey").textValue(),
                credentials.get("gameId").intValue(), remoteIp, data.path("accountNum").asText(""), channelFields);
        return identity(data, player);
    }

    private Map<String, Object> channelFields(ObjectNode request) {
        var top = json.convertValue(request, FIELDS);
        top.remove("ext");
        var fields = ChannelGames.playerExtensions(json, top);
        JsonNode envelope = request.path("ext");
        if (envelope.isTextual()) {
            String text = envelope.textValue();
            if (text.isBlank()) return fields;
            try {
                envelope = json.readTree(text);
            } catch (JsonProcessingException e) {
                throw new RuleViolation("BAD_MESSAGE");
            }
        }
        if (envelope.isMissingNode() || envelope.isNull()) return fields;
        if (!envelope.isObject()) throw new RuleViolation("BAD_MESSAGE");
        fields.putAll(ChannelGames.playerExtensions(json, json.convertValue(envelope, FIELDS)));
        return fields;
    }

    private RuleViolation platformFailure(RestClientResponseException failure) {
        try {
            Integer code = businessCode(json.readTree(failure.getResponseBodyAsString()));
            if (code != null && code != 0) return new RuleViolation("PLATFORM_" + code);
        } catch (JsonProcessingException ignored) {
            // Proxies and gateways can return an HTML or plain-text error.
        }
        return new RuleViolation("PLATFORM_UNAVAILABLE");
    }

    private static Integer businessCode(JsonNode result) {
        if (result == null || !result.hasNonNull("code")) return null;
        try {
            return Integer.valueOf(result.get("code").asText());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override public PlayerIdentity findById(long id) {
        JsonNode result;
        try { result = client.getUserInfoById(id); }
        catch (RestClientException | IllegalStateException e) { throw new RuleViolation("PLATFORM_UNAVAILABLE"); }
        if (result == null || result.path("code").asInt(-1) != 0) return null;
        var data = result.path("data");
        return data.path("userId").asLong(0) == id && id > 0 ? identity(data, null) : null;
    }

    private static PlayerIdentity identity(JsonNode data, ChannelGames.Player player) {
        String account = data.path("accountNum").asText("");
        String thirdId = account.isBlank() ? null : data.path("platformId").asInt(0) + "_" + account;
        return new PlayerIdentity(data.path("userId").asText(), data.path("nickname").asText(""),
                data.path("avatarUrl").asText(""), data.path("openId").asText(null), thirdId, player, data);
    }
}
