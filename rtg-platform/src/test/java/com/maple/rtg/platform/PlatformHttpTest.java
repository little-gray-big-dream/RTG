package com.maple.rtg.platform;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PlatformHttpTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void legacyLobbyRoutesAcceptQueryOrJsonAndProtectAdminUpdates() throws Exception {
        var lobby = new LobbyService(new MemoryPlatformStore(), json, null, 0);
        var mvc = MockMvcBuilders.standaloneSetup(new LobbyController(lobby, "fixture")).build();
        mvc.perform(post("/admin/set_game_version").contentType("application/json")
                .content("{\"version\":\"windows\",\"value\":\"4\"}")).andExpect(status().isForbidden());
        mvc.perform(post("/admin/set_game_version").header("Authorization","Bearer fixture")
                        .contentType("application/json").content("{\"version\":\"windows\",\"value\":\"4\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.result").value(0));
        mvc.perform(get("/app/game_version").param("version","windows")).andExpect(jsonPath("$.version").value("4"));
        mvc.perform(get("/admin/all_game_version").header("Authorization","Bearer fixture"))
                .andExpect(jsonPath("$.versions['ServerInfo:Version:windows']").value("4"));
        mvc.perform(post("/admin/set_cur_version").contentType("application/json")
                .content("{\"token\":\"fixture\",\"value\":\"9\"}")).andExpect(jsonPath("$.result").value(0));
        mvc.perform(get("/app/get_cur_version")).andExpect(jsonPath("$.result").value("9"));
        mvc.perform(get("/ping").param("pingTime","123456")).andExpect(jsonPath("$.pingTime").value(123456));
        mvc.perform(get("/app/get_timestamp")).andExpect(jsonPath("$.result").isNumber());
        mvc.perform(get("/app/get_config").param("app","../outside")).andExpect(status().isBadRequest());
    }

    @Test
    void platformClientSendsAllReferenceOperationsAndPreservesResponseEnvelope() throws Exception {
        var requests = Collections.synchronizedList(new ArrayList<String>());
        var bodies = Collections.synchronizedList(new ArrayList<String>());
        var http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/game/", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI());
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] reply = "{\"code\":0,\"status\":200,\"msg\":\"ok\",\"data\":{\"userId\":\"741\",\"nickname\":\"user\"}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type","application/json");
            exchange.sendResponseHeaders(200, reply.length);
            try (var body = exchange.getResponseBody()) { body.write(reply); }
        });
        http.start();
        try {
            var runner = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(PlatformAutoConfiguration.class))
                    .withBean(ObjectMapper.class);
            runner.withPropertyValues("rtg.platform.base-url=http://127.0.0.1:" + http.getAddress().getPort()).run(context -> {
                var client = context.getBean(PlatformClient.class);
                var login = Map.of("token","fixture","appKey","arcade","gameId",3,"ip","127.0.0.1","isInit",true);
                assertThat(client.getUserInfo(login).at("/data/userId").asText()).isEqualTo("741");
                assertThat(json.readTree(bodies.getFirst())).isEqualTo(json.valueToTree(login));
                client.getUserInfoById(741);
                client.submitFlow(Map.of("num", 3));
                client.submitFlowByHosting(Map.of("num", 5));
                client.submitMessageLiveMe(Map.of("event", "heartbeat"));
                client.submitDetail(Map.of("betGold", 1));
                client.getLiveMeCode("a+b", "x&y");
                client.sendRank(Map.of("rank", List.of()));
                client.freeze(Map.of("accountNum", "9"));
                client.unfreeze(Map.of("balance", 2));
                client.sendStageChange(Map.of("stage", 4));
                assertThat(requests).containsExactly("POST /game/getUserInfo","GET /game/getUserInfoById?userId=741",
                        "POST /game/submitFlow","POST /game/submitFlowByHosting","POST /game/submitMessageLiveMe",
                        "POST /game/submitDetail","POST /game/getLiveMeCode?uid=a%2Bb&appKey=x%26y","POST /game/sendRank",
                        "POST /game/freeze","POST /game/unfreeze","POST /game/sendStageChange");
            });
            runner.withBean(DiscoveryClient.class, () -> new DiscoveryClient() {
                public String description() { return "local registry"; }
                public List<String> getServices() { return List.of("gamebase"); }
                public List<ServiceInstance> getInstances(String service) {
                    assertThat(service).isEqualTo("gamebase");
                    return List.of(new DefaultServiceInstance("local",service,"127.0.0.1", http.getAddress().getPort(), false));
                }
            }).withPropertyValues("rtg.platform.discovery-service=gamebase").run(context ->
                    assertThat(context.getBean(PlatformClient.class).getUserInfoById(741).path("code").asInt()).isZero());
        } finally {
            http.stop(0);
        }
    }
}
