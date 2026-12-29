package app.maltese.yuki.domain.memory;

import app.maltese.yuki.common.id.UuidV7;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Port for the per-assistant dual-layer temporal knowledge graph (Neo4j 5.x) storing
 * {@code :Entity} nodes, bitemporal {@code :RELATES_TO} fact edges, and timeline
 * {@code :Episode} milestones with PostgreSQL {@code context_items} anchors.
 */
public interface MemoryGraphPort {

    GraphSearchResult search(UUID userId, UUID assistantId, GraphSearchRequest request);

    GraphUpsertResult upsertFacts(
            UUID userId,
            UUID assistantId,
            List<GraphFactUpsert> facts,
            UUID sourceRunId,
            Integer sourceEpoch,
            Long sourceItemId);

    GraphInvalidateResult invalidate(UUID userId, UUID assistantId, GraphInvalidateRequest request);

    GraphEpisode recordEpisode(UUID userId, UUID assistantId, GraphEpisodeRecordRequest request);

    /**
     * Returns the highest {@code end_item_id} recorded on any {@code :Episode} for this assistant
     * in {@code epoch}, so subsequent episodes anchor cleanly from the previous milestone forward.
     */
    default Optional<Long> findLatestEpisodeEndItemId(UUID userId, UUID assistantId, int epoch) {
        return Optional.empty();
    }

    default boolean isEnabled() {
        return true;
    }

    static MemoryGraphPort noop() {
        return new MemoryGraphPort() {
            @Override
            public GraphSearchResult search(UUID userId, UUID assistantId, GraphSearchRequest request) {
                return GraphSearchResult.empty();
            }

            @Override
            public GraphUpsertResult upsertFacts(
                    UUID userId,
                    UUID assistantId,
                    List<GraphFactUpsert> facts,
                    UUID sourceRunId,
                    Integer sourceEpoch,
                    Long sourceItemId) {
                return GraphUpsertResult.empty();
            }

            @Override
            public GraphInvalidateResult invalidate(UUID userId, UUID assistantId, GraphInvalidateRequest request) {
                return GraphInvalidateResult.zero();
            }

            @Override
            public GraphEpisode recordEpisode(UUID userId, UUID assistantId, GraphEpisodeRecordRequest request) {
                Instant now = Instant.now();
                return new GraphEpisode(
                        UuidV7.next(),
                        userId,
                        assistantId,
                        request.title(),
                        request.summary(),
                        request.startedAt() == null ? now : request.startedAt(),
                        request.endedAt() == null ? now : request.endedAt(),
                        request.epoch(),
                        request.startItemId(),
                        request.endItemId(),
                        request.startSeq(),
                        request.endSeq(),
                        request.runIds(),
                        request.mentionedEntities());
            }

            @Override
            public boolean isEnabled() {
                return false;
            }
        };
    }
}
