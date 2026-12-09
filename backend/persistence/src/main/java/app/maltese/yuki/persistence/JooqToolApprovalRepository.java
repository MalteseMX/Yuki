package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.tool.NewToolApproval;
import app.maltese.yuki.domain.tool.RiskLevel;
import app.maltese.yuki.domain.tool.ToolApproval;
import app.maltese.yuki.domain.tool.ToolApprovalRepository;
import app.maltese.yuki.domain.tool.ToolApprovalStatus;
import app.maltese.yuki.persistence.jooq.tables.records.ToolApprovalsRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.ToolApprovals.TOOL_APPROVALS;

public final class JooqToolApprovalRepository implements ToolApprovalRepository {

    private final DSLContext dsl;

    public JooqToolApprovalRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public ToolApproval create(NewToolApproval approval) {
        DomainPreconditions.requireNonNull(approval, "approval");
        ToolApprovalsRecord record = dsl.insertInto(TOOL_APPROVALS)
                .set(TOOL_APPROVALS.ID, approval.id())
                .set(TOOL_APPROVALS.USER_ID, approval.userId())
                .set(TOOL_APPROVALS.ASSISTANT_ID, approval.assistantId())
                .set(TOOL_APPROVALS.RUN_ID, approval.runId())
                .set(TOOL_APPROVALS.TOOL_CALL_ID, approval.toolCallId())
                .set(TOOL_APPROVALS.TOOL_NAME, approval.toolName())
                .set(TOOL_APPROVALS.ARGUMENTS_JSON, JooqSupport.toJsonb(approval.argumentsJson(), "{}"))
                .set(TOOL_APPROVALS.ARGUMENTS_SHA256, approval.argumentsSha256())
                .set(TOOL_APPROVALS.RISK_LEVEL, JooqSupport.wire(approval.riskLevel()))
                .set(TOOL_APPROVALS.USER_SUMMARY, approval.userSummary())
                .set(TOOL_APPROVALS.REASON, approval.reason())
                .set(TOOL_APPROVALS.STATUS, JooqSupport.wire(ToolApprovalStatus.PENDING))
                .set(TOOL_APPROVALS.EXPIRES_AT, JooqSupport.toOffsetDateTime(approval.expiresAt()))
                .returning()
                .fetchSingle();
        return map(record);
    }

    @Override
    public Optional<ToolApproval> findById(UUID userId, UUID approvalId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(approvalId, "approvalId");
        return dsl.selectFrom(TOOL_APPROVALS)
                .where(TOOL_APPROVALS.USER_ID.eq(userId).and(TOOL_APPROVALS.ID.eq(approvalId)))
                .fetchOptional(JooqToolApprovalRepository::map);
    }

    @Override
    public List<ToolApproval> listByAssistant(
            UUID userId, UUID assistantId, ToolApprovalStatus statusFilter, int limit) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        int bounded = Math.max(1, Math.min(100, limit));
        Condition where = TOOL_APPROVALS.USER_ID.eq(userId)
                .and(TOOL_APPROVALS.ASSISTANT_ID.eq(assistantId));
        if (statusFilter != null) {
            where = where.and(TOOL_APPROVALS.STATUS.eq(JooqSupport.wire(statusFilter)));
        }
        return dsl.selectFrom(TOOL_APPROVALS)
                .where(where)
                .orderBy(TOOL_APPROVALS.CREATED_AT.desc())
                .limit(bounded)
                .fetch(JooqToolApprovalRepository::map);
    }

    @Override
    public Optional<ToolApproval> decide(
            UUID userId,
            UUID approvalId,
            ToolApprovalStatus decision,
            String note,
            Instant now) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(approvalId, "approvalId");
        DomainPreconditions.requireNonNull(decision, "decision");
        if (decision != ToolApprovalStatus.APPROVED && decision != ToolApprovalStatus.REJECTED) {
            throw new IllegalArgumentException("decision must be approved or rejected: " + decision);
        }
        OffsetDateTime ts = JooqSupport.toOffsetDateTime(now == null ? Instant.now() : now);
        return dsl.update(TOOL_APPROVALS)
                .set(TOOL_APPROVALS.STATUS, JooqSupport.wire(decision))
                .set(TOOL_APPROVALS.DECIDED_NOTE, note == null ? "" : note)
                .set(TOOL_APPROVALS.DECIDED_AT, ts)
                .where(TOOL_APPROVALS.USER_ID.eq(userId)
                        .and(TOOL_APPROVALS.ID.eq(approvalId))
                        .and(TOOL_APPROVALS.STATUS.eq(JooqSupport.wire(ToolApprovalStatus.PENDING)))
                        .and(TOOL_APPROVALS.EXPIRES_AT.gt(ts)))
                .returning()
                .fetchOptional(JooqToolApprovalRepository::map);
    }

    @Override
    public int expirePending(Instant now, int batchLimit) {
        DomainPreconditions.requireNonNull(now, "now");
        DomainPreconditions.requirePositive(batchLimit, "batchLimit");
        OffsetDateTime ts = JooqSupport.toOffsetDateTime(now);
        List<UUID> expiredIds = dsl.select(TOOL_APPROVALS.ID)
                .from(TOOL_APPROVALS)
                .where(TOOL_APPROVALS.STATUS.eq(JooqSupport.wire(ToolApprovalStatus.PENDING))
                        .and(TOOL_APPROVALS.EXPIRES_AT.le(ts)))
                .orderBy(TOOL_APPROVALS.EXPIRES_AT.asc())
                .limit(batchLimit)
                .fetch(r -> r.value1());
        if (expiredIds.isEmpty()) {
            return 0;
        }
        return dsl.update(TOOL_APPROVALS)
                .set(TOOL_APPROVALS.STATUS, JooqSupport.wire(ToolApprovalStatus.EXPIRED))
                .set(TOOL_APPROVALS.DECIDED_AT, ts)
                .where(TOOL_APPROVALS.ID.in(expiredIds)
                        .and(TOOL_APPROVALS.STATUS.eq(JooqSupport.wire(ToolApprovalStatus.PENDING))))
                .execute();
    }

    private static ToolApproval map(ToolApprovalsRecord r) {
        return new ToolApproval(
                r.getId(),
                r.getUserId(),
                r.getAssistantId(),
                r.getRunId(),
                r.getToolCallId(),
                r.getToolName(),
                r.getArgumentsJson() == null ? "{}" : r.getArgumentsJson().data(),
                r.getArgumentsSha256(),
                JooqSupport.wire(RiskLevel.class, r.getRiskLevel()),
                r.getUserSummary(),
                r.getReason(),
                JooqSupport.wire(ToolApprovalStatus.class, r.getStatus()),
                r.getDecidedNote(),
                JooqSupport.toInstant(r.getDecidedAt()),
                JooqSupport.toInstant(r.getExpiresAt()),
                JooqSupport.toInstant(r.getCreatedAt()));
    }
}
