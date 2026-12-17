package app.maltese.yuki.domain.memory;

import java.util.List;
import java.util.UUID;

public record GraphInvalidateRequest(
        List<UUID> edgeIds,
        List<GraphTripleMatcher> triples,
        GraphEntityMergeSpec mergeEntities,
        String reason
) {

    public GraphInvalidateRequest {
        edgeIds = edgeIds == null ? List.of() : List.copyOf(edgeIds);
        triples = triples == null ? List.of() : List.copyOf(triples);
        reason = reason == null ? "" : reason.trim();
    }
}
