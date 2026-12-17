package app.maltese.yuki.domain.memory;

import java.util.List;

public record GraphSearchResult(
        List<GraphEntity> entities,
        List<GraphEdge> edges,
        List<GraphEpisode> episodes
) {

    public GraphSearchResult {
        entities = entities == null ? List.of() : List.copyOf(entities);
        edges = edges == null ? List.of() : List.copyOf(edges);
        episodes = episodes == null ? List.of() : List.copyOf(episodes);
    }

    public static GraphSearchResult empty() {
        return new GraphSearchResult(List.of(), List.of(), List.of());
    }
}
