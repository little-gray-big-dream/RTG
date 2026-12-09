package com.maple.rtg.platform;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;

import java.io.IOException;
import java.util.List;

final class PlatformRefresh {
    private static final Logger log = LoggerFactory.getLogger(PlatformRefresh.class);
    private final List<CsvTable<?>> tables;
    private final LobbyService lobby;
    private final ApplicationEventPublisher events;

    PlatformRefresh(List<CsvTable<?>> tables, LobbyService lobby, ApplicationEventPublisher events) {
        this.tables = tables;
        this.lobby = lobby;
        this.events = events;
    }

    @Scheduled(fixedDelayString = "${rtg.platform.refresh-ms:30000}")
    void refresh() {
        lobby.refreshConfigs();
        for (var table : tables) {
            try {
                if (table.reloadIfChanged()) events.publishEvent(new TableReloaded(table));
            } catch (IOException | RuntimeException ex) {
                log.warn("Could not reload CSV table", ex);
            }
        }
    }
}
