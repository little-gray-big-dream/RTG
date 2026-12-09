package com.maple.rtg.platform;

/** Spring event delivered after a registered CSV table publishes a replacement. */
public record TableReloaded(CsvTable<?> table) {}
