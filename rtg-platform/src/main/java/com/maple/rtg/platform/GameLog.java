package com.maple.rtg.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.io.IOException;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Game-specific, append-only JSON records on the configured log database. */
public final class GameLog {
    public record Entry(long id, Instant created, JsonNode payload) {}

    private final DataSource data;
    private final ObjectMapper json;

    GameLog(DataSource data, ObjectMapper json) throws SQLException {
        this.data = data;
        this.json = json;
        try (var connection = data.getConnection(); var sql = connection.createStatement()) {
            sql.execute("""
                    CREATE TABLE IF NOT EXISTS rtg_game_log (
                        id BIGINT AUTO_INCREMENT PRIMARY KEY, event_type VARCHAR(128) NOT NULL,
                        created_ms BIGINT NOT NULL, payload LONGTEXT NOT NULL, INDEX rtg_game_log_type (event_type,id))
                    """);
        }
    }

    public void append(String eventType, JsonNode payload) throws SQLException {
        try (var connection = data.getConnection(); var sql = connection.prepareStatement(
                "INSERT INTO rtg_game_log (event_type,created_ms,payload) VALUES (?,?,?)")) {
            sql.setString(1, eventType);
            sql.setLong(2, System.currentTimeMillis());
            sql.setString(3, payload.toString());
            sql.executeUpdate();
        }
    }

    public List<Entry> recent(String eventType, int limit) throws SQLException, IOException {
        if (limit < 0) throw new IllegalArgumentException("Negative log limit");
        try (var connection = data.getConnection(); var sql = connection.prepareStatement(
                "SELECT id,created_ms,payload FROM rtg_game_log WHERE event_type=? ORDER BY id DESC LIMIT ?")) {
            sql.setString(1, eventType);
            sql.setInt(2, limit);
            var result = new ArrayList<Entry>();
            try (var rows = sql.executeQuery()) {
                while (rows.next()) result.add(new Entry(rows.getLong(1), Instant.ofEpochMilli(rows.getLong(2)),
                        json.readTree(rows.getString(3))));
            }
            return List.copyOf(result);
        }
    }
}
