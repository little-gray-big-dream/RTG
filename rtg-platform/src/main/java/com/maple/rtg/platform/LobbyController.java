package com.maple.rtg.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.Objects;

import static org.springframework.web.bind.annotation.RequestMethod.GET;
import static org.springframework.web.bind.annotation.RequestMethod.POST;

@RestController
public final class LobbyController {
    private final LobbyService lobby;
    private final String adminToken;

    LobbyController(LobbyService lobby, String adminToken) {
        this.lobby = lobby;
        this.adminToken = adminToken;
    }

    private static String input(Map<String,String> query, JsonNode body, String key) {
        return body != null && body.hasNonNull(key) ? body.get(key).asText() : query.get(key);
    }
    private static String required(Map<String,String> query, JsonNode body, String key) {
        String value = input(query, body, key);
        if (value == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing " + key);
        return value;
    }
    private void authorize(String auth, JsonNode body) {
        String token = auth != null && auth.startsWith("Bearer ") ? auth.substring(7) :
                body != null ? body.path("token").asText("") : "";
        if (adminToken.isBlank() || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
                adminToken.getBytes(StandardCharsets.UTF_8))) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }

    @RequestMapping(value = "/app/game_version", method = {GET,POST})
    Map<String,String> version(@RequestParam Map<String,String> query, @RequestBody(required=false) JsonNode body) {
        return Map.of("version", lobby.serverVersion(required(query, body, "version")));
    }

    @RequestMapping(value = "/admin/all_game_version", method = {GET,POST})
    Map<String,?> versions(@RequestHeader(value="Authorization", required=false) String auth,
                           @RequestBody(required=false) JsonNode body) {
        authorize(auth, body);
        return Map.of("versions", lobby.serverVersions());
    }

    @RequestMapping(value = "/admin/set_game_version", method = {GET,POST})
    Map<String,Integer> version(@RequestHeader(value="Authorization", required=false) String auth,
                                @RequestParam Map<String,String> query, @RequestBody(required=false) JsonNode body) {
        authorize(auth, body);
        lobby.serverVersion(required(query,body,"version"), required(query,body,"value"));
        return Map.of("result",0);
    }

    @RequestMapping(value = "/app/get_cur_version", method = {GET,POST})
    Map<String,String> current() { return Map.of("result", lobby.currentVersion()); }

    @RequestMapping(value = "/admin/set_cur_version", method = {GET,POST})
    Map<String,Integer> current(@RequestHeader(value="Authorization", required=false) String auth,
                                @RequestParam Map<String,String> query, @RequestBody(required=false) JsonNode body) {
        authorize(auth, body);
        lobby.currentVersion(required(query,body,"value"));
        return Map.of("result",0);
    }

    @RequestMapping(value = "/app/get_config", method = {GET,POST})
    Map<String,?> config(@RequestParam Map<String,String> query, @RequestBody(required=false) JsonNode body) throws IOException {
        String app = Objects.requireNonNullElse(input(query,body,"app"),"fish");
        try {
            return Map.of("result", Objects.requireNonNullElse(lobby.config(app), NullNode.getInstance()));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    @RequestMapping(value = "/app/get_timestamp", method = {GET,POST})
    Map<String,Long> timestamp() { return Map.of("result", System.currentTimeMillis()); }

    @RequestMapping(value = "/ping", method = {GET,POST})
    Map<String,Long> ping(@RequestParam Map<String,String> query, @RequestBody(required=false) JsonNode body) {
        try {
            return Map.of("pingTime", Long.parseLong(required(query,body,"pingTime")));
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid pingTime");
        }
    }
}
