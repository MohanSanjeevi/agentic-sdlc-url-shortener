package com.example.sdlc.observability;

import com.example.sdlc.util.Hashing;
import com.example.sdlc.util.Json;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Append-only, hash-chained audit trail (JSON Lines). Every event embeds the hash of the previous
 * event, so any edit, deletion or reordering of the file is detectable with {@link #verify(Path)}.
 */
public final class AuditLog {

    public static final String GENESIS = "0".repeat(64);

    private final Path file;
    private final String runId;
    private final List<Map<String, Object>> events = new ArrayList<>();
    private final List<Consumer<Map<String, Object>>> listeners = new CopyOnWriteArrayList<>();
    private final boolean echo;
    private String lastHash = GENESIS;
    private long seq = 0;

    public AuditLog(Path file, String runId, boolean echo) {
        this.file = file;
        this.runId = runId;
        this.echo = echo;
        try {
            Files.createDirectories(file.getParent());
            if (Files.exists(file)) { // resume: continue the existing chain
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    if (line.isBlank()) continue;
                    Map<String, Object> e = Json.parseObject(line);
                    events.add(e);
                    lastHash = (String) e.get("hash");
                    seq = ((Number) e.get("seq")).longValue();
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void onEvent(Consumer<Map<String, Object>> listener) {
        listeners.add(listener);
    }

    public Map<String, Object> record(String type, String stage, String actor, String message) {
        return record(type, stage, actor, message, Map.of());
    }

    public synchronized Map<String, Object> record(String type, String stage, String actor, String message,
                                                   Map<String, Object> data) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("seq", ++seq);
        e.put("ts", Instant.now().toString());
        e.put("runId", runId);
        e.put("type", type);
        e.put("stage", stage);
        e.put("actor", actor);
        e.put("message", message);
        e.put("data", data == null ? Map.of() : data);
        e.put("prevHash", lastHash);
        String hash = Hashing.sha256(lastHash + Json.write(e));
        e.put("hash", hash);
        lastHash = hash;
        events.add(e);
        try {
            Files.writeString(file, Json.write(e) + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        if (echo) {
            System.out.printf("  [%03d] %-22s %-22s %s%n", seq, type, stage == null ? "-" : stage, message);
        }
        for (Consumer<Map<String, Object>> l : listeners) {
            try {
                l.accept(e);
            } catch (RuntimeException ignored) {
                // listeners must never break the audit trail
            }
        }
        return e;
    }

    public synchronized List<Map<String, Object>> events() {
        return List.copyOf(events);
    }

    public Path file() {
        return file;
    }

    /** Recomputes the chain. Returns null when intact, otherwise a description of the first broken link. */
    public static String verify(Path file) throws IOException {
        String prev = GENESIS;
        long expectedSeq = 1;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (line.isBlank()) continue;
            Map<String, Object> e = Json.parseObject(line);
            long s = ((Number) e.get("seq")).longValue();
            if (s != expectedSeq) return "Sequence gap at seq " + s + " (expected " + expectedSeq + ")";
            if (!prev.equals(e.get("prevHash"))) return "prevHash mismatch at seq " + s;
            String stored = (String) e.remove("hash");
            String recomputed = Hashing.sha256(prev + Json.write(e));
            if (!recomputed.equals(stored)) return "Content hash mismatch at seq " + s + " (event was modified)";
            prev = stored;
            expectedSeq++;
        }
        return null;
    }
}
