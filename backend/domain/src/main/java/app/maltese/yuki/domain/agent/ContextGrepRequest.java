package app.maltese.yuki.domain.agent;

import java.util.List;

/**
 * Multi-pattern OR literal/regex search specification against PostgreSQL {@code context_items}
 * (excluding {@code reasoning} and {@code system_reminder}).
 */
public record ContextGrepRequest(
        List<String> patterns,
        boolean regex,
        String toolName,
        Integer epoch,
        Long startItemId,
        Long endItemId,
        int limit
) {

    public ContextGrepRequest {
        patterns = patterns == null ? List.of() : patterns.stream()
                .filter(p -> p != null && !p.isBlank())
                .map(String::trim)
                .distinct()
                .toList();
        toolName = toolName == null ? "" : toolName.trim();
        limit = Math.max(1, Math.min(50, limit <= 0 ? 15 : limit));
    }
}
