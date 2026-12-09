package com.maple.rtg.platform;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Shared string keys used by the lobby and available to game modules. */
public interface PlatformStore {
    String get(String key);
    void put(String key, String value);
    Map<String, String> withPrefix(String prefix);
}

final class MemoryPlatformStore implements PlatformStore {
    private final Map<String, String> entries = new ConcurrentHashMap<>();

    public String get(String key) { return entries.get(key); }
    public void put(String key, String value) { entries.put(key, value); }

    public Map<String, String> withPrefix(String prefix) {
        Map<String, String> result = new LinkedHashMap<>();
        entries.forEach((key, value) -> {
            if (key.startsWith(prefix)) result.put(key, value);
        });
        return result;
    }
}
