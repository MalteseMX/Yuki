package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.tool.NewToolCall;
import app.maltese.yuki.domain.tool.ReviewDecisionType;
import app.maltese.yuki.domain.tool.ToolCallRecord;
import app.maltese.yuki.domain.tool.ToolCallRepository;
import app.maltese.yuki.domain.tool.ToolCallStatus;
import app.maltese.yuki.persistence.jooq.tables.records.ToolCallsRecord;
import org.jooq.DSLContext;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.ToolCalls.TOOL_CALLS;

public final class JooqToolCallRepository implements ToolCallRepository {

    private final DSLContext dsl;

    public JooqToolCallRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public ToolCallRecord create(NewToolCall call) {
        DomainPreconditions.requireNonNull(call, "call");
        ToolCallsRecord record = dsl.insertInto(TOOL_CALLS)
                .set(TOOL_CALLS.ID, call.id())
                .set(TOOL_CALLS.USER_ID, call.userId())
                .set(TOOL_CALLS.ASSISTANT_ID, call.assistantId())
                .set(TOOL_CALLS.RUN_ID, call.runId())
                .set(TOOL_CALLS.EPOCH, call.epoch())
                .set(TOOL_CALLS.STEP_NO, call.stepNo())
                .set(TOOL_CALLS.PARENT_TOOL_CALL_ID, call.parentToolCallId())
                .set(TOOL_CALLS.PROGRAM_CALL_INDEX, call.programCallIndex())
                .set(TOOL_CALLS.PROVIDER_CALL_ID, call.providerCallId())
                .set(TOOL_CALLS.TOOL_NAME, call.toolName())
                .set(TOOL_CALLS.ARGUMENTS_JSON, JooqSupport.toJsonb(call.argumentsJson(), "{}"))
                .set(TOOL_CALLS.STATUS, JooqSupport.wire(ToolCallStatus.RUNNING))
                .set(TOOL_CALLS.REVIEW_DECISION, JooqSupport.wire(ReviewDecisionType.SKIPPED))
                .returning()
                .fetchSingle();
        return map(record);
    }

    @Override
    public boolean insertIfAbsent(NewToolCall call) {
        DomainPreconditions.requireNonNull(call, "call");
        int inserted = dsl.insertInto(TOOL_CALLS)
                .set(TOOL_CALLS.ID, call.id())
                .set(TOOL_CALLS.USER_ID, call.userId())
                .set(TOOL_CALLS.ASSISTANT_ID, call.assistantId())
                .set(TOOL_CALLS.RUN_ID, call.runId())
                .set(TOOL_CALLS.EPOCH, call.epoch())
                .set(TOOL_CALLS.STEP_NO, call.stepNo())
                .set(TOOL_CALLS.PARENT_TOOL_CALL_ID, call.parentToolCallId())
                .set(TOOL_CALLS.PROGRAM_CALL_INDEX, call.programCallIndex())
                .set(TOOL_CALLS.PROVIDER_CALL_ID, call.providerCallId())
                .set(TOOL_CALLS.TOOL_NAME, call.toolName())
                .set(TOOL_CALLS.ARGUMENTS_JSON, JooqSupport.toJsonb(call.argumentsJson(), "{}"))
                .set(TOOL_CALLS.STATUS, JooqSupport.wire(ToolCallStatus.RUNNING))
                .set(TOOL_CALLS.REVIEW_DECISION, JooqSupport.wire(ReviewDecisionType.SKIPPED))
                .onConflict(TOOL_CALLS.ID)
                .doNothing()
                .execute();
        return inserted > 0;
    }

    @Override
    public Optional<ToolCallRecord> findById(UUID id) {
        DomainPreconditions.requireNonNull(id, "id");
        return dsl.selectFrom(TOOL_CALLS)
                .where(TOOL_CALLS.ID.eq(id))
                .fetchOptional(JooqToolCallRepository::map);
    }

    @Override
    public Optional<ToolCallRecord> findByParentAndIndex(UUID parentToolCallId, int programCallIndex) {
        DomainPreconditions.requireNonNull(parentToolCallId, "parentToolCallId");
        return dsl.selectFrom(TOOL_CALLS)
                .where(TOOL_CALLS.PARENT_TOOL_CALL_ID.eq(parentToolCallId)
                        .and(TOOL_CALLS.PROGRAM_CALL_INDEX.eq(programCallIndex)))
                .fetchOptional(JooqToolCallRepository::map);
    }

    @Override
    public void complete(
            UUID id,
            ToolCallStatus status,
            ReviewDecisionType reviewDecision,
            String reviewReason,
            String outputContent,
            int durationMs) {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(status, "status");
        DomainPreconditions.requireNonNull(reviewDecision, "reviewDecision");
        dsl.update(TOOL_CALLS)
                .set(TOOL_CALLS.STATUS, JooqSupport.wire(status))
                .set(TOOL_CALLS.REVIEW_DECISION, JooqSupport.wire(reviewDecision))
                .set(TOOL_CALLS.REVIEW_REASON, reviewReason == null ? "" : reviewReason)
                .set(TOOL_CALLS.OUTPUT_CONTENT, outputContent == null ? "" : outputContent)
                .set(TOOL_CALLS.DURATION_MS, Math.max(0, durationMs))
                .set(TOOL_CALLS.FINISHED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                .where(TOOL_CALLS.ID.eq(id))
                .execute();
    }

    @Override
    public List<ToolCallRecord> listByRunId(UUID userId, UUID runId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(runId, "runId");
        return dsl.selectFrom(TOOL_CALLS)
                .where(TOOL_CALLS.USER_ID.eq(userId).and(TOOL_CALLS.RUN_ID.eq(runId)))
                .orderBy(TOOL_CALLS.STEP_NO.asc(), TOOL_CALLS.STARTED_AT.asc())
                .fetch(JooqToolCallRepository::map);
    }

    private static ToolCallRecord map(ToolCallsRecord r) {
        return new ToolCallRecord(
                r.getId(),
                r.getUserId(),
                r.getAssistantId(),
                r.getRunId(),
                r.getEpoch(),
                r.getStepNo(),
                r.getParentToolCallId(),
                r.getProgramCallIndex(),
                r.getProviderCallId(),
                r.getToolName(),
                r.getArgumentsJson() == null ? "{}" : r.getArgumentsJson().data(),
                JooqSupport.wire(ToolCallStatus.class, r.getStatus()),
                JooqSupport.wire(ReviewDecisionType.class, r.getReviewDecision()),
                r.getReviewReason(),
                r.getOutputContent(),
                r.getDurationMs(),
                JooqSupport.toInstant(r.getStartedAt()),
                JooqSupport.toInstant(r.getFinishedAt()));
    }
}
