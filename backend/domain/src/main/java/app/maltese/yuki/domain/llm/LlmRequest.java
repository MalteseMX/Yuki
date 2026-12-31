package app.maltese.yuki.domain.llm;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.RawJson;
import app.maltese.yuki.domain.shared.ReasoningEffort;
import app.maltese.yuki.domain.tool.ToolSpec;

import java.util.List;
import java.util.UUID;

/**
 * Stateless OpenAI Responses API request envelope.
 */
public record LlmRequest(
        String model,
        String instructions,
        List<LlmInputItem> input,
        List<ToolSpec> tools,
        int maxOutputTokens,
        ReasoningEffort reasoningEffort,
        String promptCacheKey,
        boolean parallelToolCalls,
        UUID userId,
        UUID assistantId,
        UUID runId,
        int stepNo,
        String billingSource,
        boolean billable,
        String idempotencyKey,
        UUID rootRunId,
        UUID parentRunId,
        String agentRole,
        RawJson modelMetadata
) {

    public LlmRequest(
            String model,
            String instructions,
            List<LlmInputItem> input,
            List<ToolSpec> tools,
            int maxOutputTokens,
            ReasoningEffort reasoningEffort,
            String promptCacheKey,
            boolean parallelToolCalls,
            UUID userId,
            UUID assistantId,
            UUID runId,
            int stepNo,
            String billingSource,
            boolean billable,
            String idempotencyKey) {
        this(model, instructions, input, tools, maxOutputTokens, reasoningEffort, promptCacheKey,
                parallelToolCalls, userId, assistantId, runId, stepNo, billingSource, billable,
                idempotencyKey, runId, null, "main", RawJson.EMPTY_OBJECT);
    }

    public LlmRequest(
            String model,
            String instructions,
            List<LlmInputItem> input,
            List<ToolSpec> tools,
            int maxOutputTokens,
            ReasoningEffort reasoningEffort,
            String promptCacheKey,
            boolean parallelToolCalls,
            UUID userId,
            UUID assistantId,
            UUID runId,
            int stepNo,
            String billingSource,
            boolean billable,
            String idempotencyKey,
            UUID rootRunId,
            UUID parentRunId,
            String agentRole) {
        this(model, instructions, input, tools, maxOutputTokens, reasoningEffort, promptCacheKey,
                parallelToolCalls, userId, assistantId, runId, stepNo, billingSource, billable,
                idempotencyKey, rootRunId, parentRunId, agentRole, RawJson.EMPTY_OBJECT);
    }

    public LlmRequest {
        DomainPreconditions.requireNonBlank(model, "model");
        instructions = instructions == null ? "" : instructions;
        input = input == null ? List.of() : List.copyOf(input);
        tools = tools == null ? List.of() : List.copyOf(tools);
        DomainPreconditions.requireNonNegative(maxOutputTokens, "maxOutputTokens");
        reasoningEffort = reasoningEffort == null ? ReasoningEffort.MEDIUM : reasoningEffort;
        promptCacheKey = promptCacheKey == null ? "" : promptCacheKey;
        billingSource = (billingSource == null || billingSource.isBlank()) ? "chat" : billingSource;
        idempotencyKey = (idempotencyKey == null || idempotencyKey.isBlank())
                ? UUID.randomUUID().toString()
                : idempotencyKey;
        rootRunId = rootRunId != null ? rootRunId : runId;
        agentRole = (agentRole == null || agentRole.isBlank()) ? "main" : agentRole;
        modelMetadata = modelMetadata == null ? RawJson.EMPTY_OBJECT : modelMetadata;
    }

    public LlmRequest withModelMetadata(RawJson metadata) {
        RawJson safe = metadata == null ? RawJson.EMPTY_OBJECT : metadata;
        if (safe.equals(this.modelMetadata)) {
            return this;
        }
        return new LlmRequest(
                model, instructions, input, tools, maxOutputTokens, reasoningEffort,
                promptCacheKey, parallelToolCalls, userId, assistantId, runId, stepNo,
                billingSource, billable, idempotencyKey, rootRunId, parentRunId, agentRole, safe);
    }
}
