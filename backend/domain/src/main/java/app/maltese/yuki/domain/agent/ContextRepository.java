package app.maltese.yuki.domain.agent;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ContextRepository {

    Optional<ContextCheckpoint> findCheckpoint(UUID assistantId, int epoch);

    ContextCheckpoint saveCheckpoint(NewContextCheckpoint checkpoint);

    List<ContextItem> appendItems(List<NewContextItem> items);

    List<ContextItem> listEpochItems(UUID assistantId, int epoch);

    int sumEpochTokens(UUID assistantId, int epoch);

    default List<ContextItem> searchByText(UUID userId, UUID assistantId, String query, int limit) {
        return List.of();
    }

    /**
     * Cursor-paginated recall of {@code context_items} strictly excluding {@code reasoning} and
     * {@code system_reminder}. Preserves {@code user_message}, {@code assistant_message},
     * {@code function_call}, and {@code function_call_output}.
     */
    default ContextHistoryPage fetchHistory(
            UUID userId,
            UUID assistantId,
            Integer epoch,
            Long startItemId,
            Long endItemId,
            Long cursorId,
            UUID runId,
            int limit) {
        return ContextHistoryPage.empty();
    }

    /**
     * O(1) primary-key lookup of a single {@code context_items} row scoped to {@code (userId, assistantId)},
     * returning empty for {@code reasoning} and {@code system_reminder}.
     */
    default Optional<ContextItem> findById(UUID userId, UUID assistantId, long itemId) {
        return Optional.empty();
    }

    /**
     * Zero-tokenizer multi-pattern OR literal/regex search over {@code context_items}, strictly
     * excluding {@code reasoning} and {@code system_reminder}.
     */
    default List<ContextItem> grepItems(UUID userId, UUID assistantId, ContextGrepRequest request) {
        return List.of();
    }

    /**
     * Returns the latest {@code context_items.id} in the given epoch for anchor injection.
     */
    default Optional<Long> findLatestItemId(UUID userId, UUID assistantId, int epoch) {
        return Optional.empty();
    }

    /**
     * Returns the inclusive {@code [startItemId, endItemId]} bounds for a given run.
     */
    default Optional<ContextRangeBounds> findRunItemRange(UUID userId, UUID assistantId, UUID runId) {
        return Optional.empty();
    }
}
