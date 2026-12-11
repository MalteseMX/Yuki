package app.maltese.yuki.domain.memory;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EpochSummaryRepository {

    EpochSummary upsertPending(UUID userId, UUID assistantId, int epoch, int sourceTokens, Instant timeFrom, Instant timeTo);

    EpochSummary saveReadyWithChunks(
            UUID summaryId,
            String summaryMd,
            String summaryText,
            String lang,
            int summaryTokens,
            String model,
            List<NewEpochSummaryChunk> chunks);

    void markFailed(UUID summaryId, String errorMessage);

    void markIndexed(UUID summaryId, Instant indexedAt);

    Optional<EpochSummary> findByAssistantAndEpoch(UUID userId, UUID assistantId, int epoch);

    List<EpochSummaryChunk> listChunksBySummary(UUID summaryId);

    List<EpochSummaryChunk> searchChunksByText(UUID userId, UUID assistantId, String query, int limit);
}
