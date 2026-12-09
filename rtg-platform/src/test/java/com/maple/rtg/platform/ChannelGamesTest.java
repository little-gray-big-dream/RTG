package com.maple.rtg.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.http.HttpTimeoutException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.client.ResourceAccessException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChannelGamesTest {
    final PlatformClient client = mock(PlatformClient.class);
    final ObjectMapper json = new ObjectMapper();
    final ChannelGames games = new ChannelGames(client, json);
    final ChannelGames.Player player = new ChannelGames.Player(72, "test-token", "arcade", 9,
            "127.0.0.1", "abc_123", Map.of("open_id", "channel-id", "ext", Map.of("lang", "zh"),
            "userId", 500, "num", 999, "token", "untrusted"));
    final ChannelGames.Change bet = new ChannelGames.Change(-18, 12345678900L, "r42", "spin");

    JsonNode reply(String payload) throws Exception { return json.readTree(payload); }

    @Test
    void refreshesBalanceAndTrialWithServerCredentialsAndChannelFields() throws Exception {
        when(client.getUserInfo(anyMap())).thenReturn(reply("{\"code\":0,\"data\":{\"balance\":\"9000000000\",\"trialCoin\":4}}"),
                reply("{\"code\":103}"), null);
        assertEquals(new ChannelGames.Balances(9000000000L, 4), games.balances(player));
        verify(client).getUserInfo(Map.of("token","test-token","appKey","arcade","gameId",9,"ip","127.0.0.1",
                "isInit",false,"ext","{\"lang\":\"zh\"}","openId","channel-id"));
        assertEquals(-103, games.balance(player));
        assertEquals(new ChannelGames.Balances(-1, -1), games.balances(player));
        assertFalse(player.toString().contains("test-token"));
        assertFalse(json.writeValueAsString(player).contains("test-token"));
    }

    @Test
    void queryWithOverriddenChannelFieldsReturnsNullForRejectedTrialCoinPair() throws Exception {
        when(client.getUserInfo(anyMap())).thenReturn(reply("{\"code\":0,\"data\":{\"trialCoin\":5}}"), reply("{\"code\":114}"));
        assertEquals(List.of(0L, 5L), games.trialCoinAmounts(player, Map.of("partner_id", "override")));
        verify(client).getUserInfo(argThat(body -> "override".equals(body.get("partnerId")) && !body.containsKey("openId")));
        assertNull(games.trialCoinAmounts(player, null));
    }

    @Test
    void settlementPreservesBetPayAmountsCoinTypesAndHostedRoute() throws Exception {
        when(client.submitFlow(anyMap())).thenReturn(reply("{\"code\":0,\"data\":{\"longBalance\":150,\"trialCoin\":12}}"));
        assertEquals(12L, games.change(player, bet, ChannelGames.Coin.TRIAL));
        verify(client).submitFlow(argThat(body -> body.get("num").equals(18L) && body.get("type").equals(1)
                && body.get("coinType").equals(3) && body.get("modelId").equals(12345678900L)
                && body.get("userId").equals(72L) && body.get("roundId").equals("r42")));
        when(client.submitFlowByHosting(anyMap())).thenReturn(reply("{\"code\":0,\"data\":{\"longBalance\":\"444\"}}"));
        assertEquals(444L, games.changeByHosting(player, new ChannelGames.Change(18, 1, "r43", ""), ChannelGames.Coin.REGULAR));
        verify(client).submitFlowByHosting(argThat(body -> body.get("type").equals(2) && body.get("coinType").equals(1)));
        assertEquals(new ChannelGames.Balances(150, 12), games.changeBalances(player, bet));
        verify(client).submitFlow(argThat(body -> !body.containsKey("coinType")));
    }

    @Test
    void distinguishesAbsentBalancePlatformRejectionTimeoutAndOtherFailure() throws Exception {
        when(client.submitFlow(anyMap())).thenReturn(reply("{\"code\":0,\"data\":{}}"), reply("{\"code\":-105}"), null)
                .thenThrow(new ResourceAccessException("test", new HttpTimeoutException("read deadline")))
                .thenThrow(new ResourceAccessException("test connection refused"));
        assertNull(games.change(player, bet, ChannelGames.Coin.REGULAR));
        assertEquals(-105L, games.change(player, bet, ChannelGames.Coin.REGULAR));
        assertNull(games.changeBalances(player, bet));
        assertEquals(-9999L, games.change(player, bet, ChannelGames.Coin.REGULAR));
        assertEquals(new ChannelGames.Balances(-9998, -9998), games.changeBalances(player, bet));
        verify(client, times(5)).submitFlow(anyMap());
    }

    @Test
    void configuredHttpClientMapsRealReadTimeoutForAnAlreadyReceivedFlow() throws Exception {
        var received = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/game/submitFlow", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                received.countDown();
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        upstream.start();
        try {
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                    PlatformAutoConfiguration.class, ChannelGamesAutoConfiguration.class)).withBean(ObjectMapper.class)
                    .withPropertyValues("rtg.platform.base-url=http://127.0.0.1:" + upstream.getAddress().getPort(),
                            "rtg.platform.read-timeout-ms=500")
                    .run(context -> {
                        assertEquals(-9999L, context.getBean(ChannelGames.class).change(player, bet, ChannelGames.Coin.REGULAR));
                        assertEquals(0, received.getCount());
                    });
        } finally {
            release.countDown();
            upstream.stop(0);
        }
    }

    @Test
    void forwardsFreezeAndUnfreezeEnvelopesForAccountWithUnderscore() throws Exception {
        JsonNode accepted = reply("{\"code\":0,\"data\":\"reserved\"}");
        when(client.freeze(anyMap())).thenReturn(accepted);
        assertEquals(accepted, games.freeze(player));
        verify(client).freeze(Map.of("token","test-token","appKey","arcade","accountNum","abc_123","ext","{\"lang\":\"zh\"}"));
        JsonNode denied = reply("{\"code\":708,\"data\":null}");
        when(client.unfreeze(anyMap())).thenReturn(denied);
        assertEquals(denied, games.unfreeze(player, 155L));
        verify(client).unfreeze(Map.of("token","test-token","appKey","arcade","accountNum","abc_123","ext","{\"lang\":\"zh\"}","balance",155L));
    }

    @Test
    void normalizesLiveMessagesAndSendsDetailsRankAndStage() throws Exception {
        when(client.submitMessageLiveMe(anyMap())).thenReturn(reply("{\"code\":708}"), reply("{\"code\":0,\"data\":{\"msg\":\"ok\"}}"),
                reply("{\"code\":1}"));
        assertEquals("708", games.liveHeartbeat(player, "finish", 10, false).status());
        assertEquals(new ChannelGames.LiveMessage("10", "0", "ok"), games.liveHeartbeat(player, "finish", 10, false));
        assertNull(games.liveHeartbeat(player, "finish", 10, false));
        verify(client, times(3)).submitMessageLiveMe(argThat(body -> body.get("gold").equals(10) && body.get("endMode").equals("2")));
        when(client.submitDetail(anyMap())).thenReturn(reply("{\"code\":0}"), reply("{\"code\":1}"));
        assertTrue(games.liveDetail(player, 2, 5, 10, 15));
        assertFalse(games.liveDetail(player, 2, 5, 10, 15));
        verify(client, times(2)).submitDetail(argThat(body -> body.get("betTime").equals(body.get("winTime"))
                && body.get("betTimes").equals(1) && body.get("winRemainGold").equals(15)));
        when(client.getLiveMeCode("u","a")).thenReturn(reply("{\"code\":0,\"data\":\"code\"}"), null);
        assertEquals("code", games.liveCode("u", "a"));
        assertEquals("", games.liveCode("u", "a"));
        var rank = List.of(Map.of("userId",72, "coins", 20));
        games.rank(1, 2, 3, rank, List.of(2), 1);
        verify(client).sendRank(Map.of("platformId",1,"gameId",2,"roundId",3,"rank",rank,"result",List.of(2),"count",1));
        games.stage(1, 2, 3, 4, 5, 100L);
        verify(client).sendStageChange(Map.of("platformId",1,"gameId",2,"roundId",3,"stage",4,"seconds",5,"timestamp",100L));
    }

    @Test
    void onlyRegistersWhenAnUpstreamClientIsConfigured() {
        var runner = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                PlatformAutoConfiguration.class, ChannelGamesAutoConfiguration.class)).withBean(ObjectMapper.class);
        runner.run(context -> assertTrue(context.getBeansOfType(ChannelGames.class).isEmpty()));
        runner.withPropertyValues("rtg.platform.base-url=http://127.0.0.1:1").run(context ->
                assertNotNull(context.getBean(ChannelGames.class)));
    }
}
