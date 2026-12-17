package app.maltese.yuki.domain.memory;

import java.util.List;

public record GraphUpsertResult(
        List<GraphEntity> entities,
        List<GraphEdge> edges,
        int invalidatedEdgeCount
) {

    public GraphUpsertResult {
        entities = entities == null ? List.of() : List.copyOf(entities);
        edges = edges == null ? List.of() : List.copyOf(edges);
        if (invalidatedEdgeCount < 0) {
            throw new IllegalArgumentException("invalidatedEdgeCount must be >= 0");
        }
    }

    public static GraphUpsertResult empty() {
        return new GraphUpsertResult(List.of(), List.of(), 0);
    }
}
