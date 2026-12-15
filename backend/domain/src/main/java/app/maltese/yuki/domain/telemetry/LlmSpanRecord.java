package app.maltese.yuki.domain.telemetry;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

/**
 * High-frequency LLM call telemetry span persisted to ClickHouse {@code yuki.llm_span_log}.
 *
 * <p>{@code rawPayloadJson} is transient transport data carried over Kafka and stripped by the
 * ClickHouse sink after sanitizing and archiving to RustFS; the resulting archive pointer is
 * stored in {@code archiveBucket / archiveKey / archiveOffset / archiveLength}.
 */
public record LlmSpanRecord(
        UUID spanId,
        Instant occurredAt,
        UUID userId,
        UUID assistantId,
        UUID rootRunId,
        UUID runId,
        UUID parentRunId,
        String agentRole,
        int stepNo,
        String source,
        UUID providerId,
        String model,
        String reasoningEffort,
        int statusCode,
        String outcome,
        String errorType,
        long ttftMs,
        long durationMs,
        long inputTokens,
        long cachedTokens,
        long outputTokens,
        long reasoningTokens,
        long costMicros,
        boolean billable,
        String archiveBucket,
        String archiveKey,
        long archiveOffset,
        int archiveLength,
        String rawPayloadJson
) {

    public static final UUID ZERO_UUID = new UUID(0L, 0L);

    public LlmSpanRecord {
        spanId = spanId == null ? UuidV7.next() : spanId;
        occurredAt = occurredAt == null ? Instant.now() : occurredAt;
        userId = userId == null ? ZERO_UUID : userId;
        assistantId = assistantId == null ? ZERO_UUID : assistantId;
        runId = runId == null ? ZERO_UUID : runId;
        rootRunId = rootRunId == null ? runId : rootRunId;
        agentRole = (agentRole == null || agentRole.isBlank()) ? "main" : agentRole;
        DomainPreconditions.requireNonNegative(stepNo, "stepNo");
        source = (source == null || source.isBlank()) ? "chat" : source;
        model = (model == null || model.isBlank()) ? "unknown" : model;
        reasoningEffort = (reasoningEffort == null || reasoningEffort.isBlank()) ? "medium" : reasoningEffort;
        outcome = (outcome == null || outcome.isBlank()) ? "success" : outcome;
        ttftMs = Math.max(0L, ttftMs);
        durationMs = Math.max(0L, durationMs);
        inputTokens = Math.max(0L, inputTokens);
        cachedTokens = Math.max(0L, cachedTokens);
        outputTokens = Math.max(0L, outputTokens);
        reasoningTokens = Math.max(0L, reasoningTokens);
        archiveOffset = Math.max(0L, archiveOffset);
        archiveLength = Math.max(0, archiveLength);
    }

    public LlmSpanRecord withArchive(String bucket, String key, long offset, int length) {
        return new LlmSpanRecord(
                spanId, occurredAt, userId, assistantId, rootRunId, runId, parentRunId,
                agentRole, stepNo, source, providerId, model, reasoningEffort, statusCode,
                outcome, errorType, ttftMs, durationMs, inputTokens, cachedTokens,
                outputTokens, reasoningTokens, costMicros, billable,
                bucket, key, offset, length, null);
    }

    public LlmSpanRecord withoutRawPayload() {
        return new LlmSpanRecord(
                spanId, occurredAt, userId, assistantId, rootRunId, runId, parentRunId,
                agentRole, stepNo, source, providerId, model, reasoningEffort, statusCode,
                outcome, errorType, ttftMs, durationMs, inputTokens, cachedTokens,
                outputTokens, reasoningTokens, costMicros, billable,
                archiveBucket, archiveKey, archiveOffset, archiveLength, null);
    }
}
