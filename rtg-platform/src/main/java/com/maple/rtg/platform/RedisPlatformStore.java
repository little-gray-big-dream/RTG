package com.maple.rtg.platform;

import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.params.ScanParams;

import java.util.LinkedHashMap;
import java.util.Map;

final class RedisPlatformStore implements PlatformStore {
    private final JedisPooled redis;

    RedisPlatformStore(JedisPooled redis) { this.redis = redis; }
    public String get(String key) { return redis.get(key); }
    public void put(String key, String value) { redis.set(key, value); }

    public Map<String, String> withPrefix(String prefix) {
        String literal = prefix.replace("\\", "\\\\").replace("*", "\\*").replace("?", "\\?").replace("[", "\\[");
        var params = new ScanParams().match(literal + "*").count(200);
        Map<String, String> values = new LinkedHashMap<>();
        String cursor = "0";
        do {
            var page = redis.scan(cursor, params);
            var keys = page.getResult();
            if (!keys.isEmpty()) {
                var batch = redis.mget(keys.toArray(String[]::new));
                for (int i = 0; i < keys.size(); i++) {
                    if (batch.get(i) != null) values.put(keys.get(i), batch.get(i));
                }
            }
            cursor = page.getCursor();
        } while (!"0".equals(cursor));
        return values;
    }
}
