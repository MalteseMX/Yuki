package app.maltese.yuki.domain.memory;

import java.time.Instant;
import java.util.List;

public record GraphSearchRequest(
        String query,
        List<String> entityNames,
        int hops,
        boolean includeExpired,
        Instant timeFrom,
        Instant timeTo,
        int limit
) {

    public GraphSearchRequest {
        query = query == null ? "" : query.trim();
        entityNames = entityNames == null ? List.of() : entityNames.stream()
                .filter(s -> s != null && !s.isBlank())
                .map(String::trim)
                .distinct()
                .toList();
        hops = Math.max(1, Math.min(3, hops <= 0 ? 1 : hops));
        limit = Math.max(1, Math.min(50, limit <= 0 ? 12 : limit));
    }
}
