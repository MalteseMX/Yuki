package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.admin.AdminApprovalSummary;
import app.maltese.yuki.domain.admin.AdminConsoleRepository;
import app.maltese.yuki.domain.admin.AdminCreditAccountSummary;
import app.maltese.yuki.domain.admin.AdminOperationalStats;
import app.maltese.yuki.domain.admin.AdminRunSummary;
import app.maltese.yuki.domain.admin.AdminRunTrace;
import app.maltese.yuki.domain.admin.AdminToolCallSummary;
import app.maltese.yuki.domain.admin.AdminUserSummary;
import app.maltese.yuki.domain.admin.AdminWebhookSummary;
import app.maltese.yuki.domain.admin.AssistantIdentity;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.impl.DSL;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.AgentRuns.AGENT_RUNS;
import static app.maltese.yuki.persistence.jooq.tables.AssistantWebhooks.ASSISTANT_WEBHOOKS;
import static app.maltese.yuki.persistence.jooq.tables.Assistants.ASSISTANTS;
import static app.maltese.yuki.persistence.jooq.tables.CreditAccounts.CREDIT_ACCOUNTS;
import static app.maltese.yuki.persistence.jooq.tables.ToolApprovals.TOOL_APPROVALS;
import static app.maltese.yuki.persistence.jooq.tables.ToolCalls.TOOL_CALLS;
import static app.maltese.yuki.persistence.jooq.tables.UserAccounts.USER_ACCOUNTS;
import static app.maltese.yuki.persistence.jooq.tables.UserSessions.USER_SESSIONS;

public final class JooqAdminConsoleRepository implements AdminConsoleRepository {

    private final DSLContext dsl;

    public JooqAdminConsoleRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public AdminOperationalStats loadOperationalStats() {
        long totalUsers = countLong(dsl.selectCount().from(USER_ACCOUNTS)
                .where(USER_ACCOUNTS.DELETED_AT.isNull()).fetchOne(0, Long.class));
        long activeUsers = countLong(dsl.selectCount().from(USER_ACCOUNTS)
                .where(USER_ACCOUNTS.DELETED_AT.isNull().and(USER_ACCOUNTS.STATUS.eq("active")))
                .fetchOne(0, Long.class));
        long suspendedUsers = Math.max(0L, totalUsers - activeUsers);

        long totalAssistants = countLong(dsl.selectCount().from(ASSISTANTS)
                .where(ASSISTANTS.DELETED_AT.isNull()).fetchOne(0, Long.class));

        BigDecimal balanceSum = dsl.select(DSL.coalesce(DSL.sum(CREDIT_ACCOUNTS.BALANCE_USD_MICROS), BigDecimal.ZERO))
                .from(CREDIT_ACCOUNTS)
                .fetchOne(0, BigDecimal.class);
        long totalCreditBalance = balanceSum == null ? 0L : balanceSum.longValue();

        long frozenCredits = countLong(dsl.selectCount().from(CREDIT_ACCOUNTS)
                .where(CREDIT_ACCOUNTS.STATUS.eq("frozen")).fetchOne(0, Long.class));

        long runningRuns = countLong(dsl.selectCount().from(AGENT_RUNS)
                .where(AGENT_RUNS.STATUS.eq("running")).fetchOne(0, Long.class));
        long forceStoppedRuns = countLong(dsl.selectCount().from(AGENT_RUNS)
                .where(AGENT_RUNS.STATUS.eq("force_stopped")).fetchOne(0, Long.class));
        long pendingApprovals = countLong(dsl.selectCount().from(TOOL_APPROVALS)
                .where(TOOL_APPROVALS.STATUS.eq("pending")).fetchOne(0, Long.class));

        return new AdminOperationalStats(
                totalUsers, activeUsers, suspendedUsers, totalAssistants,
                totalCreditBalance, frozenCredits, runningRuns, forceStoppedRuns, pendingApprovals);
    }

    @Override
    public Map<UUID, AssistantIdentity> resolveAssistantIdentities(Collection<UUID> assistantIds) {
        if (assistantIds == null || assistantIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, AssistantIdentity> resolved = new LinkedHashMap<>();
        dsl.select(
                        ASSISTANTS.ID,
                        ASSISTANTS.NAME,
                        ASSISTANTS.USER_ID,
                        USER_ACCOUNTS.DISPLAY_NAME,
                        USER_ACCOUNTS.EMAIL)
                .from(ASSISTANTS)
                .leftJoin(USER_ACCOUNTS).on(USER_ACCOUNTS.ID.eq(ASSISTANTS.USER_ID))
                .where(ASSISTANTS.ID.in(assistantIds))
                .fetch()
                .forEach(r -> {
                    UUID aid = r.get(ASSISTANTS.ID);
                    if (aid != null) {
                        resolved.put(aid, new AssistantIdentity(
                                aid,
                                r.get(ASSISTANTS.NAME),
                                r.get(ASSISTANTS.USER_ID),
                                r.get(USER_ACCOUNTS.DISPLAY_NAME),
                                r.get(USER_ACCOUNTS.EMAIL)));
                    }
                });
        return resolved;
    }

    @Override
    public List<AdminUserSummary> listUsers(String query, String status, int limit, int offset) {
        Field<Integer> assistantCountField = DSL.selectCount()
                .from(ASSISTANTS)
                .where(ASSISTANTS.USER_ID.eq(USER_ACCOUNTS.ID).and(ASSISTANTS.DELETED_AT.isNull()))
                .asField("assistant_count");

        List<Condition> conds = new ArrayList<>();
        conds.add(USER_ACCOUNTS.DELETED_AT.isNull());
        if (notBlank(status)) {
            conds.add(USER_ACCOUNTS.STATUS.eq(status.trim()));
        }
        if (notBlank(query)) {
            String pattern = JooqSupport.containsPattern(query);
            conds.add(USER_ACCOUNTS.EMAIL.likeIgnoreCase(pattern, '\\')
                    .or(USER_ACCOUNTS.USERNAME.likeIgnoreCase(pattern, '\\'))
                    .or(USER_ACCOUNTS.DISPLAY_NAME.likeIgnoreCase(pattern, '\\')));
        }

        return dsl.select(
                        USER_ACCOUNTS.ID,
                        USER_ACCOUNTS.EMAIL,
                        USER_ACCOUNTS.USERNAME,
                        USER_ACCOUNTS.DISPLAY_NAME,
                        USER_ACCOUNTS.STATUS,
                        USER_ACCOUNTS.TOTP_ENABLED,
                        assistantCountField,
                        DSL.coalesce(CREDIT_ACCOUNTS.BALANCE_USD_MICROS, 0L).as("balance_usd_micros"),
                        DSL.coalesce(CREDIT_ACCOUNTS.RESERVED_USD_MICROS, 0L).as("reserved_usd_micros"),
                        DSL.coalesce(CREDIT_ACCOUNTS.STATUS, "active").as("credit_status"),
                        USER_ACCOUNTS.CREATED_AT,
                        USER_ACCOUNTS.UPDATED_AT)
                .from(USER_ACCOUNTS)
                .leftJoin(CREDIT_ACCOUNTS).on(CREDIT_ACCOUNTS.USER_ID.eq(USER_ACCOUNTS.ID))
                .where(conds)
                .orderBy(USER_ACCOUNTS.CREATED_AT.desc())
                .limit(clampLimit(limit))
                .offset(Math.max(0, offset))
                .fetch(JooqAdminConsoleRepository::mapUserSummary);
    }

    @Override
    public Optional<AdminUserSummary> updateUser(UUID userId, String status, String displayName) {
        DomainPreconditions.requireNonNull(userId, "userId");
        return dsl.transactionResult(cfg -> {
            DSLContext tx = DSL.using(cfg);
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

            var update = tx.update(USER_ACCOUNTS).set(USER_ACCOUNTS.UPDATED_AT, now);
            if (notBlank(status)) {
                update = update.set(USER_ACCOUNTS.STATUS, status.trim());
            }
            if (displayName != null) {
                update = update.set(USER_ACCOUNTS.DISPLAY_NAME, displayName.trim());
            }
            int updated = update.where(USER_ACCOUNTS.ID.eq(userId).and(USER_ACCOUNTS.DELETED_AT.isNull())).execute();
            if (updated == 0) {
                return Optional.empty();
            }

            if ("suspended".equals(status == null ? "" : status.trim())) {
                tx.update(USER_SESSIONS)
                        .set(USER_SESSIONS.REVOKED_AT, now)
                        .where(USER_SESSIONS.USER_ID.eq(userId).and(USER_SESSIONS.REVOKED_AT.isNull()))
                        .execute();
            }

            Field<Integer> assistantCountField = DSL.selectCount()
                    .from(ASSISTANTS)
                    .where(ASSISTANTS.USER_ID.eq(USER_ACCOUNTS.ID).and(ASSISTANTS.DELETED_AT.isNull()))
                    .asField("assistant_count");

            return tx.select(
                            USER_ACCOUNTS.ID,
                            USER_ACCOUNTS.EMAIL,
                            USER_ACCOUNTS.USERNAME,
                            USER_ACCOUNTS.DISPLAY_NAME,
                            USER_ACCOUNTS.STATUS,
                            USER_ACCOUNTS.TOTP_ENABLED,
                            assistantCountField,
                            DSL.coalesce(CREDIT_ACCOUNTS.BALANCE_USD_MICROS, 0L).as("balance_usd_micros"),
                            DSL.coalesce(CREDIT_ACCOUNTS.RESERVED_USD_MICROS, 0L).as("reserved_usd_micros"),
                            DSL.coalesce(CREDIT_ACCOUNTS.STATUS, "active").as("credit_status"),
                            USER_ACCOUNTS.CREATED_AT,
                            USER_ACCOUNTS.UPDATED_AT)
                    .from(USER_ACCOUNTS)
                    .leftJoin(CREDIT_ACCOUNTS).on(CREDIT_ACCOUNTS.USER_ID.eq(USER_ACCOUNTS.ID))
                    .where(USER_ACCOUNTS.ID.eq(userId))
                    .fetchOptional(JooqAdminConsoleRepository::mapUserSummary);
        });
    }

    @Override
    public List<AdminCreditAccountSummary> listCreditAccounts(String query, String status, int limit, int offset) {
        List<Condition> conds = new ArrayList<>();
        conds.add(USER_ACCOUNTS.DELETED_AT.isNull());
        if (notBlank(status)) {
            conds.add(CREDIT_ACCOUNTS.STATUS.eq(status.trim()));
        }
        if (notBlank(query)) {
            String pattern = JooqSupport.containsPattern(query);
            conds.add(USER_ACCOUNTS.EMAIL.likeIgnoreCase(pattern, '\\')
                    .or(USER_ACCOUNTS.USERNAME.likeIgnoreCase(pattern, '\\'))
                    .or(USER_ACCOUNTS.DISPLAY_NAME.likeIgnoreCase(pattern, '\\')));
        }
        return dsl.select(
                        CREDIT_ACCOUNTS.USER_ID,
                        USER_ACCOUNTS.EMAIL,
                        USER_ACCOUNTS.USERNAME,
                        USER_ACCOUNTS.DISPLAY_NAME,
                        CREDIT_ACCOUNTS.BALANCE_USD_MICROS,
                        CREDIT_ACCOUNTS.RESERVED_USD_MICROS,
                        CREDIT_ACCOUNTS.STATUS,
                        CREDIT_ACCOUNTS.FROZEN_REASON,
                        CREDIT_ACCOUNTS.FROZEN_AT,
                        CREDIT_ACCOUNTS.UPDATED_AT)
                .from(CREDIT_ACCOUNTS)
                .join(USER_ACCOUNTS).on(USER_ACCOUNTS.ID.eq(CREDIT_ACCOUNTS.USER_ID))
                .where(conds)
                .orderBy(CREDIT_ACCOUNTS.UPDATED_AT.desc())
                .limit(clampLimit(limit))
                .offset(Math.max(0, offset))
                .fetch(JooqAdminConsoleRepository::mapCreditAccountSummary);
    }

    @Override
    public Optional<AdminCreditAccountSummary> updateCreditAccountStatus(
            UUID userId, String status, String frozenReason) {
        DomainPreconditions.requireNonNull(userId, "userId");
        String normStatus = DomainPreconditions.requireNonBlank(status, "status").trim();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        boolean freezing = "frozen".equals(normStatus);

        int updated = dsl.update(CREDIT_ACCOUNTS)
                .set(CREDIT_ACCOUNTS.STATUS, normStatus)
                .set(CREDIT_ACCOUNTS.FROZEN_REASON, freezing ? (frozenReason == null ? "" : frozenReason.trim()) : "")
                .set(CREDIT_ACCOUNTS.FROZEN_AT, freezing ? now : null)
                .set(CREDIT_ACCOUNTS.UPDATED_AT, now)
                .where(CREDIT_ACCOUNTS.USER_ID.eq(userId))
                .execute();
        if (updated == 0) {
            return Optional.empty();
        }
        return dsl.select(
                        CREDIT_ACCOUNTS.USER_ID,
                        USER_ACCOUNTS.EMAIL,
                        USER_ACCOUNTS.USERNAME,
                        USER_ACCOUNTS.DISPLAY_NAME,
                        CREDIT_ACCOUNTS.BALANCE_USD_MICROS,
                        CREDIT_ACCOUNTS.RESERVED_USD_MICROS,
                        CREDIT_ACCOUNTS.STATUS,
                        CREDIT_ACCOUNTS.FROZEN_REASON,
                        CREDIT_ACCOUNTS.FROZEN_AT,
                        CREDIT_ACCOUNTS.UPDATED_AT)
                .from(CREDIT_ACCOUNTS)
                .join(USER_ACCOUNTS).on(USER_ACCOUNTS.ID.eq(CREDIT_ACCOUNTS.USER_ID))
                .where(CREDIT_ACCOUNTS.USER_ID.eq(userId))
                .fetchOptional(JooqAdminConsoleRepository::mapCreditAccountSummary);
    }

    @Override
    public List<AdminRunSummary> listRuns(String status, Integer minSteps, int limit, int offset) {
        List<Condition> conds = new ArrayList<>();
        if (notBlank(status)) {
            conds.add(AGENT_RUNS.STATUS.eq(status.trim()));
        }
        if (minSteps != null && minSteps > 0) {
            conds.add(AGENT_RUNS.STEP_COUNT.ge(minSteps));
        }
        return selectRunSummaries()
                .where(conds)
                .orderBy(AGENT_RUNS.STARTED_AT.desc())
                .limit(clampLimit(limit))
                .offset(Math.max(0, offset))
                .fetch(JooqAdminConsoleRepository::mapRunSummary);
    }

    @Override
    public Optional<AdminRunTrace> getRunTrace(UUID runId) {
        DomainPreconditions.requireNonNull(runId, "runId");
        Optional<AdminRunSummary> runOpt = selectRunSummaries()
                .where(AGENT_RUNS.ID.eq(runId))
                .fetchOptional(JooqAdminConsoleRepository::mapRunSummary);
        if (runOpt.isEmpty()) {
            return Optional.empty();
        }
        List<AdminToolCallSummary> toolCalls = selectToolCallSummaries()
                .where(TOOL_CALLS.RUN_ID.eq(runId))
                .orderBy(TOOL_CALLS.STEP_NO.asc(), TOOL_CALLS.STARTED_AT.asc())
                .fetch(JooqAdminConsoleRepository::mapToolCallSummary);

        List<AdminRunSummary> childRuns = selectRunSummaries()
                .where(AGENT_RUNS.PARENT_RUN_ID.eq(runId))
                .orderBy(AGENT_RUNS.STARTED_AT.asc())
                .fetch(JooqAdminConsoleRepository::mapRunSummary);

        List<AdminApprovalSummary> approvals = selectApprovalSummaries()
                .where(TOOL_APPROVALS.RUN_ID.eq(runId))
                .orderBy(TOOL_APPROVALS.CREATED_AT.asc())
                .fetch(JooqAdminConsoleRepository::mapApprovalSummary);

        return Optional.of(new AdminRunTrace(runOpt.get(), toolCalls, childRuns, approvals));
    }

    @Override
    public List<AdminToolCallSummary> listToolCalls(
            String status, String reviewDecision, String toolName, int limit, int offset) {
        List<Condition> conds = new ArrayList<>();
        if (notBlank(status)) {
            conds.add(TOOL_CALLS.STATUS.eq(status.trim()));
        }
        if (notBlank(reviewDecision)) {
            conds.add(TOOL_CALLS.REVIEW_DECISION.eq(reviewDecision.trim()));
        }
        if (notBlank(toolName)) {
            conds.add(TOOL_CALLS.TOOL_NAME.likeIgnoreCase(JooqSupport.containsPattern(toolName), '\\'));
        }
        return selectToolCallSummaries()
                .where(conds)
                .orderBy(TOOL_CALLS.STARTED_AT.desc())
                .limit(clampLimit(limit))
                .offset(Math.max(0, offset))
                .fetch(JooqAdminConsoleRepository::mapToolCallSummary);
    }

    @Override
    public List<AdminApprovalSummary> listApprovals(String status, int limit, int offset) {
        List<Condition> conds = new ArrayList<>();
        if (notBlank(status)) {
            conds.add(TOOL_APPROVALS.STATUS.eq(status.trim()));
        }
        return selectApprovalSummaries()
                .where(conds)
                .orderBy(TOOL_APPROVALS.CREATED_AT.desc())
                .limit(clampLimit(limit))
                .offset(Math.max(0, offset))
                .fetch(JooqAdminConsoleRepository::mapApprovalSummary);
    }

    @Override
    public List<AdminWebhookSummary> listWebhooks(String query, int limit, int offset) {
        List<Condition> conds = new ArrayList<>();
        conds.add(ASSISTANT_WEBHOOKS.DELETED_AT.isNull());
        if (notBlank(query)) {
            String pattern = JooqSupport.containsPattern(query);
            conds.add(ASSISTANT_WEBHOOKS.NAME.likeIgnoreCase(pattern, '\\')
                    .or(ASSISTANTS.NAME.likeIgnoreCase(pattern, '\\'))
                    .or(USER_ACCOUNTS.EMAIL.likeIgnoreCase(pattern, '\\'))
                    .or(USER_ACCOUNTS.DISPLAY_NAME.likeIgnoreCase(pattern, '\\')));
        }
        return selectWebhookSummaries()
                .where(conds)
                .orderBy(ASSISTANT_WEBHOOKS.CREATED_AT.desc())
                .limit(clampLimit(limit))
                .offset(Math.max(0, offset))
                .fetch(JooqAdminConsoleRepository::mapWebhookSummary);
    }

    @Override
    public Optional<AdminWebhookSummary> updateWebhookAdminDisabled(UUID webhookId, boolean disabledByAdmin) {
        DomainPreconditions.requireNonNull(webhookId, "webhookId");
        int updated = dsl.update(ASSISTANT_WEBHOOKS)
                .set(ASSISTANT_WEBHOOKS.DISABLED_BY_ADMIN, disabledByAdmin)
                .set(ASSISTANT_WEBHOOKS.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                .where(ASSISTANT_WEBHOOKS.ID.eq(webhookId).and(ASSISTANT_WEBHOOKS.DELETED_AT.isNull()))
                .execute();
        if (updated == 0) {
            return Optional.empty();
        }
        return selectWebhookSummaries()
                .where(ASSISTANT_WEBHOOKS.ID.eq(webhookId))
                .fetchOptional(JooqAdminConsoleRepository::mapWebhookSummary);
    }

    private org.jooq.SelectOnConditionStep<? extends org.jooq.Record> selectRunSummaries() {
        return dsl.select(
                        AGENT_RUNS.ID,
                        AGENT_RUNS.USER_ID,
                        USER_ACCOUNTS.DISPLAY_NAME.as("user_display_name"),
                        USER_ACCOUNTS.EMAIL.as("user_email"),
                        AGENT_RUNS.ASSISTANT_ID,
                        ASSISTANTS.NAME.as("assistant_name"),
                        AGENT_RUNS.ROOT_RUN_ID,
                        AGENT_RUNS.PARENT_RUN_ID,
                        AGENT_RUNS.DEPTH,
                        AGENT_RUNS.AGENT_ROLE,
                        AGENT_RUNS.WORKFLOW_ID,
                        AGENT_RUNS.TRIGGER_TYPE,
                        AGENT_RUNS.STATUS,
                        AGENT_RUNS.STEP_COUNT,
                        AGENT_RUNS.INPUT_TOKENS,
                        AGENT_RUNS.CACHED_TOKENS,
                        AGENT_RUNS.OUTPUT_TOKENS,
                        AGENT_RUNS.REASONING_TOKENS,
                        AGENT_RUNS.ERROR_JSON,
                        AGENT_RUNS.STARTED_AT,
                        AGENT_RUNS.FINISHED_AT)
                .from(AGENT_RUNS)
                .join(USER_ACCOUNTS).on(USER_ACCOUNTS.ID.eq(AGENT_RUNS.USER_ID))
                .join(ASSISTANTS).on(ASSISTANTS.ID.eq(AGENT_RUNS.ASSISTANT_ID));
    }

    private org.jooq.SelectOnConditionStep<? extends org.jooq.Record> selectToolCallSummaries() {
        return dsl.select(
                        TOOL_CALLS.ID,
                        TOOL_CALLS.USER_ID,
                        USER_ACCOUNTS.DISPLAY_NAME.as("user_display_name"),
                        TOOL_CALLS.ASSISTANT_ID,
                        ASSISTANTS.NAME.as("assistant_name"),
                        TOOL_CALLS.RUN_ID,
                        TOOL_CALLS.EPOCH,
                        TOOL_CALLS.STEP_NO,
                        TOOL_CALLS.PARENT_TOOL_CALL_ID,
                        TOOL_CALLS.PROGRAM_CALL_INDEX,
                        TOOL_CALLS.TOOL_NAME,
                        TOOL_CALLS.ARGUMENTS_JSON,
                        TOOL_CALLS.STATUS,
                        TOOL_CALLS.REVIEW_DECISION,
                        TOOL_CALLS.REVIEW_REASON,
                        TOOL_CALLS.OUTPUT_CONTENT,
                        TOOL_CALLS.DURATION_MS,
                        TOOL_CALLS.STARTED_AT,
                        TOOL_CALLS.FINISHED_AT)
                .from(TOOL_CALLS)
                .join(USER_ACCOUNTS).on(USER_ACCOUNTS.ID.eq(TOOL_CALLS.USER_ID))
                .join(ASSISTANTS).on(ASSISTANTS.ID.eq(TOOL_CALLS.ASSISTANT_ID));
    }

    private org.jooq.SelectOnConditionStep<? extends org.jooq.Record> selectApprovalSummaries() {
        return dsl.select(
                        TOOL_APPROVALS.ID,
                        TOOL_APPROVALS.USER_ID,
                        USER_ACCOUNTS.DISPLAY_NAME.as("user_display_name"),
                        TOOL_APPROVALS.ASSISTANT_ID,
                        ASSISTANTS.NAME.as("assistant_name"),
                        TOOL_APPROVALS.RUN_ID,
                        TOOL_APPROVALS.TOOL_CALL_ID,
                        TOOL_APPROVALS.TOOL_NAME,
                        TOOL_APPROVALS.ARGUMENTS_JSON,
                        TOOL_APPROVALS.RISK_LEVEL,
                        TOOL_APPROVALS.USER_SUMMARY,
                        TOOL_APPROVALS.REASON,
                        TOOL_APPROVALS.STATUS,
                        TOOL_APPROVALS.DECIDED_NOTE,
                        TOOL_APPROVALS.DECIDED_AT,
                        TOOL_APPROVALS.EXPIRES_AT,
                        TOOL_APPROVALS.CREATED_AT)
                .from(TOOL_APPROVALS)
                .join(USER_ACCOUNTS).on(USER_ACCOUNTS.ID.eq(TOOL_APPROVALS.USER_ID))
                .join(ASSISTANTS).on(ASSISTANTS.ID.eq(TOOL_APPROVALS.ASSISTANT_ID));
    }

    private org.jooq.SelectOnConditionStep<? extends org.jooq.Record> selectWebhookSummaries() {
        return dsl.select(
                        ASSISTANT_WEBHOOKS.ID,
                        ASSISTANT_WEBHOOKS.USER_ID,
                        USER_ACCOUNTS.DISPLAY_NAME.as("user_display_name"),
                        USER_ACCOUNTS.EMAIL.as("user_email"),
                        ASSISTANT_WEBHOOKS.ASSISTANT_ID,
                        ASSISTANTS.NAME.as("assistant_name"),
                        ASSISTANT_WEBHOOKS.NAME,
                        ASSISTANT_WEBHOOKS.DESCRIPTION,
                        ASSISTANT_WEBHOOKS.TOKEN_PREFIX,
                        ASSISTANT_WEBHOOKS.ENABLED,
                        ASSISTANT_WEBHOOKS.DISABLED_BY_ADMIN,
                        ASSISTANT_WEBHOOKS.TRIGGER_COUNT,
                        ASSISTANT_WEBHOOKS.LAST_TRIGGERED_AT,
                        ASSISTANT_WEBHOOKS.LAST_STATUS,
                        ASSISTANT_WEBHOOKS.LAST_ERROR,
                        ASSISTANT_WEBHOOKS.CREATED_AT,
                        ASSISTANT_WEBHOOKS.UPDATED_AT)
                .from(ASSISTANT_WEBHOOKS)
                .join(USER_ACCOUNTS).on(USER_ACCOUNTS.ID.eq(ASSISTANT_WEBHOOKS.USER_ID))
                .join(ASSISTANTS).on(ASSISTANTS.ID.eq(ASSISTANT_WEBHOOKS.ASSISTANT_ID));
    }

    private static AdminUserSummary mapUserSummary(Record r) {
        long bal = r.get("balance_usd_micros", Long.class);
        long res = r.get("reserved_usd_micros", Long.class);
        Integer assistants = r.get("assistant_count", Integer.class);
        return new AdminUserSummary(
                r.get(USER_ACCOUNTS.ID),
                r.get(USER_ACCOUNTS.EMAIL),
                r.get(USER_ACCOUNTS.USERNAME),
                r.get(USER_ACCOUNTS.DISPLAY_NAME),
                r.get(USER_ACCOUNTS.STATUS),
                Boolean.TRUE.equals(r.get(USER_ACCOUNTS.TOTP_ENABLED)),
                assistants == null ? 0L : assistants.longValue(),
                bal,
                res,
                Math.max(0L, bal - res),
                r.get("credit_status", String.class),
                JooqSupport.toInstant(r.get(USER_ACCOUNTS.CREATED_AT)),
                JooqSupport.toInstant(r.get(USER_ACCOUNTS.UPDATED_AT)));
    }

    private static AdminCreditAccountSummary mapCreditAccountSummary(Record r) {
        long bal = r.get(CREDIT_ACCOUNTS.BALANCE_USD_MICROS);
        long res = r.get(CREDIT_ACCOUNTS.RESERVED_USD_MICROS);
        return new AdminCreditAccountSummary(
                r.get(CREDIT_ACCOUNTS.USER_ID),
                r.get(USER_ACCOUNTS.EMAIL),
                r.get(USER_ACCOUNTS.USERNAME),
                r.get(USER_ACCOUNTS.DISPLAY_NAME),
                bal,
                res,
                Math.max(0L, bal - res),
                r.get(CREDIT_ACCOUNTS.STATUS),
                r.get(CREDIT_ACCOUNTS.FROZEN_REASON),
                JooqSupport.toInstant(r.get(CREDIT_ACCOUNTS.FROZEN_AT)),
                JooqSupport.toInstant(r.get(CREDIT_ACCOUNTS.UPDATED_AT)));
    }

    private static AdminRunSummary mapRunSummary(Record r) {
        org.jooq.JSONB err = r.get(AGENT_RUNS.ERROR_JSON);
        return new AdminRunSummary(
                r.get(AGENT_RUNS.ID),
                r.get(AGENT_RUNS.USER_ID),
                r.get("user_display_name", String.class),
                r.get("user_email", String.class),
                r.get(AGENT_RUNS.ASSISTANT_ID),
                r.get("assistant_name", String.class),
                r.get(AGENT_RUNS.ROOT_RUN_ID),
                r.get(AGENT_RUNS.PARENT_RUN_ID),
                r.get(AGENT_RUNS.DEPTH),
                r.get(AGENT_RUNS.AGENT_ROLE),
                r.get(AGENT_RUNS.WORKFLOW_ID),
                r.get(AGENT_RUNS.TRIGGER_TYPE),
                r.get(AGENT_RUNS.STATUS),
                r.get(AGENT_RUNS.STEP_COUNT),
                r.get(AGENT_RUNS.INPUT_TOKENS),
                r.get(AGENT_RUNS.CACHED_TOKENS),
                r.get(AGENT_RUNS.OUTPUT_TOKENS),
                r.get(AGENT_RUNS.REASONING_TOKENS),
                err == null ? null : err.data(),
                JooqSupport.toInstant(r.get(AGENT_RUNS.STARTED_AT)),
                JooqSupport.toInstant(r.get(AGENT_RUNS.FINISHED_AT)));
    }

    private static AdminToolCallSummary mapToolCallSummary(Record r) {
        org.jooq.JSONB args = r.get(TOOL_CALLS.ARGUMENTS_JSON);
        return new AdminToolCallSummary(
                r.get(TOOL_CALLS.ID),
                r.get(TOOL_CALLS.USER_ID),
                r.get("user_display_name", String.class),
                r.get(TOOL_CALLS.ASSISTANT_ID),
                r.get("assistant_name", String.class),
                r.get(TOOL_CALLS.RUN_ID),
                r.get(TOOL_CALLS.EPOCH),
                r.get(TOOL_CALLS.STEP_NO),
                r.get(TOOL_CALLS.PARENT_TOOL_CALL_ID),
                r.get(TOOL_CALLS.PROGRAM_CALL_INDEX),
                r.get(TOOL_CALLS.TOOL_NAME),
                args == null ? "{}" : args.data(),
                r.get(TOOL_CALLS.STATUS),
                r.get(TOOL_CALLS.REVIEW_DECISION),
                r.get(TOOL_CALLS.REVIEW_REASON),
                r.get(TOOL_CALLS.OUTPUT_CONTENT),
                r.get(TOOL_CALLS.DURATION_MS),
                JooqSupport.toInstant(r.get(TOOL_CALLS.STARTED_AT)),
                JooqSupport.toInstant(r.get(TOOL_CALLS.FINISHED_AT)));
    }

    private static AdminApprovalSummary mapApprovalSummary(Record r) {
        org.jooq.JSONB args = r.get(TOOL_APPROVALS.ARGUMENTS_JSON);
        return new AdminApprovalSummary(
                r.get(TOOL_APPROVALS.ID),
                r.get(TOOL_APPROVALS.USER_ID),
                r.get("user_display_name", String.class),
                r.get(TOOL_APPROVALS.ASSISTANT_ID),
                r.get("assistant_name", String.class),
                r.get(TOOL_APPROVALS.RUN_ID),
                r.get(TOOL_APPROVALS.TOOL_CALL_ID),
                r.get(TOOL_APPROVALS.TOOL_NAME),
                args == null ? "{}" : args.data(),
                r.get(TOOL_APPROVALS.RISK_LEVEL),
                r.get(TOOL_APPROVALS.USER_SUMMARY),
                r.get(TOOL_APPROVALS.REASON),
                r.get(TOOL_APPROVALS.STATUS),
                r.get(TOOL_APPROVALS.DECIDED_NOTE),
                JooqSupport.toInstant(r.get(TOOL_APPROVALS.DECIDED_AT)),
                JooqSupport.toInstant(r.get(TOOL_APPROVALS.EXPIRES_AT)),
                JooqSupport.toInstant(r.get(TOOL_APPROVALS.CREATED_AT)));
    }

    private static AdminWebhookSummary mapWebhookSummary(Record r) {
        return new AdminWebhookSummary(
                r.get(ASSISTANT_WEBHOOKS.ID),
                r.get(ASSISTANT_WEBHOOKS.USER_ID),
                r.get("user_display_name", String.class),
                r.get("user_email", String.class),
                r.get(ASSISTANT_WEBHOOKS.ASSISTANT_ID),
                r.get("assistant_name", String.class),
                r.get(ASSISTANT_WEBHOOKS.NAME),
                r.get(ASSISTANT_WEBHOOKS.DESCRIPTION),
                r.get(ASSISTANT_WEBHOOKS.TOKEN_PREFIX),
                Boolean.TRUE.equals(r.get(ASSISTANT_WEBHOOKS.ENABLED)),
                Boolean.TRUE.equals(r.get(ASSISTANT_WEBHOOKS.DISABLED_BY_ADMIN)),
                r.get(ASSISTANT_WEBHOOKS.TRIGGER_COUNT),
                JooqSupport.toInstant(r.get(ASSISTANT_WEBHOOKS.LAST_TRIGGERED_AT)),
                r.get(ASSISTANT_WEBHOOKS.LAST_STATUS),
                r.get(ASSISTANT_WEBHOOKS.LAST_ERROR),
                JooqSupport.toInstant(r.get(ASSISTANT_WEBHOOKS.CREATED_AT)),
                JooqSupport.toInstant(r.get(ASSISTANT_WEBHOOKS.UPDATED_AT)));
    }

    private static long countLong(Long v) {
        return v == null ? 0L : v;
    }

    private static int clampLimit(int limit) {
        return Math.max(1, Math.min(limit <= 0 ? 50 : limit, 200));
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
