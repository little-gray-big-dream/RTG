package com.maple.rtg.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import com.maple.rtg.game.RuleViolation;
import com.maple.rtg.platform.PlatformClient;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class PlatformAuthenticatorTest {
    final ObjectMapper json = new ObjectMapper();
    final RestClient.Builder http = RestClient.builder();
    final MockRestServiceServer upstream = MockRestServiceServer.bindTo(http).build();
    final PlatformAuthenticator auth = new PlatformAuthenticator(new PlatformClient(http.build(), () -> URI.create("http://fixture.test")), json);

    ObjectNode login() {
        return json.createObjectNode().put("op", "login").put("token", "outer").put("appKey", "game")
                .put("gameId", 7).put("country", "CA");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void acceptsEnvelopeAsObjectOrJsonStringAndRetainsFlowFields(boolean stringify) throws Exception {
        var cmd = login();
        var extra = json.createObjectNode().put("open_id", "z").put("service_node", "us")
                .put("refresh_token", "refresh").put("game_result", "win")
                .put("token", "inner").put("ip", "inner").put("appKey", "inner").put("gameId", 123)
                .put("is_init", false).put("unknown", "skip");
        if (stringify) extra.put("ext", "{\"track\":4}");
        else extra.putObject("ext").put("track", 4);
        if (stringify) cmd.put("ext", json.writeValueAsString(extra));
        else cmd.set("ext", extra);
        upstream.expect(requestTo("http://fixture.test/game/getUserInfo"))
                .andExpect(content().json("""
                        {"token":"outer","appKey":"game","gameId":7,"ip":"127.0.0.1","isInit":true,"country":"CA",
                         "openId":"z","serviceNode":"us","refreshToken":"refresh","ext":"{\\"track\\":4}"}
                        """, org.springframework.test.json.JsonCompareMode.STRICT))
                .andRespond(withSuccess("{\"code\":0,\"data\":{\"userId\":37,\"accountNum\":\"member\",\"coinRate\":4}}",
                        MediaType.APPLICATION_JSON));
        var identity = auth.authenticate(cmd, "127.0.0.1");
        assertEquals("win", identity.channelPlayer().extras().get("gameResult"));
        assertFalse(identity.channelPlayer().extras().containsKey("token"));
        assertEquals("member", identity.channelPlayer().accountNum());
        assertEquals(4, identity.platformData().path("coinRate").intValue());
        upstream.verify();
    }

    @Test
    void preservesBusinessCodeFromHttpFailureAndRejectsAnUnstructuredBody() {
        upstream.expect(requestTo("http://fixture.test/game/getUserInfo"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN).contentType(MediaType.APPLICATION_JSON).body("{\"code\":\"328\"}"));
        upstream.expect(requestTo("http://fixture.test/game/getUserInfo"))
                .andRespond(withStatus(HttpStatus.BAD_GATEWAY).body("unavailable"));
        assertEquals("PLATFORM_328", assertThrows(RuleViolation.class, () -> auth.authenticate(login(), "local")).getMessage());
        assertEquals("PLATFORM_UNAVAILABLE", assertThrows(RuleViolation.class, () -> auth.authenticate(login(), "local")).getMessage());
        upstream.verify();
    }
}
