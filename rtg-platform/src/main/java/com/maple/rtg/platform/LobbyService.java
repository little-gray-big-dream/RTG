package com.maple.rtg.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class LobbyService {
    private static final String SERVER = "ServerInfo:Version:";
    private static final String CLIENT = "ClientInfo:Version";
    private static final String CONFIG = "Lobby:Config:";
    private static final Logger log = LoggerFactory.getLogger(LobbyService.class);
    private final PlatformStore store;
    private final ObjectMapper json;
    private final Path directory;
    private final int number;
    private final Set<String> watched = new HashSet<>();

    public LobbyService(PlatformStore store, ObjectMapper json, Path directory, int number) {
        this.store = store;
        this.json = json;
        this.number = number;
        this.directory = (directory == null || number <= 0) ? directory :
                directory.resolveSibling(directory.getFileName() + Integer.toString(number));
    }

    public String serverVersion(String version) { return Objects.requireNonNullElse(store.get(SERVER + version), ""); }
    public void serverVersion(String version, String value) { store.put(SERVER + version, value); }
    public Map<String, String> serverVersions() { return store.withPrefix(SERVER); }
    public boolean checkVersion(String client) {
        String threshold = serverVersion(client);
        return client.length() > threshold.length() || client.compareTo(threshold) >= 0;
    }

    public String currentVersion() {
        String value = store.get(CLIENT);
        return value == null || value.isEmpty() ? "0" : value;
    }
    public void currentVersion(String value) { store.put(CLIENT, value); }

    private String configKey(String app) {
        if (app == null || !app.matches("[\\p{L}\\p{N}_-]+")) throw new IllegalArgumentException("Invalid app name");
        return CONFIG + number + ":" + app;
    }

    public synchronized JsonNode config(String app) throws IOException {
        String key = configKey(app);
        if (directory != null && !watched.contains(app) && loadFile(app)) {
            watched.add(app);
        }
        String value = store.get(key);
        return value == null ? null : json.readTree(value);
    }

    public void saveConfig(String app, JsonNode config) {
        if (config == null || !config.isObject()) throw new IllegalArgumentException("Config must be a JSON object");
        store.put(configKey(app), config.toString());
    }

    public synchronized void refreshConfigs() {
        for (String app : watched) {
            try {
                loadFile(app);
            } catch (IOException | RuntimeException error) {
                log.warn("Could not refresh configuration for {}", app, error);
            }
        }
    }

    private boolean loadFile(String app) throws IOException {
        Path path = directory.resolve(("fish".equals(app) ? "exported_data" : app) + ".json");
        if (!Files.isRegularFile(path)) return false;
        try (var file = Files.newInputStream(path)) {
            saveConfig(app, json.readTree(file));
        }
        return true;
    }
}
