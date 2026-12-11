package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.agent.ContextCheckpoint;
import app.maltese.yuki.domain.agent.ContextItem;
import app.maltese.yuki.domain.agent.ContextItemType;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.NewContextCheckpoint;
import app.maltese.yuki.domain.agent.NewContextItem;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.persistence.jooq.tables.records.ContextCheckpointsRecord;
import app.maltese.yuki.persistence.jooq.tables.records.ContextItemsRecord;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.impl.DSL;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.ContextCheckpoints.CONTEXT_CHECKPOINTS;
import static app.maltese.yuki.persistence.jooq.tables.ContextItems.CONTEXT_ITEMS;

public final class JooqContextRepository implements ContextRepository {

    private final DSLContext dsl;

    public JooqContextRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<ContextCheckpoint> findCheckpoint(UUID assistantId, int epoch) {
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requirePositive(epoch, "epoch");
        return dsl.selectFrom(CONTEXT_CHECKPOINTS)
                .where(CONTEXT_CHECKPOINTS.ASSISTANT_ID.eq(assistantId)
                        .and(CONTEXT_CHECKPOINTS.EPOCH.eq(epoch)))
                .fetchOptional(JooqContextRepository::mapCheckpoint);
    }

    @Override
    public ContextCheckpoint saveCheckpoint(NewContextCheckpoint checkpoint) {
        DomainPreconditions.requireNonNull(checkpoint, "checkpoint");
        ContextCheckpointsRecord record = dsl.insertInto(CONTEXT_CHECKPOINTS)
                .set(CONTEXT_CHECKPOINTS.USER_ID, checkpoint.userId())
                .set(CONTEXT_CHECKPOINTS.ASSISTANT_ID, checkpoint.assistantId())
                .set(CONTEXT_CHECKPOINTS.EPOCH, checkpoint.epoch())
                .set(CONTEXT_CHECKPOINTS.SUMMARY_TEXT, checkpoint.summaryText())
                .set(CONTEXT_CHECKPOINTS.CORE_BASELINE_SNAPSHOT, checkpoint.coreBaselineSnapshot())
                .set(CONTEXT_CHECKPOINTS.BASELINE_CORE_REV, checkpoint.baselineCoreRev())
                .set(CONTEXT_CHECKPOINTS.COVERS_UNTIL_ITEM_ID, checkpoint.coversUntilItemId())
                .set(CONTEXT_CHECKPOINTS.COVERS_UNTIL_SEQ, checkpoint.coversUntilSeq())
                .set(CONTEXT_CHECKPOINTS.TOKEN_COUNT, checkpoint.tokenCount())
                .onConflict(CONTEXT_CHECKPOINTS.ASSISTANT_ID, CONTEXT_CHECKPOINTS.EPOCH)
                .doUpdate()
                .set(CONTEXT_CHECKPOINTS.SUMMARY_TEXT, checkpoint.summaryText())
                .set(CONTEXT_CHECKPOINTS.CORE_BASELINE_SNAPSHOT, checkpoint.coreBaselineSnapshot())
                .set(CONTEXT_CHECKPOINTS.BASELINE_CORE_REV, checkpoint.baselineCoreRev())
                .set(CONTEXT_CHECKPOINTS.COVERS_UNTIL_ITEM_ID, checkpoint.coversUntilItemId())
                .set(CONTEXT_CHECKPOINTS.COVERS_UNTIL_SEQ, checkpoint.coversUntilSeq())
                .set(CONTEXT_CHECKPOINTS.TOKEN_COUNT, checkpoint.tokenCount())
                .returning()
                .fetchSingle();
        return mapCheckpoint(record);
    }

    @Override
    public List<ContextItem> appendItems(List<NewContextItem> items) {
        DomainPreconditions.requireNonNull(items, "items");
        if (items.isEmpty()) {
            return List.of();
        }
        return dsl.transactionResult(cfg -> {
            DSLContext tx = cfg.dsl();
            List<ContextItem> inserted = new ArrayList<>(items.size());
            for (NewContextItem item : items) {
                ContextItemsRecord r = tx.insertInto(CONTEXT_ITEMS)
                        .set(CONTEXT_ITEMS.USER_ID, item.userId())
                        .set(CONTEXT_ITEMS.ASSISTANT_ID, item.assistantId())
                        .set(CONTEXT_ITEMS.RUN_ID, item.runId())
                        .set(CONTEXT_ITEMS.EPOCH, item.epoch())
                        .set(CONTEXT_ITEMS.STEP_NO, item.stepNo())
                        .set(CONTEXT_ITEMS.ITEM_TYPE, JooqSupport.wire(item.itemType()))
                        .set(CONTEXT_ITEMS.REF_MESSAGE_ID, item.refMessageId())
                        .set(CONTEXT_ITEMS.CORE_REV_INJECTED, item.coreRevInjected())
                        .set(CONTEXT_ITEMS.PAYLOAD, JSONB.valueOf(item.payloadJson()))
                        .set(CONTEXT_ITEMS.SEARCH_TEXT, item.searchText())
                        .set(CONTEXT_ITEMS.TOKEN_COUNT, item.tokenCount())
                        .returning()
                        .fetchSingle();
                inserted.add(mapItem(r));
            }
            return List.copyOf(inserted);
        });
    }

    @Override
    public List<ContextItem> listEpochItems(UUID assistantId, int epoch) {
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requirePositive(epoch, "epoch");
        return dsl.selectFrom(CONTEXT_ITEMS)
                .where(CONTEXT_ITEMS.ASSISTANT_ID.eq(assistantId)
                        .and(CONTEXT_ITEMS.EPOCH.eq(epoch)))
                .orderBy(CONTEXT_ITEMS.ID.asc())
                .fetch(JooqContextRepository::mapItem);
    }

    @Override
    public int sumEpochTokens(UUID assistantId, int epoch) {
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requirePositive(epoch, "epoch");
        BigDecimal sum = dsl.select(DSL.coalesce(DSL.sum(CONTEXT_ITEMS.TOKEN_COUNT), BigDecimal.ZERO))
                .from(CONTEXT_ITEMS)
                .where(CONTEXT_ITEMS.ASSISTANT_ID.eq(assistantId)
                        .and(CONTEXT_ITEMS.EPOCH.eq(epoch)))
                .fetchOne(0, BigDecimal.class);
        return sum == null ? 0 : sum.intValueExact();
    }

    @Override
    public List<ContextItem> searchByText(UUID userId, UUID assistantId, String query, int limit) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        if (query == null || query.isBlank()) {
            return List.of();
        }
        int bounded = Math.max(1, Math.min(100, limit));
        return dsl.selectFrom(CONTEXT_ITEMS)
                .where(CONTEXT_ITEMS.USER_ID.eq(userId)
                        .and(CONTEXT_ITEMS.ASSISTANT_ID.eq(assistantId))
                        .and(CONTEXT_ITEMS.SEARCH_TEXT.containsIgnoreCase(query.trim())))
                .orderBy(CONTEXT_ITEMS.ID.desc())
                .limit(bounded)
                .fetch(JooqContextRepository::mapItem);
    }

    private static ContextCheckpoint mapCheckpoint(ContextCheckpointsRecord r) {
        return new ContextCheckpoint(
                r.getId(),
                r.getUserId(),
                r.getAssistantId(),
                r.getEpoch(),
                r.getSummaryText(),
                r.getCoreBaselineSnapshot(),
                r.getBaselineCoreRev(),
                r.getCoversUntilItemId(),
                r.getCoversUntilSeq(),
                r.getTokenCount(),
                JooqSupport.toInstant(r.getCreatedAt()));
    }

    private static ContextItem mapItem(ContextItemsRecord r) {
        return new ContextItem(
                r.getId(),
                r.getUserId(),
                r.getAssistantId(),
                r.getRunId(),
                r.getEpoch(),
                r.getStepNo(),
                JooqSupport.wire(ContextItemType.class, r.getItemType()),
                r.getRefMessageId(),
                r.getCoreRevInjected(),
                r.getPayload().data(),
                r.getSearchText(),
                r.getTokenCount(),
                JooqSupport.toInstant(r.getCreatedAt()));
    }
}
