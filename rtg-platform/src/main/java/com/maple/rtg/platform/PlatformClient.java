package com.maple.rtg.platform;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.util.Map;
import java.util.function.Supplier;

/** Server-to-server API. Methods preserve the platform's code, msg, status and data fields. */
public final class PlatformClient {
    private final RestClient http;
    private final Supplier<URI> endpoint;

    public PlatformClient(RestClient http, Supplier<URI> endpoint) {
        this.http = http;
        this.endpoint = endpoint;
    }

    private UriComponentsBuilder route(String name) {
        return UriComponentsBuilder.fromUri(endpoint.get()).pathSegment("game", name);
    }

    private RestClient.ResponseSpec post(String name, Map<String, ?> data) {
        return http.post().uri(route(name).build().toUri()).contentType(MediaType.APPLICATION_JSON)
                .body(data).retrieve();
    }

    public JsonNode getUserInfo(Map<String, ?> request) { return post("getUserInfo", request).body(JsonNode.class); }
    public JsonNode getUserInfoById(long id) {
        URI uri = route("getUserInfoById").queryParam("userId", id).build().toUri();
        return http.get().uri(uri).retrieve().body(JsonNode.class);
    }
    public JsonNode submitFlow(Map<String, ?> request) { return post("submitFlow", request).body(JsonNode.class); }
    public JsonNode submitFlowByHosting(Map<String, ?> request) { return post("submitFlowByHosting", request).body(JsonNode.class); }
    public JsonNode submitMessageLiveMe(Map<String, ?> request) { return post("submitMessageLiveMe", request).body(JsonNode.class); }
    public JsonNode submitDetail(Map<String, ?> request) { return post("submitDetail", request).body(JsonNode.class); }
    public JsonNode getLiveMeCode(String uid, String appKey) {
        URI uri = route("getLiveMeCode").queryParam("uid", "{uid}").queryParam("appKey", "{appKey}")
                .encode().buildAndExpand(uid, appKey).toUri();
        return http.post().uri(uri).retrieve().body(JsonNode.class);
    }
    public void sendRank(Map<String, ?> request) { post("sendRank", request).toBodilessEntity(); }
    public JsonNode freeze(Map<String, ?> request) { return post("freeze", request).body(JsonNode.class); }
    public JsonNode unfreeze(Map<String, ?> request) { return post("unfreeze", request).body(JsonNode.class); }
    public void sendStageChange(Map<String, ?> request) { post("sendStageChange", request).toBodilessEntity(); }
}
