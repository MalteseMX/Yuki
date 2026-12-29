package app.maltese.yuki.execution.tool;

import app.maltese.yuki.common.crypto.Hashing;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.agent.WsEventPublisher;
import app.maltese.yuki.domain.agent.WsEventType;
import app.maltese.yuki.domain.assistant.AssistantMessage;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.assistant.MessageRole;
import app.maltese.yuki.domain.assistant.MessageSenderType;
import app.maltese.yuki.domain.assistant.NewAssistantMessage;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.audit.NewAuditEvent;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.RawJson;
import app.maltese.yuki.domain.telemetry.AuditLogRecord;
import app.maltese.yuki.domain.telemetry.TelemetryPublisher;
import app.maltese.yuki.domain.telemetry.ToolCallLogRecord;
import app.maltese.yuki.domain.tool.NewToolApproval;
import app.maltese.yuki.domain.tool.NewToolCall;
import app.maltese.yuki.domain.tool.PendingApprovalInfo;
import app.maltese.yuki.domain.tool.ReviewDecisionType;
import app.maltese.yuki.domain.tool.RiskLevel;
import app.maltese.yuki.domain.tool.ToolApproval;
import app.maltese.yuki.domain.tool.ToolApprovalRepository;
import app.maltese.yuki.domain.tool.ToolApprovalStatus;
import app.maltese.yuki.domain.tool.ToolAvcEvaluator;
import app.maltese.yuki.domain.tool.ToolCallRepository;
import app.maltese.yuki.domain.tool.ToolCallStatus;
import app.maltese.yuki.domain.tool.ToolDispatcher;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolHandler;
import app.maltese.yuki.domain.tool.ToolRegistry;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.tool.ToolReviewer;
import app.maltese.yuki.domain.tool.ToolRisk;
import app.maltese.yuki.domain.tool.ToolSpec;
import app.maltese.yuki.execution.mcp.HttpMcpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Central tool execution pipeline inside {@code execution}:
 * <ol>
 *   <li>Lookup handler in {@link ToolRegistry} (or dynamic user MCP server) and validate arguments against JSON Schema.</li>
 *   <li>Enforce sub-agent allowlist boundaries when {@code depth > 0}.</li>
 *   <li>Verify pre-approved user approval token + frozen {@code arguments_sha256} when resuming from human approval.</li>
 *   <li>Run 3-tier safety pipeline: Static AVC ({@link ToolAvcEvaluator}) → Fail-Closed {@link ToolReviewer}
 *       → User-in-the-loop chat bubble approval ({@code tool_approvals}).</li>
 *   <li>Execute handler, record duration/status/output into {@code tool_calls}, and return {@link ToolResult}.</li>
 * </ol>
 */
public final class DefaultToolDispatcher implements ToolDispatcher {

    private static final Logger log = LoggerFactory.getLogger(DefaultToolDispatcher.class);

    private static final Duration DEFAULT_APPROVAL_TTL = Duration.ofMinutes(5);

    private final ToolRegistry registry;
    private final ToolCallRepository toolCallRepository;
    private final ToolAvcEvaluator avcEvaluator;
    private final ToolReviewer reviewer;
    private final ToolApprovalRepository approvalRepository;
    private final AssistantRepository assistantRepository;
    private final WsEventPublisher wsPublisher;
    private final AuditEventRepository auditRepository;
    private final HttpMcpClient mcpClient;
    private final ObjectMapper mapper;
    private final JsonSchemaValidator schemaValidator;
    private final TelemetryPublisher telemetryPublisher;
    private final Consumer<ToolCallLogRecord> toolObserver;

    public DefaultToolDispatcher(
            ToolRegistry registry,
            ToolCallRepository toolCallRepository,
            ToolAvcEvaluator avcEvaluator,
            ToolReviewer reviewer,
            ObjectMapper mapper) {
        this(registry, toolCallRepository, avcEvaluator, reviewer,
                null, null, null, null, null, mapper, null, null);
    }

    public DefaultToolDispatcher(
            ToolRegistry registry,
            ToolCallRepository toolCallRepository,
            ToolAvcEvaluator avcEvaluator,
            ToolReviewer reviewer,
            ToolApprovalRepository approvalRepository,
            AssistantRepository assistantRepository,
            WsEventPublisher wsPublisher,
            AuditEventRepository auditRepository,
            HttpMcpClient mcpClient,
            ObjectMapper mapper) {
        this(registry, toolCallRepository, avcEvaluator, reviewer,
                approvalRepository, assistantRepository, wsPublisher,
                auditRepository, mcpClient, mapper, null, null);
    }

    public DefaultToolDispatcher(
            ToolRegistry registry,
            ToolCallRepository toolCallRepository,
            ToolAvcEvaluator avcEvaluator,
            ToolReviewer reviewer,
            ToolApprovalRepository approvalRepository,
            AssistantRepository assistantRepository,
            WsEventPublisher wsPublisher,
            AuditEventRepository auditRepository,
            HttpMcpClient mcpClient,
            ObjectMapper mapper,
            TelemetryPublisher telemetryPublisher,
            Consumer<ToolCallLogRecord> toolObserver) {
        this.registry = DomainPreconditions.requireNonNull(registry, "registry");
        this.toolCallRepository = toolCallRepository;
        this.avcEvaluator = avcEvaluator;
        this.reviewer = reviewer;
        this.approvalRepository = approvalRepository;
        this.assistantRepository = assistantRepository;
        this.wsPublisher = wsPublisher == null ? WsEventPublisher.noop() : wsPublisher;
        this.auditRepository = auditRepository;
        this.mcpClient = mcpClient;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.schemaValidator = new JsonSchemaValidator(this.mapper);
        this.telemetryPublisher = telemetryPublisher == null ? TelemetryPublisher.noop() : telemetryPublisher;
        this.toolObserver = toolObserver;
    }

    @Override
    public List<ToolSpec> listAvailableTools(UUID userId, String agentRole) {
        List<ToolSpec> all = new ArrayList<>(registry.listSpecs());
        if (mcpClient != null && userId != null) {
            all.addAll(mcpClient.listUserToolSpecs(userId));
        }
        return List.copyOf(all);
    }

    @Override
    public ToolResult execute(ToolExecContext context, String toolName, String argumentsJson, int callIndexInRun) {
        DomainPreconditions.requireNonNull(context, "context");
        String safeArgs = (argumentsJson == null || argumentsJson.isBlank()) ? "{}" : argumentsJson;
        long startMs = System.currentTimeMillis();

        // Enforce sub-agent allowlist when provided
        if (context.isSubAgent() && context.hasToolAllowlist() && !context.allowedTools().contains(toolName)) {
            return ToolResult.failed("Tool '" + toolName + "' is outside the granted sub-agent tool allowlist");
        }

        Optional<ToolHandler> handlerOpt = registry.find(toolName);
        ToolSpec spec;
        ToolHandler handler = null;
        boolean isMcpTool = false;

        if (handlerOpt.isPresent()) {
            handler = handlerOpt.get();
            spec = handler.spec();
        } else if (mcpClient != null && toolName != null && toolName.startsWith(HttpMcpClient.TOOL_PREFIX)) {
            spec = mcpClient.listUserToolSpecs(context.userId()).stream()
                    .filter(s -> s.name().equals(toolName))
                    .findFirst()
                    .orElse(null);
            if (spec == null) {
                return ToolResult.failed("Unknown MCP tool: " + toolName);
            }
            isMcpTool = true;
        } else {
            return ToolResult.failed("Unknown tool: " + toolName);
        }

        if (toolCallRepository != null && context.approvedApprovalId() == null) {
            toolCallRepository.insertIfAbsent(new NewToolCall(
                    context.toolCallId(),
                    context.userId(),
                    context.assistantId(),
                    context.runId(),
                    context.epoch(),
                    context.stepNo(),
                    null,
                    null,
                    "",
                    spec.name(),
                    safeArgs));
        }

        // 1. Schema validation
        List<String> schemaErrors = schemaValidator.validate(spec.parametersSchema().raw(), safeArgs);
        if (!schemaErrors.isEmpty()) {
            String msg = "Invalid tool arguments: " + String.join("; ", schemaErrors);
            completeRecord(context, spec.name(), ToolCallStatus.FAILED, ReviewDecisionType.SKIPPED,
                    null, "", msg, msg, startMs);
            return ToolResult.failed(msg);
        }

        // 2. Resume path after explicit user approval: verify frozen arguments_sha256
        ReviewDecisionType reviewDecision = ReviewDecisionType.SKIPPED;
        String reviewReason = "";
        boolean preApprovedByUser = false;

        if (context.approvedApprovalId() != null) {
            if (approvalRepository == null) {
                return ToolResult.failed("Approval repository not configured for approved resumption");
            }
            Optional<ToolApproval> approvalOpt = approvalRepository.findById(
                    context.userId(), context.approvedApprovalId());
            if (approvalOpt.isEmpty()) {
                return ToolResult.failed("Tool approval record not found: " + context.approvedApprovalId());
            }
            ToolApproval approval = approvalOpt.get();
            String expectedSha = sha256Hex(safeArgs);
            if (approval.status() != ToolApprovalStatus.APPROVED
                    || !approval.toolName().equals(spec.name())
                    || !approval.argumentsSha256().equalsIgnoreCase(expectedSha)) {
                String msg = "Approval verification failed (status/tool/arguments_sha256 mismatch)";
                recordAudit(context, "tool_approval", "verify_mismatch", "critical", "denied", spec.name(), msg);
                completeRecord(context, spec.name(), ToolCallStatus.BLOCKED_BY_REVIEWER,
                        ReviewDecisionType.DENY, "approval_sha_mismatch", msg, msg, msg, startMs);
                return ToolResult.failed(msg);
            }
            preApprovedByUser = true;
            reviewDecision = ReviewDecisionType.ALLOW;
            reviewReason = "Approved by user (" + approval.id() + ")";
        }

        if (!preApprovedByUser) {
            // 3. Static AVC gate
            boolean requireReview = spec.risk() == ToolRisk.REVIEW_REQUIRED;
            if (avcEvaluator != null) {
                ToolAvcEvaluator.Decision avc = avcEvaluator.evaluate(
                        context.userId().toString(), spec.name(), safeArgs, callIndexInRun);
                if (avc.action() == ToolAvcEvaluator.Action.DENY) {
                    String reason = avc.reason() == null || avc.reason().isBlank()
                            ? "Blocked by risk policy rule: " + avc.rule()
                            : avc.reason();
                    recordAudit(context, "risk_avc", "deny", "high", "denied", spec.name(), reason);
                    completeRecord(context, spec.name(), ToolCallStatus.BLOCKED_BY_REVIEWER,
                            ReviewDecisionType.DENY, avc.rule(), reason, reason, reason, startMs);
                    return ToolResult.failed("Blocked by policy: " + reason);
                }
                if (avc.action() == ToolAvcEvaluator.Action.REQUIRE_USER_APPROVAL) {
                    String reason = avc.reason() == null || avc.reason().isBlank()
                            ? "Policy rule '" + avc.rule() + "' requires explicit user confirmation"
                            : avc.reason();
                    return escalateToUserApproval(
                            context, spec.name(), safeArgs, RiskLevel.HIGH,
                            "Confirm sensitive action '" + spec.name() + "'", reason, avc.rule(), startMs);
                }
                if (avc.action() == ToolAvcEvaluator.Action.REQUIRE_REVIEW) {
                    requireReview = true;
                }
            }

            // 4. Dynamic fail-closed LLM Reviewer gate
            if (requireReview) {
                if (reviewer == null) {
                    String reason = "Tool requires safety review but no reviewer is configured";
                    completeRecord(context, spec.name(), ToolCallStatus.BLOCKED_BY_REVIEWER,
                            ReviewDecisionType.DENY, null, reason, reason, reason, startMs);
                    return ToolResult.failed("Blocked by reviewer: " + reason);
                }
                ToolReviewer.ReviewDecision decision;
                try {
                    decision = reviewer.review(context, spec.name(), safeArgs);
                } catch (RuntimeException ex) {
                    String reason = "Reviewer unavailable (fail-closed): " + ex.getMessage();
                    recordAudit(context, "tool_reviewer", "fail_closed", "high", "denied", spec.name(), reason);
                    completeRecord(context, spec.name(), ToolCallStatus.BLOCKED_BY_REVIEWER,
                            ReviewDecisionType.DENY, null, reason, reason, reason, startMs);
                    return ToolResult.failed("Blocked by reviewer: " + reason);
                }
                if (decision == null) {
                    String reason = "Empty safety reviewer decision (fail-closed)";
                    completeRecord(context, spec.name(), ToolCallStatus.BLOCKED_BY_REVIEWER,
                            ReviewDecisionType.DENY, null, reason, reason, reason, startMs);
                    return ToolResult.failed("Blocked by reviewer: " + reason);
                }
                if (decision.escalateToUser()) {
                    String summary = decision.userSummary().isBlank()
                            ? "Allow sensitive tool '" + spec.name() + "' to execute?"
                            : decision.userSummary();
                    return escalateToUserApproval(
                            context, spec.name(), safeArgs, decision.riskLevel(),
                            summary, decision.reason(), null, startMs);
                }
                if (!decision.allow()) {
                    String reason = decision.reason().isBlank()
                            ? "Denied by safety reviewer"
                            : decision.reason();
                    recordAudit(context, "tool_reviewer", "deny", decision.riskLevel().wireValue(),
                            "denied", spec.name(), reason);
                    completeRecord(context, spec.name(), ToolCallStatus.BLOCKED_BY_REVIEWER,
                            ReviewDecisionType.DENY, null, reason, reason, reason, startMs);
                    return ToolResult.failed("Blocked by reviewer: " + reason);
                }
                reviewDecision = ReviewDecisionType.ALLOW;
                reviewReason = decision.reason();
            }
        }

        // 5. Execute concrete handler (or MCP tool)
        ToolResult result;
        try {
            result = isMcpTool
                    ? mcpClient.invokeQualifiedTool(context.userId(), spec.name(), safeArgs)
                    : handler.execute(context, safeArgs);
        } catch (RuntimeException ex) {
            result = ToolResult.failed("Tool execution failed: " + ex.getMessage());
        }
        ToolCallStatus finalStatus = result.error() ? ToolCallStatus.FAILED : ToolCallStatus.SUCCEEDED;
        completeRecord(context, spec.name(), finalStatus, reviewDecision, null, reviewReason,
                result.output(), result.error() ? result.output() : null, startMs);
        return result;
    }

    private ToolResult escalateToUserApproval(
            ToolExecContext context,
            String toolName,
            String safeArgs,
            RiskLevel riskLevel,
            String userSummary,
            String reason,
            String avcRule,
            long startMs) {
        if (context.isSubAgent()) {
            String msg = "Sub-agent cannot escalate directly to user approval; report back to main assistant.";
            completeRecord(context, toolName, ToolCallStatus.BLOCKED_BY_REVIEWER,
                    ReviewDecisionType.DENY, avcRule, msg, msg, msg, startMs);
            return ToolResult.failed(msg);
        }
        if (approvalRepository == null) {
            String msg = "Tool requires user approval (" + userSummary + ") but approval workflow is unavailable.";
            completeRecord(context, toolName, ToolCallStatus.BLOCKED_BY_REVIEWER,
                    ReviewDecisionType.DENY, avcRule, msg, msg, msg, startMs);
            return ToolResult.failed(msg);
        }

        String argsSha256 = sha256Hex(safeArgs);
        Instant expiresAt = Instant.now().plus(DEFAULT_APPROVAL_TTL);
        ToolApproval created = approvalRepository.create(new NewToolApproval(
                UuidV7.next(),
                context.userId(),
                context.assistantId(),
                context.runId(),
                context.toolCallId(),
                toolName,
                safeArgs,
                argsSha256,
                riskLevel,
                userSummary,
                reason,
                expiresAt));

        recordAudit(context, "tool_approval", "escalate_to_user", riskLevel.wireValue(),
                "success", toolName, reason);

        // Emit chat bubble with approval_request card + WS approval.requested event
        if (assistantRepository != null) {
            Map<String, Object> cardPart = new LinkedHashMap<>();
            cardPart.put("type", "approval_request");
            cardPart.put("approvalId", created.id().toString());
            cardPart.put("runId", context.runId().toString());
            cardPart.put("toolName", toolName);
            cardPart.put("riskLevel", riskLevel.wireValue());
            cardPart.put("userSummary", userSummary);
            cardPart.put("reason", reason);
            cardPart.put("status", ToolApprovalStatus.PENDING.wireValue());
            cardPart.put("expiresAt", expiresAt.toString());

            List<Map<String, Object>> parts = List.of(cardPart);
            AssistantMessage msg = assistantRepository.appendMessage(new NewAssistantMessage(
                    context.userId(),
                    context.assistantId(),
                    null,
                    MessageRole.ASSISTANT,
                    MessageSenderType.SYSTEM,
                    context.runId(),
                    null,
                    userSummary,
                    new RawJson(mapper.writeValueAsString(parts)),
                    null));

            Map<String, Object> msgData = new LinkedHashMap<>();
            msgData.put("id", msg.id().toString());
            msgData.put("assistantId", msg.assistantId().toString());
            msgData.put("seq", msg.seq());
            msgData.put("role", msg.role().wireValue());
            msgData.put("senderType", msg.senderType().wireValue());
            msgData.put("contentText", msg.contentText());
            msgData.put("parts", parts);
            msgData.put("createdAt", msg.createdAt().toString());
            wsPublisher.publishToUser(context.userId(), context.assistantId(),
                    WsEventType.MESSAGE_CREATED, mapper.writeValueAsString(msgData));
        }

        Map<String, Object> wsApproval = new LinkedHashMap<>();
        wsApproval.put("approvalId", created.id().toString());
        wsApproval.put("runId", context.runId().toString());
        wsApproval.put("toolName", toolName);
        wsApproval.put("riskLevel", riskLevel.wireValue());
        wsApproval.put("userSummary", userSummary);
        wsApproval.put("reason", reason);
        wsApproval.put("expiresAt", expiresAt.toString());
        wsPublisher.publishToUser(context.userId(), context.assistantId(),
                WsEventType.APPROVAL_REQUESTED, mapper.writeValueAsString(wsApproval));

        completeRecord(context, toolName, ToolCallStatus.RUNNING,
                ReviewDecisionType.ESCALATE_TO_USER, avcRule, reason, userSummary, null, startMs);

        return ToolResult.awaitingApproval(new PendingApprovalInfo(
                created.id(),
                context.toolCallId(),
                toolName,
                safeArgs,
                argsSha256,
                riskLevel,
                userSummary,
                reason,
                expiresAt));
    }

    private void recordAudit(
            ToolExecContext context,
            String category,
            String action,
            String severity,
            String outcome,
            String resourceId,
            String reason) {
        UUID eventId = UuidV7.next();
        String actorType = context.isSubAgent() ? "subagent" : "assistant";
        String actorId = context.assistantId().toString();
        String metaJson;
        try {
            Map<String, Object> meta = Map.of(
                    "assistantId", context.assistantId().toString(),
                    "runId", context.runId().toString(),
                    "toolCallId", context.toolCallId().toString(),
                    "reason", reason == null ? "" : reason);
            metaJson = mapper.writeValueAsString(meta);
        } catch (RuntimeException ex) {
            metaJson = "{}";
        }
        if (auditRepository != null) {
            try {
                auditRepository.record(new NewAuditEvent(
                        eventId,
                        context.userId(),
                        actorType,
                        actorId,
                        category,
                        action,
                        severity,
                        outcome,
                        "tool",
                        resourceId,
                        metaJson));
            } catch (RuntimeException ex) {
                log.warn("Failed to persist tool audit event action={}: {}", action, ex.getMessage());
            }
        }
        try {
            telemetryPublisher.publishAudit(new AuditLogRecord(
                    eventId,
                    Instant.now(),
                    context.userId(),
                    actorType,
                    actorId,
                    category,
                    action,
                    severity,
                    outcome,
                    "tool",
                    resourceId,
                    metaJson));
        } catch (RuntimeException ex) {
            log.warn("Failed to publish tool audit telemetry action={}: {}", action, ex.getMessage());
        }
    }

    private void completeRecord(
            ToolExecContext context,
            String toolName,
            ToolCallStatus status,
            ReviewDecisionType reviewDecision,
            String avcRule,
            String reviewReason,
            String outputContent,
            String errorMessage,
            long startMs) {
        int durationMs = (int) Math.max(0L, System.currentTimeMillis() - startMs);
        if (toolCallRepository != null) {
            toolCallRepository.complete(context.toolCallId(), status, reviewDecision, reviewReason, outputContent, durationMs);
        }
        ToolCallLogRecord telemetry = new ToolCallLogRecord(
                context.toolCallId(),
                Instant.now(),
                context.userId(),
                context.assistantId(),
                context.rootRunId(),
                context.runId(),
                context.isSubAgent() ? "subagent" : "main",
                toolName,
                false,
                status.wireValue(),
                reviewDecision.wireValue(),
                avcRule,
                durationMs,
                errorMessage);
        try {
            telemetryPublisher.publishToolCall(telemetry);
        } catch (RuntimeException ex) {
            log.warn("Failed to publish tool call telemetry tool={}: {}", toolName, ex.getMessage());
        }
        if (toolObserver != null) {
            try {
                toolObserver.accept(telemetry);
            } catch (RuntimeException ex) {
                log.warn("Tool observer threw on tool={}: {}", toolName, ex.getMessage());
            }
        }
    }

    public static String sha256Hex(String input) {
        return Hashing.sha256Hex(input);
    }
}
