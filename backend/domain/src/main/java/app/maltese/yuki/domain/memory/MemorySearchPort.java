package app.maltese.yuki.domain.memory;

import java.util.List;
import java.util.UUID;

/**
 * Per-assistant hybrid search port (ES 8 BM25 + kNN -> deterministic RRF, with automatic PG fallback).
 */
public interface MemorySearchPort {

    List<MemorySearchHit> searchMemories(UUID userId, UUID assistantId, String query, int topK);

    List<MemorySearchHit> searchConversationDetails(UUID userId, UUID assistantId, String query, int topK);

    static MemorySearchPort empty() {
        return new MemorySearchPort() {
            @Override
            public List<MemorySearchHit> searchMemories(UUID userId, UUID assistantId, String query, int topK) {
                return List.of();
            }

            @Override
            public List<MemorySearchHit> searchConversationDetails(UUID userId, UUID assistantId, String query, int topK) {
                return List.of();
            }
        };
    }
}
