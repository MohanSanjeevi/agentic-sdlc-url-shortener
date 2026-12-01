package com.example.sdlc.workspace;

import com.example.sdlc.util.Json;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One atomic, reviewable edit. Modifications are anchored (exact text that must occur exactly once),
 * which makes edits safe against drift: if the code changed since analysis, the edit fails loudly
 * instead of corrupting the file.
 */
public record FileChange(Op op, String path, String anchor, String text) {

    public enum Op { CREATE, APPEND, REPLACE, INSERT_AFTER, INSERT_BEFORE, DELETE }

    public static FileChange create(String path, String content) {
        return new FileChange(Op.CREATE, path, null, content);
    }

    public static FileChange append(String path, String text) {
        return new FileChange(Op.APPEND, path, null, text);
    }

    public static FileChange replace(String path, String anchor, String replacement) {
        return new FileChange(Op.REPLACE, path, anchor, replacement);
    }

    public static FileChange insertAfter(String path, String anchor, String text) {
        return new FileChange(Op.INSERT_AFTER, path, anchor, text);
    }

    public static FileChange insertBefore(String path, String anchor, String text) {
        return new FileChange(Op.INSERT_BEFORE, path, anchor, text);
    }

    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("op", op.name());
        m.put("path", path);
        if (anchor != null) m.put("anchor", anchor);
        if (text != null) m.put("text", text);
        return m;
    }

    public static FileChange fromJson(Map<String, Object> m) {
        return new FileChange(Op.valueOf(Json.str(m.get("op"))), Json.str(m.get("path")),
                Json.str(m.get("anchor")), Json.str(m.get("text")));
    }
}
