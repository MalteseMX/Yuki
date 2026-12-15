package app.maltese.yuki.persistence;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.memory.EpochSummary;
import app.maltese.yuki.domain.memory.EpochSummaryChunk;
import app.maltese.yuki.domain.memory.EpochSummaryRepository;
import app.maltese.yuki.domain.memory.EpochSummaryStatus;
import app.maltese.yuki.domain.memory.NewEpochSummaryChunk;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.persistence.jooq.tables.records.EpochSummariesRecord;
import app.maltese.yuki.persistence.jooq.tables.records.EpochSummaryChunksRecord;
import org.jooq.DSLContext;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.EpochSummaries.EPOCH_SUMMARIES;
import static app.maltese.yuki.persistence.jooq.tables.EpochSummaryChunks.EPOCH_SUMMARY_CHUNKS;

public final class JooqEpochSummaryRepository implements EpochSummaryRepository {

    private final DSLContext dsl;

    public JooqEpochSummaryRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public EpochSummary upsertPending(
            UUID userId, UUID assistantId, int epoch, int sourceTokens, Instant timeFrom, Instant timeTo) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requirePositive(epoch, "epoch");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        EpochSummariesRecord rec = dsl.insertInto(EPOCH_SUMMARIES)
                .set(EPOCH_SUMMARIES.ID, UuidV7.next())
                .set(EPOCH_SUMMARIES.USER_ID, userId)
                .set(EPOCH_SUMMARIES.ASSISTANT_ID, assistantId)
                .set(EPOCH_SUMMARIES.EPOCH, epoch)
                .set(EPOCH_SUMMARIES.STATUS, JooqSupport.wire(EpochSummaryStatus.RUNNING))
                .set(EPOCH_SUMMARIES.SOURCE_TOKENS, Math.max(0, sourceTokens))
                .set(EPOCH_SUMMARIES.TIME_FROM, JooqSupport.toOffsetDateTime(timeFrom))
                .set(EPOCH_SUMMARIES.TIME_TO, JooqSupport.toOffsetDateTime(timeTo))
                .set(EPOCH_SUMMARIES.ATTEMPTS, 1)
                .set(EPOCH_SUMMARIES.UPDATED_AT, now)
                .onConflict(EPOCH_SUMMARIES.ASSISTANT_ID, EPOCH_SUMMARIES.EPOCH)
                .doUpdate()
                .set(EPOCH_SUMMARIES.STATUS, JooqSupport.wire(EpochSummaryStatus.RUNNING))
                .set(EPOCH_SUMMARIES.SOURCE_TOKENS, Math.max(0, sourceTokens))
                .set(EPOCH_SUMMARIES.ATTEMPTS, EPOCH_SUMMARIES.ATTEMPTS.plus(1))
                .set(EPOCH_SUMMARIES.ERROR_MESSAGE, "")
                .set(EPOCH_SUMMARIES.UPDATED_AT, now)
                .returning()
                .fetchSingle();
        return mapSummary(rec);
    }

    @Override
    public EpochSummary saveReadyWithChunks(
            UUID summaryId,
            String summaryMd,
            String summaryText,
            String lang,
            int summaryTokens,
            String model,
            List<NewEpochSummaryChunk> chunks) {
        DomainPreconditions.requireNonNull(summaryId, "summaryId");
        return dsl.transactionResult(cfg -> {
            DSLContext tx = cfg.dsl();
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

            EpochSummariesRecord updated = tx.update(EPOCH_SUMMARIES)
                    .set(EPOCH_SUMMARIES.STATUS, JooqSupport.wire(EpochSummaryStatus.READY))
                    .set(EPOCH_SUMMARIES.SUMMARY_MD, summaryMd == null ? "" : summaryMd)
                    .set(EPOCH_SUMMARIES.SUMMARY_TEXT, summaryText == null ? "" : summaryText)
                    .set(EPOCH_SUMMARIES.LANG, (lang == null || lang.isBlank()) ? "zh" : lang)
                    .set(EPOCH_SUMMARIES.SUMMARY_TOKENS, Math.max(0, summaryTokens))
                    .set(EPOCH_SUMMARIES.MODEL, model == null ? "" : model)
                    .set(EPOCH_SUMMARIES.ERROR_MESSAGE, "")
                    .set(EPOCH_SUMMARIES.FINISHED_AT, now)
                    .set(EPOCH_SUMMARIES.UPDATED_AT, now)
                    .where(EPOCH_SUMMARIES.ID.eq(summaryId))
                    .returning()
                    .fetchSingle();

            tx.deleteFrom(EPOCH_SUMMARY_CHUNKS)
                    .where(EPOCH_SUMMARY_CHUNKS.SUMMARY_ID.eq(summaryId))
                    .execute();

            if (chunks != null) {
                for (NewEpochSummaryChunk chunk : chunks) {
                    tx.insertInto(EPOCH_SUMMARY_CHUNKS)
                            .set(EPOCH_SUMMARY_CHUNKS.ID, UuidV7.next())
                            .set(EPOCH_SUMMARY_CHUNKS.SUMMARY_ID, summaryId)
                            .set(EPOCH_SUMMARY_CHUNKS.USER_ID, updated.getUserId())
                            .set(EPOCH_SUMMARY_CHUNKS.ASSISTANT_ID, updated.getAssistantId())
                            .set(EPOCH_SUMMARY_CHUNKS.EPOCH, updated.getEpoch())
                            .set(EPOCH_SUMMARY_CHUNKS.CHUNK_INDEX, chunk.chunkIndex())
                            .set(EPOCH_SUMMARY_CHUNKS.HEADING_PATH, chunk.headingPath())
                            .set(EPOCH_SUMMARY_CHUNKS.CONTENT_MD, chunk.contentMd())
                            .set(EPOCH_SUMMARY_CHUNKS.CONTENT_TEXT, chunk.contentText())
                            .set(EPOCH_SUMMARY_CHUNKS.TOKEN_COUNT, chunk.tokenCount())
                            .set(EPOCH_SUMMARY_CHUNKS.LANG, chunk.lang())
                            .execute();
                }
            }
            return mapSummary(updated);
        });
    }

    @Override
    public void markFailed(UUID summaryId, String errorMessage) {
        DomainPreconditions.requireNonNull(summaryId, "summaryId");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        dsl.update(EPOCH_SUMMARIES)
                .set(EPOCH_SUMMARIES.STATUS, JooqSupport.wire(EpochSummaryStatus.FAILED))
                .set(EPOCH_SUMMARIES.ERROR_MESSAGE, errorMessage == null ? "" : errorMessage)
                .set(EPOCH_SUMMARIES.UPDATED_AT, now)
                .where(EPOCH_SUMMARIES.ID.eq(summaryId))
                .execute();
    }

    @Override
    public void markIndexed(UUID summaryId, Instant indexedAt) {
        DomainPreconditions.requireNonNull(summaryId, "summaryId");
        OffsetDateTime ts = JooqSupport.toOffsetDateTime(indexedAt == null ? Instant.now() : indexedAt);
        dsl.update(EPOCH_SUMMARIES)
                .set(EPOCH_SUMMARIES.INDEXED_AT, ts)
                .set(EPOCH_SUMMARIES.UPDATED_AT, ts)
                .where(EPOCH_SUMMARIES.ID.eq(summaryId))
                .execute();
    }

    @Override
    public Optional<EpochSummary> findByAssistantAndEpoch(UUID userId, UUID assistantId, int epoch) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        return dsl.selectFrom(EPOCH_SUMMARIES)
                .where(EPOCH_SUMMARIES.USER_ID.eq(userId)
                        .and(EPOCH_SUMMARIES.ASSISTANT_ID.eq(assistantId))
                        .and(EPOCH_SUMMARIES.EPOCH.eq(epoch)))
                .fetchOptional(JooqEpochSummaryRepository::mapSummary);
    }

    @Override
    public List<EpochSummaryChunk> listChunksBySummary(UUID summaryId) {
        DomainPreconditions.requireNonNull(summaryId, "summaryId");
        return dsl.selectFrom(EPOCH_SUMMARY_CHUNKS)
                .where(EPOCH_SUMMARY_CHUNKS.SUMMARY_ID.eq(summaryId))
                .orderBy(EPOCH_SUMMARY_CHUNKS.CHUNK_INDEX.asc())
                .fetch(JooqEpochSummaryRepository::mapChunk);
    }

    @Override
    public List<EpochSummaryChunk> searchChunksByText(UUID userId, UUID assistantId, String query, int limit) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        if (query == null || query.isBlank()) {
            return List.of();
        }
        int bounded = Math.max(1, Math.min(100, limit));
        String q = query.trim();
        return dsl.selectFrom(EPOCH_SUMMARY_CHUNKS)
                .where(EPOCH_SUMMARY_CHUNKS.USER_ID.eq(userId)
                        .and(EPOCH_SUMMARY_CHUNKS.ASSISTANT_ID.eq(assistantId))
                        .and(EPOCH_SUMMARY_CHUNKS.CONTENT_TEXT.containsIgnoreCase(q)
                                .or(EPOCH_SUMMARY_CHUNKS.HEADING_PATH.containsIgnoreCase(q))))
                .orderBy(EPOCH_SUMMARY_CHUNKS.EPOCH.desc(), EPOCH_SUMMARY_CHUNKS.CHUNK_INDEX.asc())
                .limit(bounded)
                .fetch(JooqEpochSummaryRepository::mapChunk);
    }

    private static EpochSummary mapSummary(EpochSummariesRecord r) {
        return new EpochSummary(
                r.getId(),
                r.getUserId(),
                r.getAssistantId(),
                r.getEpoch(),
                JooqSupport.wire(EpochSummaryStatus.class, r.getStatus()),
                r.getSummaryMd(),
                r.getSummaryText(),
                r.getLang(),
                r.getSourceTokens(),
                r.getSummaryTokens(),
                r.getModel(),
                r.getAttempts(),
                r.getErrorMessage(),
                JooqSupport.toInstant(r.getTimeFrom()),
                JooqSupport.toInstant(r.getTimeTo()),
                JooqSupport.toInstant(r.getFinishedAt()),
                JooqSupport.toInstant(r.getIndexedAt()),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }

    private static EpochSummaryChunk mapChunk(EpochSummaryChunksRecord r) {
        return new EpochSummaryChunk(
                r.getId(),
                r.getSummaryId(),
                r.getUserId(),
                r.getAssistantId(),
                r.getEpoch(),
                r.getChunkIndex(),
                r.getHeadingPath(),
                r.getContentMd(),
                r.getContentText(),
                r.getTokenCount(),
                r.getLang(),
                JooqSupport.toInstant(r.getCreatedAt()));
    }
}
