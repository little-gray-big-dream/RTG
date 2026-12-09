package com.maple.rtg.platform;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.csv.CSVFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;

/** A CSV header maps to record components or bean properties. Readers always see a complete table. */
public final class CsvTable<T> {
    private static final Logger log = LoggerFactory.getLogger(CsvTable.class);
    private static final CSVFormat FORMAT = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get();
    private final Path file;
    private final Charset charset;
    private final Class<T> type;
    private final ToLongFunction<T> id;
    private final ObjectMapper mapper;
    private final Set<String> integerColumns;
    private volatile Map<Long, T> rows = Map.of();
    private FileTime modified;

    public CsvTable(Path file, Charset charset, Class<T> type, ToLongFunction<T> id, ObjectMapper mapper) throws IOException {
        this.file = file;
        this.charset = charset;
        this.type = type;
        this.id = id;
        this.mapper = mapper.copy().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        var numeric = Set.of(int.class, Integer.class, long.class, Long.class);
        integerColumns = this.mapper.getDeserializationConfig().introspect(this.mapper.constructType(type))
                .findProperties().stream().filter(property -> numeric.contains(property.getRawPrimaryType()))
                .map(property -> property.getName()).collect(Collectors.toUnmodifiableSet());
        reloadIfChanged();
    }

    public synchronized boolean reloadIfChanged() throws IOException {
        FileTime stamp = Files.getLastModifiedTime(file);
        if (stamp.equals(modified)) return false;
        var next = new LinkedHashMap<Long, T>();
        try (var reader = Files.newBufferedReader(file, charset); var parser = FORMAT.parse(reader)) {
            for (var row : parser) {
                try {
                    var fields = row.toMap();
                    for (String column : integerColumns) {
                        fields.computeIfPresent(column, (key, value) -> value.isEmpty() || "null".equals(value) ? "0" : value);
                    }
                    T item = mapper.convertValue(fields, type);
                    next.put(id.applyAsLong(item), item);
                } catch (IllegalArgumentException e) {
                    log.warn("Skipping row {} in {}", row.getRecordNumber(), file);
                }
            }
        }
        rows = Collections.unmodifiableMap(next);
        modified = stamp;
        return true;
    }

    public int size() { return rows.size(); }
    public T get(long id) { return rows.get(id); }
    public List<T> all() { return List.copyOf(rows.values()); }
    public List<T> range(long first, long last) {
        return rows.entrySet().stream().filter(entry -> entry.getKey() >= first && entry.getKey() <= last)
                .map(Map.Entry::getValue).toList();
    }
    public T random() { return random(Long.MIN_VALUE, Long.MAX_VALUE); }
    public T random(long first, long last) {
        var choices = range(first, last);
        return choices.isEmpty() ? null : choices.get(ThreadLocalRandom.current().nextInt(choices.size()));
    }
    public List<T> random(int count, long first, long last) {
        if (count < 0) throw new IllegalArgumentException("Negative sample size");
        var choices = new ArrayList<>(range(first, last));
        Collections.shuffle(choices, ThreadLocalRandom.current());
        return List.copyOf(choices.subList(0, Math.min(count, choices.size())));
    }
}
