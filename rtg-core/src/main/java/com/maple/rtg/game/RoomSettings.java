package com.maple.rtg.game;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Immutable settings keyed by game, platform and room type. The default key is -1. */
public final class RoomSettings<T> {
    public record Key(int game, int platform, int roomType) {}
    private final Map<Integer, Map<Integer, Map<Integer, T>>> games;
    private final Map<Integer, Map<Integer, T>> merged;

    public RoomSettings(Map<Key, T> values) {
        games = new LinkedHashMap<>();
        values.forEach((key, value) -> games.computeIfAbsent(key.game, ignored -> new HashMap<>())
                .computeIfAbsent(key.platform, ignored -> new HashMap<>()).put(key.roomType, value));
        merged = new HashMap<>();
        games.values().forEach(merged::putAll);
    }

    private RoomSettings(Map<Integer, Map<Integer, Map<Integer, T>>> games, Map<Integer, Map<Integer, T>> merged) {
        this.games = games;
        this.merged = merged;
    }

    public T get(int game, int platform, int roomType) {
        var platforms = games.getOrDefault(game, games.getOrDefault(-1, merged));
        for (int p : new int[]{platform, -1}) {
            var rooms = platforms.get(p);
            if (rooms == null) continue;
            if (rooms.containsKey(roomType)) return rooms.get(roomType);
            if (rooms.containsKey(-1)) return rooms.get(-1);
        }
        return null;
    }

    public static <T> RoomSettings<T> fromPlatforms(Map<String, Map<String, T>> source) {
        return fromGames(Map.of("dg", source));
    }

    public static <T> RoomSettings<T> fromGames(Map<String, Map<String, Map<String, T>>> source) {
        Map<Integer, Map<Integer, Map<Integer, T>>> games = new HashMap<>();
        Map<String, Map<String, T>> merged = new HashMap<>();
        source.forEach((gameKeys, rawPlatforms) -> {
            var platforms = parsePlatforms(rawPlatforms);
            for (int game : ids(gameKeys, 'g')) games.put(game, platforms);
            merged.putAll(rawPlatforms);
        });
        return new RoomSettings<>(games, parsePlatforms(merged));
    }

    private static <T> Map<Integer, Map<Integer, T>> parsePlatforms(Map<String, Map<String, T>> raw) {
        Map<Integer, Map<Integer, T>> platforms = new HashMap<>();
        raw.forEach((platformKeys, rawRooms) -> {
            Map<Integer, T> rooms = new HashMap<>();
            rawRooms.forEach((roomKeys, value) -> {
                for (int type : ids(roomKeys, 'r')) rooms.put(type, value);
            });
            for (int platform : ids(platformKeys, 'f')) {
                platforms.computeIfAbsent(platform, ignored -> new HashMap<>()).putAll(rooms);
            }
        });
        return platforms;
    }

    private static int[] ids(String keys, char suffix) {
        return Arrays.stream(keys.toLowerCase(java.util.Locale.ROOT).split("[" + suffix + ",\\s]+"))
                .filter(s -> !s.isEmpty()).mapToInt(s -> s.equals("d") ? -1 : Integer.parseInt(s)).toArray();
    }

    public static int ticketPrice(BigDecimal dollars, int coinsPerDollar) {
        return dollars.multiply(rate(coinsPerDollar)).setScale(0, RoundingMode.DOWN).intValueExact();
    }

    public static BigDecimal dollars(int ticketPrice, int coinsPerDollar) {
        return BigDecimal.valueOf(ticketPrice).divide(rate(coinsPerDollar), 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal rate(int coinsPerDollar) {
        if (coinsPerDollar <= 0) throw new IllegalArgumentException("Expected a positive exchange rate");
        return BigDecimal.valueOf(coinsPerDollar);
    }
}
