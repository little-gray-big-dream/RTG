package com.maple.rtg.platform;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;

final class JdbcPlatformStore implements PlatformStore {
    private final DataSource data;

    JdbcPlatformStore(DataSource data) throws SQLException {
        this.data = data;
        try (var connection = data.getConnection(); var sql = connection.createStatement()) {
            sql.execute("CREATE TABLE IF NOT EXISTS rtg_platform_data (entry_key VARBINARY(512) PRIMARY KEY, entry_value LONGTEXT NOT NULL)");
        }
    }

    public String get(String key) {
        try (var connection = data.getConnection(); var sql = connection.prepareStatement(
                "SELECT entry_value FROM rtg_platform_data WHERE entry_key = ?")) {
            sql.setString(1, key);
            try (var rows = sql.executeQuery()) {
                return rows.next() ? rows.getString(1) : null;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot read platform data", e);
        }
    }

    public void put(String key, String value) {
        try (var connection = data.getConnection(); var sql = connection.prepareStatement("""
                INSERT INTO rtg_platform_data (entry_key,entry_value) VALUES (?,?)
                ON DUPLICATE KEY UPDATE entry_value = ?
                """)) {
            sql.setString(1, key);
            sql.setString(2, value);
            sql.setString(3, value);
            sql.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot write platform data", e);
        }
    }

    public Map<String, String> withPrefix(String prefix) {
        var result = new LinkedHashMap<String, String>();
        try (var connection = data.getConnection(); var sql = connection.prepareStatement(
                "SELECT entry_key,entry_value FROM rtg_platform_data WHERE entry_key LIKE ? ESCAPE '!'")) {
            sql.setString(1, prefix.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%");
            try (var rows = sql.executeQuery()) {
                while (rows.next()) result.put(rows.getString(1), rows.getString(2));
            }
            return result;
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot list platform data", e);
        }
    }
}
