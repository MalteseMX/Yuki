package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.agent.ContextCheckpoint;
import app.maltese.yuki.domain.agent.ContextGrepRequest;
import app.maltese.yuki.domain.agent.ContextHistoryPage;
import app.maltese.yuki.domain.agent.ContextItem;
import app.maltese.yuki.domain.agent.ContextItemType;
import app.maltese.yuki.domain.agent.ContextRangeBounds;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.NewContextCheckpoint;
import app.maltese.yuki.domain.agent.NewContextItem;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.persistence.jooq.tables.ContextItems;
import app.maltese.yuki.persistence.jooq.tables.records.ContextCheckpointsRecord;
import app.maltese.yuki.persistence.jooq.tables.records.ContextItemsRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.Record3;
import org.jooq.exception.DataAccessException;
import org.jooq.impl.DSL;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.ContextCheckpoints.CONTEXT_CHECKPOINTS;
import static app.maltese.yuki.persistence.jooq.tables.ContextItems.CONTEXT_ITEMS;

public final class JooqContextRepository implements ContextRepository {

    private static final List<String> EXCLUDED_RECALL_TYPES = List.of(
            ContextItemType.REASONING.wireValue(),
            ContextItemType.SYSTEM_REMINDER.wireValue());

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
        String pattern = "%" + escapeLike(query.trim().toLowerCase(Locale.ROOT)) + "%";
        return dsl.selectFrom(CONTEXT_ITEMS)
                .where(CONTEXT_ITEMS.USER_ID.eq(userId)
                        .and(CONTEXT_ITEMS.ASSISTANT_ID.eq(assistantId))
                        .and(CONTEXT_ITEMS.ITEM_TYPE.notIn(EXCLUDED_RECALL_TYPES))
                        .and(CONTEXT_ITEMS.SEARCH_TEXT.ne(""))
                        .and(DSL.lower(CONTEXT_ITEMS.SEARCH_TEXT).like(pattern, '\\')))
                .orderBy(CONTEXT_ITEMS.ID.desc())
                .limit(bounded)
                .fetch(JooqContextRepository::mapItem);
    }

    @Override
    public ContextHistoryPage fetchHistory(
            UUID userId,
            UUID assistantId,
            Integer epoch,
            Long startItemId,
            Long endItemId,
            Long cursorId,
            UUID runId,
            int limit) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        int bounded = Math.max(1, Math.min(20, limit <= 0 ? 20 : limit));

        Condition cond = CONTEXT_ITEMS.USER_ID.eq(userId)
                .and(CONTEXT_ITEMS.ASSISTANT_ID.eq(assistantId))
                .and(CONTEXT_ITEMS.ITEM_TYPE.notIn(EXCLUDED_RECALL_TYPES));

        if (epoch != null && epoch > 0) {
            cond = cond.and(CONTEXT_ITEMS.EPOCH.eq(epoch));
        }
        if (runId != null) {
            cond = cond.and(CONTEXT_ITEMS.RUN_ID.eq(runId));
        }
        if (startItemId != null && startItemId > 0) {
            cond = cond.and(CONTEXT_ITEMS.ID.ge(startItemId));
        }
        if (endItemId != null && endItemId > 0) {
            cond = cond.and(CONTEXT_ITEMS.ID.le(endItemId));
        }
        if (cursorId != null && cursorId > 0) {
            cond = cond.and(CONTEXT_ITEMS.ID.gt(cursorId));
        }

        List<ContextItem> rows = dsl.selectFrom(CONTEXT_ITEMS)
                .where(cond)
                .orderBy(CONTEXT_ITEMS.ID.asc())
                .limit(bounded + 1)
                .fetch(JooqContextRepository::mapItem);

        boolean hasMore = rows.size() > bounded;
        List<ContextItem> pageItems = hasMore ? List.copyOf(rows.subList(0, bounded)) : List.copyOf(rows);
        Long nextCursor = (hasMore && !pageItems.isEmpty())
                ? pageItems.get(pageItems.size() - 1).id()
                : null;
        return new ContextHistoryPage(pageItems, nextCursor, hasMore);
    }

    @Override
    public Optional<ContextItem> findById(UUID userId, UUID assistantId, long itemId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        if (itemId <= 0) {
            return Optional.empty();
        }
        return dsl.selectFrom(CONTEXT_ITEMS)
                .where(CONTEXT_ITEMS.ID.eq(itemId)
                        .and(CONTEXT_ITEMS.USER_ID.eq(userId))
                        .and(CONTEXT_ITEMS.ASSISTANT_ID.eq(assistantId))
                        .and(CONTEXT_ITEMS.ITEM_TYPE.notIn(EXCLUDED_RECALL_TYPES)))
                .fetchOptional(JooqContextRepository::mapItem);
    }

    @Override
    public List<ContextItem> grepItems(UUID userId, UUID assistantId, ContextGrepRequest request) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        if (request == null || request.patterns().isEmpty()) {
            return List.of();
        }

        Condition cond = CONTEXT_ITEMS.USER_ID.eq(userId)
                .and(CONTEXT_ITEMS.ASSISTANT_ID.eq(assistantId))
                .and(CONTEXT_ITEMS.ITEM_TYPE.notIn(EXCLUDED_RECALL_TYPES))
                .and(CONTEXT_ITEMS.SEARCH_TEXT.ne(""));

        if (request.epoch() != null && request.epoch() > 0) {
            cond = cond.and(CONTEXT_ITEMS.EPOCH.eq(request.epoch()));
        }
        if (request.startItemId() != null && request.startItemId() > 0) {
            cond = cond.and(CONTEXT_ITEMS.ID.ge(request.startItemId()));
        }
        if (request.endItemId() != null && request.endItemId() > 0) {
            cond = cond.and(CONTEXT_ITEMS.ID.le(request.endItemId()));
        }
        if (!request.toolName().isBlank()) {
            String tool = request.toolName();
            ContextItems fc = CONTEXT_ITEMS.as("fc");
            Condition matchCall = CONTEXT_ITEMS.ITEM_TYPE.eq(ContextItemType.FUNCTION_CALL.wireValue())
                    .and(DSL.condition("{0}->>'name' = {1}", CONTEXT_ITEMS.PAYLOAD, DSL.val(tool)));
            Condition matchOutput = CONTEXT_ITEMS.ITEM_TYPE.eq(ContextItemType.FUNCTION_CALL_OUTPUT.wireValue())
                    .and(DSL.exists(
                            DSL.selectOne()
                                    .from(fc)
                                    .where(fc.ASSISTANT_ID.eq(CONTEXT_ITEMS.ASSISTANT_ID)
                                            .and(fc.EPOCH.eq(CONTEXT_ITEMS.EPOCH))
                                            .and(fc.ITEM_TYPE.eq(ContextItemType.FUNCTION_CALL.wireValue()))
                                            .and(DSL.condition("{0}->>'name' = {1}", fc.PAYLOAD, DSL.val(tool)))
                                            .and(DSL.condition("{0}->>'call_id' = {1}->>'call_id'",
                                                    fc.PAYLOAD, CONTEXT_ITEMS.PAYLOAD)))));
            cond = cond.and(matchCall.or(matchOutput));
        }

        List<Condition> patternConditions = new ArrayList<>(request.patterns().size());
        for (String pattern : request.patterns()) {
            if (request.regex()) {
                patternConditions.add(DSL.condition("{0} ~* {1}", CONTEXT_ITEMS.SEARCH_TEXT, DSL.val(pattern)));
            } else {
                String likePattern = "%" + escapeLike(pattern.toLowerCase(Locale.ROOT)) + "%";
                patternConditions.add(DSL.lower(CONTEXT_ITEMS.SEARCH_TEXT).like(likePattern, '\\'));
            }
        }
        cond = cond.and(DSL.or(patternConditions));

        try {
            return dsl.selectFrom(CONTEXT_ITEMS)
                    .where(cond)
                    .orderBy(CONTEXT_ITEMS.ID.desc())
                    .limit(request.limit())
                    .fetch(JooqContextRepository::mapItem);
        } catch (DataAccessException ex) {
            if (request.regex() && ex.sqlState() != null && ex.sqlState().startsWith("2201")) {
                throw new IllegalArgumentException("Invalid regular expression in context_grep: " + ex.getMessage(), ex);
            }
            throw ex;
        }
    }

    @Override
    public Optional<Long> findLatestItemId(UUID userId, UUID assistantId, int epoch) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requirePositive(epoch, "epoch");
        Long maxId = dsl.select(DSL.max(CONTEXT_ITEMS.ID))
                .from(CONTEXT_ITEMS)
                .where(CONTEXT_ITEMS.USER_ID.eq(userId)
                        .and(CONTEXT_ITEMS.ASSISTANT_ID.eq(assistantId))
                        .and(CONTEXT_ITEMS.EPOCH.eq(epoch)))
                .fetchOne(0, Long.class);
        return Optional.ofNullable(maxId);
    }

    @Override
    public Optional<ContextRangeBounds> findRunItemRange(UUID userId, UUID assistantId, UUID runId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonNull(runId, "runId");
        Record3<Integer, Long, Long> rec = dsl.select(
                        CONTEXT_ITEMS.EPOCH,
                        DSL.min(CONTEXT_ITEMS.ID),
                        DSL.max(CONTEXT_ITEMS.ID))
                .from(CONTEXT_ITEMS)
                .where(CONTEXT_ITEMS.USER_ID.eq(userId)
                        .and(CONTEXT_ITEMS.ASSISTANT_ID.eq(assistantId))
                        .and(CONTEXT_ITEMS.RUN_ID.eq(runId)))
                .groupBy(CONTEXT_ITEMS.EPOCH)
                .orderBy(CONTEXT_ITEMS.EPOCH.desc())
                .limit(1)
                .fetchOne();
        if (rec == null || rec.value1() == null || rec.value2() == null || rec.value3() == null) {
            return Optional.empty();
        }
        return Optional.of(new ContextRangeBounds(rec.value1(), rec.value2(), rec.value3()));
    }

    private static String escapeLike(String raw) {
        return raw.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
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
