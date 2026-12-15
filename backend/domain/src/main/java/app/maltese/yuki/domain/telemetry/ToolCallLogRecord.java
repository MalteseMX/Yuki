package app.maltese.yuki.domain.telemetry;

import app.maltese.yuki.common.id.UuidV7;
import java.time.Instant;
import java.util.UUID;

/**
 * Tool execution telemetry record persisted to ClickHouse {@code yuki.tool_call_log}.
 */
public record ToolCallLogRecord(
        UUID toolCallId,
        Instant occurredAt,
        UUID userId,
        UUID assistantId,
        UUID rootRunId,
        UUID runId,
        String agentRole,
        String toolName,
        boolean ptcChild,
        String status,
        String reviewDecision,
        String avcRule,
        long durationMs,
        String errorMessage
) {

    public ToolCallLogRecord {
        toolCallId = toolCallId == null ? UuidV7.next() : toolCallId;
        occurredAt = occurredAt == null ? Instant.now() : occurredAt;
        userId = userId == null ? LlmSpanRecord.ZERO_UUID : userId;
        assistantId = assistantId == null ? LlmSpanRecord.ZERO_UUID : assistantId;
        runId = runId == null ? LlmSpanRecord.ZERO_UUID : runId;
        rootRunId = rootRunId == null ? runId : rootRunId;
        agentRole = (agentRole == null || agentRole.isBlank()) ? "main" : agentRole;
        toolName = (toolName == null || toolName.isBlank()) ? "unknown" : toolName;
        status = (status == null || status.isBlank()) ? "succeeded" : status;
        reviewDecision = (reviewDecision == null || reviewDecision.isBlank()) ? "skipped" : reviewDecision;
        durationMs = Math.max(0L, durationMs);
    }
}
