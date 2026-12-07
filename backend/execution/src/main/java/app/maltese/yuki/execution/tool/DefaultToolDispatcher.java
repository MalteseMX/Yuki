package app.maltese.yuki.execution.tool;

import app.maltese.yuki.domain.agent.RunEventPublisher;
import app.maltese.yuki.domain.agent.RunEventType;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.tool.NewToolCall;
import app.maltese.yuki.domain.tool.ReviewDecisionType;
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
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Central tool execution pipeline inside {@code execution}:
 * <ol>
 *   <li>Lookup handler in {@link ToolRegistry} and validate arguments against its JSON Schema.</li>
 *   <li>Persist initial {@code tool_calls} row ({@code status=running}).</li>
 *   <li>Run static AVC pre-gate ({@link ToolAvcEvaluator}); if {@code REQUIRE_REVIEW} or the tool
 *       is marked {@link ToolRisk#REVIEW_REQUIRED}, invoke {@link ToolReviewer} fail-closed.</li>
 *   <li>Execute handler, record duration/status/output into {@code tool_calls}, and return {@link ToolResult}.</li>
 * </ol>
 */
public final class DefaultToolDispatcher implements ToolDispatcher {

    private final ToolRegistry registry;
    private final ToolCallRepository toolCallRepository;
    private final ToolAvcEvaluator avcEvaluator;
    private final ToolReviewer reviewer;
    private final RunEventPublisher eventPublisher;
    private final JsonSchemaValidator schemaValidator;
    private final ObjectMapper mapper;

    public DefaultToolDispatcher(
            ToolRegistry registry,
            ToolCallRepository toolCallRepository,
            ToolAvcEvaluator avcEvaluator,
            ToolReviewer reviewer,
            RunEventPublisher eventPublisher,
            ObjectMapper mapper) {
        this.registry = DomainPreconditions.requireNonNull(registry, "registry");
        this.toolCallRepository = toolCallRepository;
        this.avcEvaluator = avcEvaluator;
        this.reviewer = reviewer;
        this.eventPublisher = eventPublisher == null ? RunEventPublisher.noop() : eventPublisher;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.schemaValidator = new JsonSchemaValidator(this.mapper);
    }

    @Override
    public List<ToolSpec> listAvailableTools(UUID userId, String agentRole) {
        return registry.listSpecs();
    }

    @Override
    public ToolResult execute(ToolExecContext context, String toolName, String argumentsJson, int callIndexInRun) {
        DomainPreconditions.requireNonNull(context, "context");
        String safeArgs = (argumentsJson == null || argumentsJson.isBlank()) ? "{}" : argumentsJson;
        long startMs = System.currentTimeMillis();

        Optional<ToolHandler> handlerOpt = registry.find(toolName);
        if (handlerOpt.isEmpty()) {
            return ToolResult.failed("Unknown tool: " + toolName);
        }
        ToolHandler handler = handlerOpt.get();
        ToolSpec spec = handler.spec();

        if (toolCallRepository != null) {
            toolCallRepository.create(new NewToolCall(
                    context.toolCallId(),
                    context.userId(),
                    context.conversationId(),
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
            completeRecord(context.toolCallId(), ToolCallStatus.FAILED, ReviewDecisionType.SKIPPED, "", msg, startMs);
            return ToolResult.failed(msg);
        }

        // 2. Static AVC gate
        boolean requireReview = spec.risk() == ToolRisk.REVIEW_REQUIRED;
        if (avcEvaluator != null) {
            ToolAvcEvaluator.Decision avc = avcEvaluator.evaluate(
                    context.userId().toString(), spec.name(), safeArgs, callIndexInRun);
            if (avc.action() == ToolAvcEvaluator.Action.DENY) {
                String reason = avc.reason() == null || avc.reason().isBlank()
                        ? "Blocked by risk policy rule: " + avc.rule()
                        : avc.reason();
                publishReviewed(context, spec.name(), ReviewDecisionType.DENY, reason);
                completeRecord(context.toolCallId(), ToolCallStatus.BLOCKED_BY_REVIEWER,
                        ReviewDecisionType.DENY, reason, reason, startMs);
                return ToolResult.failed("Blocked by policy: " + reason);
            }
            if (avc.action() == ToolAvcEvaluator.Action.REQUIRE_REVIEW) {
                requireReview = true;
            }
        }

        // 3. Dynamic fail-closed LLM Reviewer gate
        ReviewDecisionType reviewDecision = ReviewDecisionType.SKIPPED;
        String reviewReason = "";
        if (requireReview) {
            if (reviewer == null) {
                // Platform Invariant #8: fail-closed when review is required but reviewer is unavailable.
                String reason = "Tool requires safety review but no reviewer is configured";
                publishReviewed(context, spec.name(), ReviewDecisionType.DENY, reason);
                completeRecord(context.toolCallId(), ToolCallStatus.BLOCKED_BY_REVIEWER,
                        ReviewDecisionType.DENY, reason, reason, startMs);
                return ToolResult.failed("Blocked by reviewer: " + reason);
            }
            ToolReviewer.ReviewDecision decision;
            try {
                decision = reviewer.review(context, spec.name(), safeArgs);
            } catch (RuntimeException ex) {
                String reason = "Reviewer unavailable (fail-closed): " + ex.getMessage();
                publishReviewed(context, spec.name(), ReviewDecisionType.DENY, reason);
                completeRecord(context.toolCallId(), ToolCallStatus.BLOCKED_BY_REVIEWER,
                        ReviewDecisionType.DENY, reason, reason, startMs);
                return ToolResult.failed("Blocked by reviewer: " + reason);
            }
            if (decision == null || !decision.allow()) {
                String reason = decision == null || decision.reason() == null
                        ? "Denied by safety reviewer"
                        : decision.reason();
                publishReviewed(context, spec.name(), ReviewDecisionType.DENY, reason);
                completeRecord(context.toolCallId(), ToolCallStatus.BLOCKED_BY_REVIEWER,
                        ReviewDecisionType.DENY, reason, reason, startMs);
                return ToolResult.failed("Blocked by reviewer: " + reason);
            }
            reviewDecision = ReviewDecisionType.ALLOW;
            reviewReason = decision.reason() == null ? "" : decision.reason();
            publishReviewed(context, spec.name(), ReviewDecisionType.ALLOW, reviewReason);
        }

        // 4. Execute concrete handler
        ToolResult result;
        try {
            result = handler.execute(context, safeArgs);
        } catch (RuntimeException ex) {
            result = ToolResult.failed("Tool execution failed: " + ex.getMessage());
        }
        ToolCallStatus finalStatus = result.error() ? ToolCallStatus.FAILED : ToolCallStatus.SUCCEEDED;
        completeRecord(context.toolCallId(), finalStatus, reviewDecision, reviewReason, result.output(), startMs);
        return result;
    }

    private void completeRecord(
            UUID toolCallId,
            ToolCallStatus status,
            ReviewDecisionType reviewDecision,
            String reviewReason,
            String output,
            long startMs) {
        if (toolCallRepository == null) {
            return;
        }
        int durationMs = (int) Math.max(0L, System.currentTimeMillis() - startMs);
        toolCallRepository.complete(toolCallId, status, reviewDecision, reviewReason, output, durationMs);
    }

    private void publishReviewed(
            ToolExecContext context, String toolName, ReviewDecisionType decision, String reason) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("root_run_id", context.rootRunId().toString());
        data.put("run_id", context.runId().toString());
        data.put("tool_call_id", context.toolCallId().toString());
        data.put("tool_name", toolName);
        data.put("decision", decision.wireValue());
        data.put("reason", reason == null ? "" : reason);
        eventPublisher.publishRunEvent(context.rootRunId(), RunEventType.RUN_TOOL_REVIEWED, mapper.writeValueAsString(data));
    }
}
