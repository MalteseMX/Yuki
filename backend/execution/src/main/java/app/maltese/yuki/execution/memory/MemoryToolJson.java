package app.maltese.yuki.execution.memory;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Shared JSON parsing helpers for memory and context recall tools.
 */
final class MemoryToolJson {

    private MemoryToolJson() {
    }

    static JsonNode readJsonQuietly(ObjectMapper mapper, String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return mapper.readTree(raw);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    static String text(JsonNode node, String field) {
        JsonNode c = node == null ? null : node.get(field);
        return (c == null || c.isNull()) ? "" : c.asString().trim();
    }

    static int intOrDefault(JsonNode node, String field, int fallback) {
        JsonNode c = node == null ? null : node.get(field);
        return (c != null && c.isNumber()) ? c.asInt() : fallback;
    }

    static Integer nullableInt(JsonNode node, String field) {
        JsonNode c = node == null ? null : node.get(field);
        return (c != null && c.isNumber()) ? c.asInt() : null;
    }

    static Long nullableLong(JsonNode node, String field) {
        JsonNode c = node == null ? null : node.get(field);
        return (c != null && c.isNumber()) ? c.asLong() : null;
    }

    static List<String> stringArray(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<String> out = new ArrayList<>(node.size());
        for (JsonNode n : node) {
            if (n != null && !n.isNull()) {
                String v = n.asString().trim();
                if (!v.isBlank()) {
                    out.add(v);
                }
            }
        }
        return List.copyOf(out);
    }

    static Instant parseInstantOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(raw.trim());
        } catch (RuntimeException ex) {
            return null;
        }
    }
}
