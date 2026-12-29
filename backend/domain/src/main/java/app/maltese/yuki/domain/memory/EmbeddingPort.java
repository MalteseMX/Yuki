package app.maltese.yuki.domain.memory;

import java.util.List;
import java.util.Optional;

/**
 * Vector embedding port backed by the official OpenAI Java SDK ({@code com.openai:openai-java})
 * with optional Redis SHA-256 caching. Returns empty when embeddings are disabled so graph search
 * gracefully falls back to exact and keyword matching.
 */
public interface EmbeddingPort {

    Optional<float[]> embed(String text);

    default List<Optional<float[]>> embedBatch(List<String> texts) {
        return texts.stream().map(this::embed).toList();
    }

    static EmbeddingPort noop() {
        return text -> Optional.empty();
    }
}
