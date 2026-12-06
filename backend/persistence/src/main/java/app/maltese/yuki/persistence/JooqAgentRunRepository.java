package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.agent.AgentRun;
import app.maltese.yuki.domain.agent.AgentRunRepository;
import app.maltese.yuki.domain.agent.AgentRunStatus;
import app.maltese.yuki.domain.agent.NewAgentRun;
import app.maltese.yuki.domain.agent.TriggerType;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.TokenUsage;
import app.maltese.yuki.persistence.jooq.tables.records.AgentRunsRecord;
import org.jooq.DSLContext;
import org.jooq.JSONB;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.AgentRuns.AGENT_RUNS;

public final class JooqAgentRunRepository implements AgentRunRepository {

    private final DSLContext dsl;

    public JooqAgentRunRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public AgentRun create(NewAgentRun run) {
        DomainPreconditions.requireNonNull(run, "run");
        AgentRunsRecord record = dsl.insertInto(AGENT_RUNS)
                .set(AGENT_RUNS.ID, run.id())
                .set(AGENT_RUNS.USER_ID, run.userId())
                .set(AGENT_RUNS.CONVERSATION_ID, run.conversationId())
                .set(AGENT_RUNS.ROOT_RUN_ID, run.rootRunId())
                .set(AGENT_RUNS.PARENT_RUN_ID, run.parentRunId())
                .set(AGENT_RUNS.DEPTH, run.depth())
                .set(AGENT_RUNS.AGENT_ROLE, run.agentRole())
                .set(AGENT_RUNS.WORKFLOW_ID, run.workflowId())
                .set(AGENT_RUNS.TRIGGER_TYPE, JooqSupport.wire(run.triggerType()))
                .set(AGENT_RUNS.STATUS, JooqSupport.wire(AgentRunStatus.RUNNING))
                .returning()
                .fetchSingle();
        return map(record);
    }

    @Override
    public Optional<AgentRun> findById(UUID userId, UUID runId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(runId, "runId");
        return dsl.selectFrom(AGENT_RUNS)
                .where(AGENT_RUNS.USER_ID.eq(userId).and(AGENT_RUNS.ID.eq(runId)))
                .fetchOptional(JooqAgentRunRepository::map);
    }

    @Override
    public Optional<AgentRun> findActiveRootRun(UUID userId, UUID conversationId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(conversationId, "conversationId");
        return dsl.selectFrom(AGENT_RUNS)
                .where(AGENT_RUNS.USER_ID.eq(userId)
                        .and(AGENT_RUNS.CONVERSATION_ID.eq(conversationId))
                        .and(AGENT_RUNS.DEPTH.eq(0))
                        .and(AGENT_RUNS.STATUS.eq(JooqSupport.wire(AgentRunStatus.RUNNING))))
                .orderBy(AGENT_RUNS.STARTED_AT.desc())
                .limit(1)
                .fetchOptional(JooqAgentRunRepository::map);
    }

    @Override
    public List<AgentRun> listByRootRunId(UUID userId, UUID rootRunId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(rootRunId, "rootRunId");
        return dsl.selectFrom(AGENT_RUNS)
                .where(AGENT_RUNS.USER_ID.eq(userId).and(AGENT_RUNS.ROOT_RUN_ID.eq(rootRunId)))
                .orderBy(AGENT_RUNS.DEPTH.asc(), AGENT_RUNS.STARTED_AT.asc())
                .fetch(JooqAgentRunRepository::map);
    }

    @Override
    public void recordStepProgress(UUID runId, int stepCount, TokenUsage deltaUsage) {
        DomainPreconditions.requireNonNull(runId, "runId");
        DomainPreconditions.requireNonNegative(stepCount, "stepCount");
        TokenUsage usage = deltaUsage == null ? TokenUsage.ZERO : deltaUsage;
        dsl.update(AGENT_RUNS)
                .set(AGENT_RUNS.STEP_COUNT, stepCount)
                .set(AGENT_RUNS.INPUT_TOKENS, AGENT_RUNS.INPUT_TOKENS.plus(usage.inputTokens()))
                .set(AGENT_RUNS.CACHED_TOKENS, AGENT_RUNS.CACHED_TOKENS.plus(usage.cachedTokens()))
                .set(AGENT_RUNS.OUTPUT_TOKENS, AGENT_RUNS.OUTPUT_TOKENS.plus(usage.outputTokens()))
                .set(AGENT_RUNS.REASONING_TOKENS, AGENT_RUNS.REASONING_TOKENS.plus(usage.reasoningTokens()))
                .where(AGENT_RUNS.ID.eq(runId))
                .execute();
    }

    @Override
    public Optional<AgentRun> finish(UUID runId, AgentRunStatus status, String errorJson) {
        DomainPreconditions.requireNonNull(runId, "runId");
        DomainPreconditions.requireNonNull(status, "status");
        if (!status.isTerminal()) {
            throw new IllegalArgumentException("finish status must be terminal: " + status);
        }
        JSONB errorVal = (errorJson == null || errorJson.isBlank()) ? null : JSONB.valueOf(errorJson);
        return dsl.update(AGENT_RUNS)
                .set(AGENT_RUNS.STATUS, JooqSupport.wire(status))
                .set(AGENT_RUNS.ERROR_JSON, errorVal)
                .set(AGENT_RUNS.FINISHED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                .where(AGENT_RUNS.ID.eq(runId)
                        .and(AGENT_RUNS.STATUS.eq(JooqSupport.wire(AgentRunStatus.RUNNING))))
                .returning()
                .fetchOptional(JooqAgentRunRepository::map);
    }

    private static AgentRun map(AgentRunsRecord r) {
        TokenUsage usage = new TokenUsage(
                r.getInputTokens(),
                r.getCachedTokens(),
                r.getOutputTokens(),
                r.getReasoningTokens());
        String errorJson = r.getErrorJson() == null ? null : r.getErrorJson().data();
        return new AgentRun(
                r.getId(),
                r.getUserId(),
                r.getConversationId(),
                r.getRootRunId(),
                r.getParentRunId(),
                r.getDepth(),
                r.getAgentRole(),
                r.getWorkflowId(),
                JooqSupport.wire(TriggerType.class, r.getTriggerType()),
                JooqSupport.wire(AgentRunStatus.class, r.getStatus()),
                r.getStepCount(),
                usage,
                errorJson,
                JooqSupport.toInstant(r.getStartedAt()),
                JooqSupport.toInstant(r.getFinishedAt()));
    }
}
