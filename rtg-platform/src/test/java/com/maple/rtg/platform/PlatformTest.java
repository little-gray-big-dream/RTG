package com.maple.rtg.platform;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlatformTest {
    @TempDir Path dir;
    final ObjectMapper json = new ObjectMapper();
    record Prize(long id, int points, String name) {}
    record Price(long id, Integer cost, Long gold, String caption) {}

    @Test
    void emptyAndLiteralNullIntegerColumnsDefaultToZeroButTextStaysLiteral() throws Exception {
        Path file = dir.resolve("prices.csv");
        Files.writeString(file, "id,cost,gold,caption\n12,,null,null\n");
        var table = new CsvTable<>(file, StandardCharsets.UTF_8, Price.class, Price::id, json);
        assertThat(table.get(12)).isEqualTo(new Price(12,0,0L,"null"));
    }

    @Test
    void lobbyUsesPerClientThresholdLegacyComparisonAndVersionKeys() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(PlatformAutoConfiguration.class))
                .withBean(ObjectMapper.class).run(context -> {
                    var lobby = context.getBean(LobbyService.class);
                    assertThat(lobby.currentVersion()).isEqualTo("0");
                    assertThat(lobby.checkVersion("unknown")).isTrue();
                    lobby.serverVersion("1.10", "9.0");
                    assertThat(lobby.checkVersion("1.10")).isTrue();
                    lobby.serverVersion("5", "70");
                    assertThat(lobby.checkVersion("5")).isFalse();
                    lobby.serverVersion("9", "70");
                    assertThat(lobby.checkVersion("9")).isTrue();
                    assertThat(lobby.serverVersions()).containsEntry("ServerInfo:Version:5", "70");
                    lobby.currentVersion("2.5");
                    assertThat(lobby.currentVersion()).isEqualTo("2.5");
                });
    }

    @Test
    void jsonConfigRefreshReadsFishAliasFromNumberedDirectoryAndKeepsLastGoodSnapshot() throws Exception {
        Path directory = Files.createDirectories(dir.resolve("config2"));
        Path file = directory.resolve("exported_data.json");
        Files.writeString(file, "{\"value\":1}");
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(PlatformAutoConfiguration.class))
                .withBean(ObjectMapper.class)
                .withPropertyValues("rtg.platform.config-dir=" + dir.resolve("config"), "rtg.platform.server-number=2")
                .run(context -> {
                    var lobby = context.getBean(LobbyService.class);
                    assertThat(lobby.config("rewards")).isNull();
                    Files.writeString(directory.resolve("rewards.json"), "{\"value\":9}");
                    assertThat(lobby.config("rewards").path("value").asInt()).isEqualTo(9);
                    assertThat(lobby.config("fish").path("value").asInt()).isEqualTo(1);
                    Files.writeString(file, "{\"value\":2}");
                    lobby.refreshConfigs();
                    assertThat(lobby.config("fish").path("value").asInt()).isEqualTo(2);
                    Files.writeString(file, "{");
                    lobby.refreshConfigs();
                    assertThat(lobby.config("fish").path("value").asInt()).isEqualTo(2);
                    assertThatThrownBy(() -> lobby.config("../fish")).isInstanceOf(IllegalArgumentException.class);
                });
    }

    @Test
    void jdbcRoundTripAcrossContextsAndSeparateLogDatabase() {
        var runner = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(PlatformAutoConfiguration.class))
                .withBean(ObjectMapper.class).withPropertyValues("rtg.platform.store=jdbc",
                        "rtg.platform.data.url=jdbc:h2:mem:data;MODE=MySQL;DB_CLOSE_DELAY=-1",
                        "rtg.platform.log.url=jdbc:h2:mem:logs;MODE=MySQL;DB_CLOSE_DELAY=-1");
        runner.run(context -> {
            var lobby = context.getBean(LobbyService.class);
            lobby.currentVersion("1");
            lobby.currentVersion("2");
            lobby.saveConfig("foo", json.readTree("{\"enabled\":true}"));
            context.getBean(GameLog.class).append("round", json.readTree("{\"room\":34}"));
        });
        runner.run(context -> {
            var lobby = context.getBean(LobbyService.class);
            assertThat(lobby.currentVersion()).isEqualTo("2");
            assertThat(lobby.config("foo").path("enabled").asBoolean()).isTrue();
            var logs = context.getBean(GameLog.class).recent("round", 10);
            assertThat(logs).hasSize(1);
            assertThat(logs.getFirst().payload().path("room").asInt()).isEqualTo(34);
        });
    }

    @Test
    void typedCsvIndexesLastDuplicateAndPublishesOnlyCompleteReplacements() throws Exception {
        Path csv = dir.resolve("prizes.csv");
        Files.writeString(csv, "id,points,name\n1,3,\"say, hi\"\n2,no,skip\n1,4,updated\n3,5,third\n");
        var table = new CsvTable<>(csv, StandardCharsets.UTF_8, Prize.class, Prize::id, json);
        assertThat(table.get(1)).isEqualTo(new Prize(1,4,"updated"));
        assertThat(table.range(2,4)).containsExactly(new Prize(3,5,"third"));
        assertThat(table.random(9, 1,3)).containsExactlyInAnyOrder(table.get(1), table.get(3));
        assertThat(table.reloadIfChanged()).isFalse();
        Files.writeString(csv, "id,points,name\n4,7,\"hello, again\"\n");
        Files.setLastModifiedTime(csv, FileTime.fromMillis(System.currentTimeMillis() + 2000));
        assertThat(table.reloadIfChanged()).isTrue();
        assertThat(table.all()).containsExactly(new Prize(4,7,"hello, again"));
        Files.delete(csv);
        assertThatThrownBy(table::reloadIfChanged).isInstanceOf(java.io.IOException.class);
        assertThat(table.get(4)).isNotNull();
    }

    @Test
    void scheduledReloadPublishesAnEventAfterSwappingTheRegisteredTable() throws Exception {
        Path csv = dir.resolve("periodic.csv");
        Files.writeString(csv, "id,points,name\n1,5,old\n");
        var table = new CsvTable<>(csv, StandardCharsets.UTF_8, Prize.class, Prize::id, json);
        var received = new CountDownLatch(1);
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(PlatformAutoConfiguration.class))
                .withPropertyValues("rtg.platform.refresh-ms=50").withBean(ObjectMapper.class)
                .withBean("prizeTable", CsvTable.class, () -> table)
                .withInitializer(context -> context.addApplicationListener(event -> {
                    if (event instanceof org.springframework.context.PayloadApplicationEvent<?> payload
                            && payload.getPayload() instanceof TableReloaded reload && reload.table() == table) {
                        received.countDown();
                    }
                })).run(context -> {
                    Files.writeString(csv, "id,points,name\n2,7,new\n");
                    Files.setLastModifiedTime(csv, FileTime.fromMillis(System.currentTimeMillis() + 2000));
                    assertThat(received.await(4, TimeUnit.SECONDS)).isTrue();
                    assertThat(table.all()).containsExactly(new Prize(2,7,"new"));
                });
    }
}
