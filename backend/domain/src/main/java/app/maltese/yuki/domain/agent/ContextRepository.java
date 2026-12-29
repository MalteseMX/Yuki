package app.maltese.yuki.domain.agent;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface ContextRepository {

    Optional<ContextCheckpoint> findCheckpoint(UUID assistantId, int epoch);

    ContextCheckpoint saveCheckpoint(NewContextCheckpoint checkpoint);

    List<ContextItem> appendItems(List<NewContextItem> items);

    /**
     * Returns whether this repository supports committing compaction (optimistic epoch advance,
     * checkpoint upsert, and retained item copy) inside a single database transaction.
     */
    default boolean supportsAtomicCompaction() {
        return false;
    }

    /**
     * Atomically advances {@code assistants.current_epoch} from {@code oldEpoch} to
     * {@code checkpoint.epoch()}, saves the checkpoint, and copies retained items in one transaction.
     * Returns {@code false} without persisting anything if the epoch already advanced concurrently.
     */
    default boolean commitCompaction(
            UUID userId,
            UUID assistantId,
            int oldEpoch,
            NewContextCheckpoint checkpoint,
            List<NewContextItem> retainedItems) {
        throw new UnsupportedOperationException("Atomic compaction not supported");
    }

    List<ContextItem> listEpochItems(UUID assistantId, int epoch);

    int sumEpochTokens(UUID assistantId, int epoch);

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

    /**
     * Returns the inclusive item, message sequence, and run bounds within {@code epoch}
     * strictly after {@code afterItemId} (or from the start of {@code epoch} when {@code afterItemId == null}).
     */
    default Optional<ContextRangeBounds> findEpisodeRangeSince(
            UUID userId,
            UUID assistantId,
            int epoch,
            Long afterItemId) {
        return Optional.empty();
    }

    /**
     * Resolves {@code toolName} for {@code function_call} items matching {@code callIds},
     * allowing paginated {@code context_history_fetch} to label tool outputs whose matching call
     * landed on a previous page.
     */
    default Map<String, String> findToolNamesByCallIds(
            UUID userId,
            UUID assistantId,
            Collection<String> callIds) {
        return Map.of();
    }
}
