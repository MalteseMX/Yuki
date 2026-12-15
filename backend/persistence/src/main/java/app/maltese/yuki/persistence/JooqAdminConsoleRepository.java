package app.maltese.yuki.persistence;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.admin.AdminApprovalSummary;
import app.maltese.yuki.domain.admin.AdminConsoleRepository;
import app.maltese.yuki.domain.admin.AdminCreditAccountSummary;
import app.maltese.yuki.domain.admin.AdminOperationalStats;
import app.maltese.yuki.domain.admin.AdminRunSummary;
import app.maltese.yuki.domain.admin.AdminRunTrace;
import app.maltese.yuki.domain.admin.AdminToolCallSummary;
import app.maltese.yuki.domain.admin.AdminUserSummary;
import app.maltese.yuki.domain.admin.AdminWebhookSummary;
import app.maltese.yuki.domain.assistant.AssistantTemplate;
import app.maltese.yuki.domain.audit.RiskPolicy;
import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.persistence.jooq.tables.records.AssistantTemplatesRecord;
import app.maltese.yuki.persistence.jooq.tables.records.ModelPricesRecord;
import app.maltese.yuki.persistence.jooq.tables.records.ModelProvidersRecord;
import app.maltese.yuki.persistence.jooq.tables.records.RiskPoliciesRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.impl.DSL;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.AgentRuns.AGENT_RUNS;
import static app.maltese.yuki.persistence.jooq.tables.AssistantTemplates.ASSISTANT_TEMPLATES;
import static app.maltese.yuki.persistence.jooq.tables.AssistantWebhooks.ASSISTANT_WEBHOOKS;
import static app.maltese.yuki.persistence.jooq.tables.Assistants.ASSISTANTS;
import static app.maltese.yuki.persistence.jooq.tables.CreditAccounts.CREDIT_ACCOUNTS;
import static app.maltese.yuki.persistence.jooq.tables.ModelPrices.MODEL_PRICES;
import static app.maltese.yuki.persistence.jooq.tables.ModelProviders.MODEL_PROVIDERS;
import static app.maltese.yuki.persistence.jooq.tables.RiskPolicies.RISK_POLICIES;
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
    public List<AdminUserSummary> listUsers(String q, String status, int limit, int offset) {
        Field<Integer> assistantCountField = DSL.selectCount()
                .from(ASSISTANTS)
                .where(ASSISTANTS.USER_ID.eq(USER_ACCOUNTS.ID).and(ASSISTANTS.DELETED_AT.isNull()))
                .asField("assistant_count");

        List<Condition> conds = new ArrayList<>();
        conds.add(USER_ACCOUNTS.DELETED_AT.isNull());
        if (notBlank(status)) {
            conds.add(USER_ACCOUNTS.STATUS.eq(status.trim()));
        }
        if (notBlank(q)) {
            String pattern = "%" + q.trim() + "%";
            conds.add(USER_ACCOUNTS.EMAIL.likeIgnoreCase(pattern)
                    .or(USER_ACCOUNTS.USERNAME.likeIgnoreCase(pattern))
                    .or(USER_ACCOUNTS.DISPLAY_NAME.likeIgnoreCase(pattern)));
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
    public List<AdminCreditAccountSummary> listCreditAccounts(String q, String status, int limit, int offset) {
        List<Condition> conds = new ArrayList<>();
        conds.add(USER_ACCOUNTS.DELETED_AT.isNull());
        if (notBlank(status)) {
            conds.add(CREDIT_ACCOUNTS.STATUS.eq(status.trim()));
        }
        if (notBlank(q)) {
            String pattern = "%" + q.trim() + "%";
            conds.add(USER_ACCOUNTS.EMAIL.likeIgnoreCase(pattern)
                    .or(USER_ACCOUNTS.USERNAME.likeIgnoreCase(pattern))
                    .or(USER_ACCOUNTS.DISPLAY_NAME.likeIgnoreCase(pattern)));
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
    public List<AssistantTemplate> listAllTemplates() {
        return dsl.selectFrom(ASSISTANT_TEMPLATES)
                .orderBy(ASSISTANT_TEMPLATES.SORT_ORDER.asc(), ASSISTANT_TEMPLATES.CREATED_AT.asc())
                .fetch(JooqAdminConsoleRepository::mapTemplate);
    }

    @Override
    public AssistantTemplate createTemplate(
            String name,
            String avatarUrl,
            String bio,
            String systemPrompt,
            String defaultModelName,
            JsonObject defaultModelConfig,
            JsonObject defaultToolConfig,
            int sortOrder,
            boolean enabled) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        AssistantTemplatesRecord rec = dsl.insertInto(ASSISTANT_TEMPLATES)
                .set(ASSISTANT_TEMPLATES.ID, UuidV7.next())
                .set(ASSISTANT_TEMPLATES.NAME, DomainPreconditions.requireNonBlank(name, "name").trim())
                .set(ASSISTANT_TEMPLATES.AVATAR_URL, avatarUrl == null ? "" : avatarUrl.trim())
                .set(ASSISTANT_TEMPLATES.BIO, bio == null ? "" : bio.trim())
                .set(ASSISTANT_TEMPLATES.SYSTEM_PROMPT, systemPrompt == null ? "" : systemPrompt)
                .set(ASSISTANT_TEMPLATES.DEFAULT_MODEL_NAME,
                        defaultModelName == null ? "" : defaultModelName.trim())
                .set(ASSISTANT_TEMPLATES.DEFAULT_MODEL_CONFIG, JooqSupport.toJsonb(defaultModelConfig))
                .set(ASSISTANT_TEMPLATES.DEFAULT_TOOL_CONFIG, JooqSupport.toJsonb(defaultToolConfig))
                .set(ASSISTANT_TEMPLATES.SORT_ORDER, sortOrder)
                .set(ASSISTANT_TEMPLATES.ENABLED, enabled)
                .set(ASSISTANT_TEMPLATES.CREATED_AT, now)
                .set(ASSISTANT_TEMPLATES.UPDATED_AT, now)
                .returning()
                .fetchSingle();
        return mapTemplate(rec);
    }

    @Override
    public Optional<AssistantTemplate> updateTemplate(
            UUID templateId,
            String name,
            String avatarUrl,
            String bio,
            String systemPrompt,
            String defaultModelName,
            JsonObject defaultModelConfig,
            JsonObject defaultToolConfig,
            Integer sortOrder,
            Boolean enabled) {
        DomainPreconditions.requireNonNull(templateId, "templateId");
        var step = dsl.update(ASSISTANT_TEMPLATES)
                .set(ASSISTANT_TEMPLATES.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC));
        if (name != null && !name.isBlank()) {
            step = step.set(ASSISTANT_TEMPLATES.NAME, name.trim());
        }
        if (avatarUrl != null) {
            step = step.set(ASSISTANT_TEMPLATES.AVATAR_URL, avatarUrl.trim());
        }
        if (bio != null) {
            step = step.set(ASSISTANT_TEMPLATES.BIO, bio.trim());
        }
        if (systemPrompt != null) {
            step = step.set(ASSISTANT_TEMPLATES.SYSTEM_PROMPT, systemPrompt);
        }
        if (defaultModelName != null) {
            step = step.set(ASSISTANT_TEMPLATES.DEFAULT_MODEL_NAME, defaultModelName.trim());
        }
        if (defaultModelConfig != null) {
            step = step.set(ASSISTANT_TEMPLATES.DEFAULT_MODEL_CONFIG, JooqSupport.toJsonb(defaultModelConfig));
        }
        if (defaultToolConfig != null) {
            step = step.set(ASSISTANT_TEMPLATES.DEFAULT_TOOL_CONFIG, JooqSupport.toJsonb(defaultToolConfig));
        }
        if (sortOrder != null) {
            step = step.set(ASSISTANT_TEMPLATES.SORT_ORDER, sortOrder);
        }
        if (enabled != null) {
            step = step.set(ASSISTANT_TEMPLATES.ENABLED, enabled);
        }
        return step.where(ASSISTANT_TEMPLATES.ID.eq(templateId))
                .returning()
                .fetchOptional(JooqAdminConsoleRepository::mapTemplate);
    }

    @Override
    public boolean deleteTemplate(UUID templateId) {
        DomainPreconditions.requireNonNull(templateId, "templateId");
        return dsl.deleteFrom(ASSISTANT_TEMPLATES)
                .where(ASSISTANT_TEMPLATES.ID.eq(templateId))
                .execute() > 0;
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
            conds.add(TOOL_CALLS.TOOL_NAME.likeIgnoreCase("%" + toolName.trim() + "%"));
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
    public List<AdminWebhookSummary> listWebhooks(String q, int limit, int offset) {
        List<Condition> conds = new ArrayList<>();
        conds.add(ASSISTANT_WEBHOOKS.DELETED_AT.isNull());
        if (notBlank(q)) {
            String pattern = "%" + q.trim() + "%";
            conds.add(ASSISTANT_WEBHOOKS.NAME.likeIgnoreCase(pattern)
                    .or(ASSISTANTS.NAME.likeIgnoreCase(pattern))
                    .or(USER_ACCOUNTS.EMAIL.likeIgnoreCase(pattern))
                    .or(USER_ACCOUNTS.DISPLAY_NAME.likeIgnoreCase(pattern)));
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

    @Override
    public List<ModelPrice> listModelPrices(String modelName, int limit) {
        List<Condition> conds = new ArrayList<>();
        if (notBlank(modelName)) {
            conds.add(MODEL_PRICES.MODEL_NAME.likeIgnoreCase("%" + modelName.trim() + "%"));
        }
        return dsl.selectFrom(MODEL_PRICES)
                .where(conds)
                .orderBy(MODEL_PRICES.EFFECTIVE_FROM.desc(), MODEL_PRICES.CREATED_AT.desc())
                .limit(clampLimit(limit))
                .fetch(JooqAdminConsoleRepository::mapModelPrice);
    }

    @Override
    public Optional<ModelProvider> updateProvider(
            UUID providerId,
            String name,
            String baseUrl,
            String apiKeyEnc,
            String apiKeyHint,
            String keyVersion,
            boolean clearApiKey,
            Integer weight,
            Integer priority,
            Boolean enabled,
            Integer rpmLimit,
            Long tpmLimit,
            JsonObject extraConfig,
            Boolean isDefault) {
        DomainPreconditions.requireNonNull(providerId, "providerId");
        return dsl.transactionResult(cfg -> {
            DSLContext tx = cfg.dsl();
            String category = tx.select(MODEL_PROVIDERS.CATEGORY)
                    .from(MODEL_PROVIDERS)
                    .where(MODEL_PROVIDERS.ID.eq(providerId))
                    .fetchOne(MODEL_PROVIDERS.CATEGORY);
            if (category == null) {
                return Optional.empty();
            }
            if (Boolean.TRUE.equals(isDefault)) {
                tx.update(MODEL_PROVIDERS)
                        .set(MODEL_PROVIDERS.IS_DEFAULT, false)
                        .set(MODEL_PROVIDERS.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                        .where(MODEL_PROVIDERS.CATEGORY.eq(category)
                                .and(MODEL_PROVIDERS.IS_DEFAULT.isTrue())
                                .and(MODEL_PROVIDERS.ID.ne(providerId)))
                        .execute();
            }
            var step = tx.update(MODEL_PROVIDERS)
                    .set(MODEL_PROVIDERS.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC));
            if (notBlank(name)) {
                step = step.set(MODEL_PROVIDERS.NAME, name.trim());
            }
            if (notBlank(baseUrl)) {
                step = step.set(MODEL_PROVIDERS.BASE_URL, baseUrl.trim());
            }
            if (clearApiKey) {
                step = step.set(MODEL_PROVIDERS.API_KEY_ENC, "")
                        .set(MODEL_PROVIDERS.API_KEY_HINT, "");
            } else if (notBlank(apiKeyEnc)) {
                step = step.set(MODEL_PROVIDERS.API_KEY_ENC, apiKeyEnc);
                if (apiKeyHint != null) {
                    step = step.set(MODEL_PROVIDERS.API_KEY_HINT, apiKeyHint);
                }
                if (notBlank(keyVersion)) {
                    step = step.set(MODEL_PROVIDERS.KEY_VERSION, keyVersion);
                }
            }
            if (weight != null && weight > 0) {
                step = step.set(MODEL_PROVIDERS.WEIGHT, weight);
            }
            if (priority != null) {
                step = step.set(MODEL_PROVIDERS.PRIORITY, priority);
            }
            if (enabled != null) {
                step = step.set(MODEL_PROVIDERS.ENABLED, enabled);
            }
            if (rpmLimit != null && rpmLimit >= 0) {
                step = step.set(MODEL_PROVIDERS.RPM_LIMIT, rpmLimit);
            }
            if (tpmLimit != null && tpmLimit >= 0) {
                step = step.set(MODEL_PROVIDERS.TPM_LIMIT, tpmLimit);
            }
            if (extraConfig != null) {
                step = step.set(MODEL_PROVIDERS.EXTRA_CONFIG, org.jooq.JSONB.jsonb(extraConfig.raw()));
            }
            if (isDefault != null) {
                step = step.set(MODEL_PROVIDERS.IS_DEFAULT, isDefault);
            }
            return step.where(MODEL_PROVIDERS.ID.eq(providerId))
                    .returning()
                    .fetchOptional(JooqModelCatalogRepository::mapProvider);
        });
    }

    @Override
    public boolean deleteProvider(UUID providerId) {
        DomainPreconditions.requireNonNull(providerId, "providerId");
        return dsl.deleteFrom(MODEL_PROVIDERS)
                .where(MODEL_PROVIDERS.ID.eq(providerId))
                .execute() > 0;
    }

    @Override
    public List<RiskPolicy> listRiskPolicyHistory(int limit) {
        return dsl.selectFrom(RISK_POLICIES)
                .orderBy(RISK_POLICIES.VERSION.desc())
                .limit(clampLimit(limit))
                .fetch(JooqAdminConsoleRepository::mapRiskPolicy);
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

    private static AssistantTemplate mapTemplate(AssistantTemplatesRecord r) {
        return new AssistantTemplate(
                r.getId(),
                r.getName(),
                r.getAvatarUrl(),
                r.getBio(),
                r.getSystemPrompt(),
                r.getDefaultModelName(),
                JooqSupport.fromJsonb(r.getDefaultModelConfig(), JsonObject.EMPTY_OBJECT),
                JooqSupport.fromJsonb(r.getDefaultToolConfig(), JsonObject.EMPTY_OBJECT),
                r.getSortOrder(),
                Boolean.TRUE.equals(r.getEnabled()),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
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

    private static ModelPrice mapModelPrice(ModelPricesRecord r) {
        return new ModelPrice(
                r.getId(),
                r.getModelName(),
                r.getInputMicrosPer_1m(),
                r.getCachedInputMicrosPer_1m(),
                r.getOutputMicrosPer_1m(),
                JooqSupport.toInstant(r.getEffectiveFrom()),
                JooqSupport.toInstant(r.getCreatedAt()));
    }

    private static ModelProvider mapProvider(ModelProvidersRecord r) {
        return JooqModelCatalogRepository.mapProvider(r);
    }

    private static RiskPolicy mapRiskPolicy(RiskPoliciesRecord r) {
        return new RiskPolicy(
                r.getVersion(),
                Boolean.TRUE.equals(r.getActive()),
                r.getSpecJson() == null ? "{}" : r.getSpecJson().data(),
                r.getNote(),
                r.getCreatedBy(),
                JooqSupport.toInstant(r.getCreatedAt()));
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
