package com.example.sdlc.model;

import com.example.sdlc.util.Hashing;
import com.example.sdlc.util.Json;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Versioned blackboard shared by all stages (cross-stage context). Thread-safe. */
public final class ArtifactStore {

    private final Map<String, List<Artifact>> versions = new LinkedHashMap<>();

    public synchronized Artifact put(String key, Object data, String producedBy, List<String> derivedFrom) {
        List<Artifact> list = versions.computeIfAbsent(key, k -> new ArrayList<>());
        String hash = Hashing.shortHash(Json.write(data));
        if (!list.isEmpty() && list.get(list.size() - 1).hash().equals(hash)) {
            return list.get(list.size() - 1); // identical content: no new version, no spurious re-plan
        }
        Artifact a = new Artifact(key, list.size() + 1, data, producedBy, Instant.now(), hash, List.copyOf(derivedFrom));
        list.add(a);
        return a;
    }

    public synchronized Optional<Artifact> latest(String key) {
        List<Artifact> list = versions.get(key);
        return list == null || list.isEmpty() ? Optional.empty() : Optional.of(list.get(list.size() - 1));
    }

    public Artifact require(String key) {
        return latest(key).orElseThrow(() -> new IllegalStateException("Missing artifact: " + key));
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> data(String key) {
        return (Map<String, Object>) require(key).data();
    }

    public synchronized boolean has(String key) {
        return versions.containsKey(key) && !versions.get(key).isEmpty();
    }

    public synchronized List<Artifact> allVersions() {
        List<Artifact> all = new ArrayList<>();
        versions.values().forEach(all::addAll);
        all.sort(Comparator.comparing(Artifact::createdAt));
        return all;
    }

    public synchronized List<Artifact> latestAll() {
        List<Artifact> out = new ArrayList<>();
        for (List<Artifact> l : versions.values()) out.add(l.get(l.size() - 1));
        return out;
    }

    /** Restores a checkpointed version (used on resume). */
    public synchronized void restore(Artifact a) {
        versions.computeIfAbsent(a.key(), k -> new ArrayList<>()).add(a);
    }
}
