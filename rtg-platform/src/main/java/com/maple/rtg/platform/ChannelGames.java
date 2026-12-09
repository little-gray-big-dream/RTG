package com.maple.rtg.platform;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

/** Channel operations for trusted game-server code. Each flow submits exactly one upstream request. */
public final class ChannelGames {
    public record Player(long userId, @JsonIgnore String token, @JsonIgnore String appKey, int gameId,
                         String ip, String accountNum, @JsonIgnore Map<String, ?> extras) {
        public Player {
            extras = extras == null ? Map.of() : Collections.unmodifiableMap(new HashMap<>(extras));
        }

        @Override public String toString() { return "Player[userId=" + userId + ", gameId=" + gameId + "]"; }
    }

    public enum Coin { REGULAR, TRIAL }
    public record Change(long amount, long modelId, String roundId, String remark) {}
    public record Balances(long balance, long trialCoin) {}
    public record LiveMessage(String status, String goldChange, String message) {}

    private static final Set<String> INFO_FIELDS = Set.of("platform", "ext", "openId", "partnerId", "serviceNode",
            "roomId", "antiToken", "expireAt", "refreshToken", "model", "country", "lang", "version");
    private static final Set<String> FLOW_FIELDS = Set.of("position", "gameResult", "antiToken", "roomId",
            "ext", "openId", "partnerId", "serviceNode", "expireAt", "refreshToken");
    private static final Pattern SNAKE_CASE = Pattern.compile("_([a-z])");
    private final PlatformClient client;
    private final ObjectMapper json;

    public ChannelGames(PlatformClient client, ObjectMapper json) {
        this.client = client;
        this.json = json;
    }

    private Map<String, Object> credentials(Player player) {
        var body = new HashMap<String, Object>();
        body.put("token", player.token());
        body.put("appKey", player.appKey());
        body.put("gameId", player.gameId());
        return body;
    }

    private static String channelValue(ObjectMapper json, Object value) {
        if (value instanceof String text) return text;
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Invalid channel extension", e);
        }
    }

    private static void extensions(ObjectMapper json, Map<String, Object> body, Map<String, ?> extras, Set<String> allowed) {
        extras.forEach((key, value) -> {
            String field = SNAKE_CASE.matcher(key).replaceAll(match -> match.group(1).toUpperCase(java.util.Locale.ROOT));
            if (allowed.contains(field) && value != null) {
                String text = channelValue(json, value);
                if (!text.isEmpty()) body.put(field, text);
            }
        });
    }

    public static Map<String, Object> userInfoExtensions(ObjectMapper json, Map<String, ?> extras) {
        var result = new HashMap<String, Object>();
        extensions(json, result, extras, INFO_FIELDS);
        return result;
    }

    /** Retain supported login and flow fields so subsequent calls can use their own subset. */
    public static Map<String, Object> playerExtensions(ObjectMapper json, Map<String, ?> extras) {
        var result = userInfoExtensions(json, extras);
        extensions(json, result, extras, FLOW_FIELDS);
        return result;
    }

    private JsonNode userInfo(Player player, Map<String, ?> extras) {
        var body = credentials(player);
        body.put("ip", player.ip());
        body.put("isInit", false);
        extensions(json, body, extras, INFO_FIELDS);
        return client.getUserInfo(body);
    }

    private static long error(JsonNode response) {
        return response == null ? -1L : -Math.abs((long) response.path("code").asInt(-1));
    }

    private static long amount(JsonNode data, String field) {
        JsonNode number = data.get(field);
        return number == null || number.isNull() ? 0L : Long.parseLong(number.asText());
    }

    public long balance(Player player) {
        JsonNode response = userInfo(player, player.extras());
        long code = error(response);
        return code == 0 ? amount(response.path("data"), "balance") : code;
    }

    public Balances balances(Player player) {
        JsonNode response = userInfo(player, player.extras());
        long code = error(response);
        return code == 0 ? balances(response, "balance") : new Balances(code, code);
    }

    public List<Long> trialCoinAmounts(Player player, Map<String, ?> extras) {
        JsonNode response = userInfo(player, extras == null ? player.extras() : extras);
        if (error(response) != 0) return null;
        var result = balances(response, "balance");
        return List.of(result.balance(), result.trialCoin());
    }

    private static Balances balances(JsonNode response, String regularField) {
        var data = response.path("data");
        return new Balances(amount(data, regularField), amount(data, "trialCoin"));
    }

    private Map<String, Object> flow(Player player, Change change) {
        var body = credentials(player);
        body.put("type", change.amount() > 0 ? 2 : 1);
        body.put("num", Math.absExact(change.amount()));
        body.put("modelId", change.modelId());
        body.put("roundId", change.roundId());
        body.put("remark", change.remark());
        body.put("userId", player.userId());
        extensions(json, body, player.extras(), FLOW_FIELDS);
        return body;
    }

    public Long change(Player player, Change change, Coin coin) {
        return change(player, change, coin, false);
    }

    public Long changeByHosting(Player player, Change change, Coin coin) {
        return change(player, change, coin, true);
    }

    private Long change(Player player, Change change, Coin coin, boolean hosted) {
        var body = flow(player, change);
        body.put("coinType", switch (coin) { case REGULAR -> 1; case TRIAL -> 3; });
        try {
            JsonNode response = hosted ? client.submitFlowByHosting(body) : client.submitFlow(body);
            long code = error(response);
            if (code != 0) return code;
            JsonNode value = response.path("data").get(coin == Coin.TRIAL ? "trialCoin" : "longBalance");
            return value == null || value.isNull() ? null : Long.valueOf(value.asText());
        } catch (RuntimeException e) {
            return transportError(e);
        }
    }

    public Balances changeBalances(Player player, Change change) {
        var body = flow(player, change);
        try {
            JsonNode response = client.submitFlow(body);
            return error(response) == 0 ? balances(response, "longBalance") : null;
        } catch (RuntimeException e) {
            long code = transportError(e);
            return new Balances(code, code);
        }
    }

    private static long transportError(RuntimeException failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof SocketTimeoutException || t instanceof HttpTimeoutException || t instanceof TimeoutException) {
                return -9999;
            }
        }
        return -9998;
    }

    private Map<String, Object> freezeRequest(Player player) {
        if (player.accountNum() == null || player.accountNum().isBlank() || player.extras().get("ext") == null) {
            throw new IllegalArgumentException("Channel freeze requires accountNum and ext");
        }
        var body = credentials(player);
        body.remove("gameId");
        body.put("accountNum", player.accountNum());
        body.put("ext", channelValue(json, player.extras().get("ext")));
        return body;
    }

    public JsonNode freeze(Player player) { return client.freeze(freezeRequest(player)); }

    public JsonNode unfreeze(Player player, long balance) {
        var body = freezeRequest(player);
        body.put("balance", balance);
        return client.unfreeze(body);
    }

    public LiveMessage liveHeartbeat(Player player, String event, int gold, boolean normal) {
        var body = credentials(player);
        body.put("event", event);
        body.put("ip", player.ip());
        body.put("gold", gold);
        body.put("endMode", normal ? "1" : "2");
        body.put("endDescribe", "");
        JsonNode response = client.submitMessageLiveMe(body);
        if (response != null && response.path("code").asInt() == 708) return new LiveMessage("708", null, null);
        if (error(response) != 0) return null;
        var data = response.path("data");
        if (data.isEmpty()) return new LiveMessage(null, null, null);
        return new LiveMessage(data.path("status").asText("10"), data.path("gold_change").asText("0"),
                data.path("msg").asText(""));
    }

    public boolean liveDetail(Player player, int bet, int pay, int betRemain, int winRemain) {
        var body = credentials(player);
        String time = Long.toString(Instant.now().getEpochSecond());
        body.put("betGold", bet);
        body.put("betRemainGold", betRemain);
        body.put("betTime", time);
        body.put("betTimes", 1);
        body.put("winGold", pay);
        body.put("winRemainGold", winRemain);
        body.put("winTime", time);
        return error(client.submitDetail(body)) == 0;
    }

    public String liveCode(String uid, String appKey) {
        JsonNode response = client.getLiveMeCode(uid, appKey);
        return error(response) == 0 ? response.path("data").asText(null) : "";
    }

    public void rank(int platformId, int gameId, int roundId, List<?> rank, List<Integer> result, int count) {
        client.sendRank(Map.of("platformId", platformId, "gameId", gameId, "roundId", roundId,
                "rank", rank, "result", result, "count", count));
    }

    public void stage(int platformId, int gameId, int roundId, int stage, int seconds, long timestamp) {
        client.sendStageChange(Map.of("platformId", platformId, "gameId", gameId, "roundId", roundId,
                "stage", stage, "seconds", seconds, "timestamp", timestamp));
    }
}
