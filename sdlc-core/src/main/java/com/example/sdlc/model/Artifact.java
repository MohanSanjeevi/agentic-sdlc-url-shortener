package com.example.sdlc.model;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * An immutable, versioned output of a stage. {@code derivedFrom} holds the exact artifact versions
 * (key@vN) the producing stage consumed: this is the lineage used for re-planning and audit.
 */
public record Artifact(String key, int version, Object data, String producedBy, Instant createdAt,
                       String hash, List<String> derivedFrom) {

    public String ref() {
        return key + "@v" + version;
    }

    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("version", version);
        m.put("producedBy", producedBy);
        m.put("createdAt", createdAt.toString());
        m.put("hash", hash);
        m.put("derivedFrom", derivedFrom);
        m.put("data", data);
        return m;
    }
}
