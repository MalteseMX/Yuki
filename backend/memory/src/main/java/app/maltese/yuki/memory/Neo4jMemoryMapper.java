package app.maltese.yuki.memory;

import app.maltese.yuki.domain.memory.GraphEdge;
import app.maltese.yuki.domain.memory.GraphEntity;
import app.maltese.yuki.domain.memory.GraphEpisode;
import org.neo4j.driver.Record;
import org.neo4j.driver.Value;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Pure mapping, timestamp formatting, and text normalization helpers for {@link Neo4jMemoryGraphRepository}.
 */
final class Neo4jMemoryMapper {

    // Fixed-width UTC ISO-8601 (always includes 3-digit millis) so lexicographical range
    // comparisons in Cypher match chronological Instant order even on whole-second timestamps.
    private static final DateTimeFormatter ISO_UTC_MILLIS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private Neo4jMemoryMapper() {
    }

    static String formatTimestamp(Instant instant) {
        return ISO_UTC_MILLIS.format(instant);
    }

    static List<String> buildLookupTerms(String query, List<String> entityNames) {
        Set<String> terms = new LinkedHashSet<>();
        if (entityNames != null) {
            for (String name : entityNames) {
                String norm = normalizeName(name);
                if (!norm.isEmpty()) {
                    terms.add(norm);
                }
            }
        }
        if (query != null && !query.isBlank()) {
            String normQ = normalizeName(query);
            if (!normQ.isEmpty()) {
                terms.add(normQ);
            }
            for (String token : query.trim().split("[\\s,.;:!?()\\[\\]{}\"'，。；：！？（）【】、]+")) {
                if (token.length() >= 2) {
                    String nt = normalizeName(token);
                    if (!nt.isEmpty()) {
                        terms.add(nt);
                    }
                }
            }
        }
        return List.copyOf(terms);
    }

    /**
     * Checks whether {@code normalizedQuery} mentions {@code candidate}.
     * Pure ASCII candidates require non-alphanumeric boundaries so short Latin entities
     * (e.g. {@code go}, {@code sh}) never false-match inside unrelated words ({@code google}).
     */
    static boolean containsMention(String normalizedQuery, String candidate) {
        if (normalizedQuery == null || normalizedQuery.isBlank() || candidate == null || candidate.isBlank()) {
            return false;
        }
        String normCand = normalizeName(candidate);
        if (normCand.length() < 2) {
            return false;
        }
        if (!isPureAscii(normCand)) {
            return normalizedQuery.contains(normCand);
        }
        int from = 0;
        while (from <= normalizedQuery.length() - normCand.length()) {
            int idx = normalizedQuery.indexOf(normCand, from);
            if (idx < 0) {
                return false;
            }
            boolean leftOk = idx == 0 || !isAsciiAlphaNum(normalizedQuery.charAt(idx - 1));
            int afterIdx = idx + normCand.length();
            boolean rightOk = afterIdx >= normalizedQuery.length()
                    || !isAsciiAlphaNum(normalizedQuery.charAt(afterIdx));
            if (leftOk && rightOk) {
                return true;
            }
            from = idx + 1;
        }
        return false;
    }

    private static boolean isPureAscii(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) >= 128) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAsciiAlphaNum(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
    }

    static String normalizeName(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    static List<String> mergeDistinct(List<String> existing, List<String> incoming) {
        Set<String> merged = new LinkedHashSet<>();
        if (existing != null) {
            for (String s : existing) {
                if (s != null && !s.isBlank()) {
                    merged.add(s.trim());
                }
            }
        }
        if (incoming != null) {
            for (String s : incoming) {
                if (s != null && !s.isBlank()) {
                    merged.add(s.trim());
                }
            }
        }
        return new ArrayList<>(merged);
    }

    static String buildEntityEmbedText(String name, List<String> aliases, String summary) {
        StringBuilder sb = new StringBuilder();
        if (name != null) {
            sb.append(name.trim());
        }
        if (aliases != null && !aliases.isEmpty()) {
            sb.append(" (").append(String.join(", ", aliases)).append(')');
        }
        if (summary != null && !summary.isBlank()) {
            sb.append(": ").append(summary.trim());
        }
        return sb.toString().trim();
    }

    static GraphEntity mapEntity(Value nodeVal) {
        var n = nodeVal.asNode();
        return new GraphEntity(
                UUID.fromString(n.get("id").asString()),
                UUID.fromString(n.get("user_id").asString()),
                UUID.fromString(n.get("assistant_id").asString()),
                n.get("name").asString(""),
                n.get("normalized_name").asString(""),
                n.get("entity_type").asString("concept"),
                stringList(n.get("aliases")),
                stringList(n.get("identifiers")),
                n.get("summary").asString(""),
                parseInstant(n.get("created_at"), Instant.EPOCH),
                parseInstant(n.get("updated_at"), Instant.EPOCH));
    }

    static GraphEdge mapEdge(Record rec) {
        var r = rec.get("r").asRelationship();
        String runIdRaw = r.get("source_run_id").asString("");
        UUID sourceRunId = runIdRaw.isBlank() ? null : UUID.fromString(runIdRaw);
        Integer sourceEpoch = r.get("source_epoch").isNull() ? null : r.get("source_epoch").asInt();
        Long sourceItemId = r.get("source_item_id").isNull() ? null : r.get("source_item_id").asLong();

        return new GraphEdge(
                UUID.fromString(r.get("id").asString()),
                UUID.fromString(r.get("user_id").asString()),
                UUID.fromString(r.get("assistant_id").asString()),
                UUID.fromString(rec.get("srcId").asString()),
                rec.get("srcName").asString(""),
                UUID.fromString(rec.get("dstId").asString()),
                rec.get("dstName").asString(""),
                r.get("predicate").asString(""),
                r.get("fact").asString(""),
                parseInstant(r.get("valid_at"), null),
                parseInstant(r.get("invalid_at"), null),
                parseInstant(r.get("created_at"), Instant.EPOCH),
                parseInstant(r.get("expired_at"), null),
                r.get("invalidation_reason").asString(""),
                sourceRunId,
                sourceEpoch,
                sourceItemId);
    }

    static GraphEpisode mapEpisode(Record rec) {
        var ep = rec.get("ep").asNode();
        List<String> mentioned = rec.containsKey("mentioned") ? stringList(rec.get("mentioned")) : List.of();
        return new GraphEpisode(
                UUID.fromString(ep.get("id").asString()),
                UUID.fromString(ep.get("user_id").asString()),
                UUID.fromString(ep.get("assistant_id").asString()),
                ep.get("title").asString(""),
                ep.get("summary").asString(""),
                parseInstant(ep.get("started_at"), Instant.EPOCH),
                parseInstant(ep.get("ended_at"), Instant.EPOCH),
                ep.get("epoch").isNull() ? null : ep.get("epoch").asInt(),
                ep.get("start_item_id").isNull() ? null : ep.get("start_item_id").asLong(),
                ep.get("end_item_id").isNull() ? null : ep.get("end_item_id").asLong(),
                ep.get("start_seq").isNull() ? null : ep.get("start_seq").asLong(),
                ep.get("end_seq").isNull() ? null : ep.get("end_seq").asLong(),
                stringList(ep.get("run_ids")),
                mentioned);
    }

    static List<String> stringList(Value v) {
        if (v == null || v.isNull()) {
            return List.of();
        }
        return v.asList(val -> val == null || val.isNull() ? "" : val.asString(""))
                .stream()
                .filter(s -> !s.isBlank())
                .toList();
    }

    static Instant parseInstant(Value v, Instant fallback) {
        if (v == null || v.isNull()) {
            return fallback;
        }
        String s = v.asString("");
        if (s.isBlank()) {
            return fallback;
        }
        return Instant.parse(s);
    }

    static <T> List<T> cap(Collection<T> col, int limit) {
        if (col.size() <= limit) {
            return List.copyOf(col);
        }
        List<T> list = new ArrayList<>(limit);
        int count = 0;
        for (T item : col) {
            if (count++ >= limit) {
                break;
            }
            list.add(item);
        }
        return List.copyOf(list);
    }
}
