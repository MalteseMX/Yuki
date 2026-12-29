package app.maltese.yuki.audit.clickhouse;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.telemetry.AuditLogRecord;
import app.maltese.yuki.domain.telemetry.LlmSpanRecord;
import app.maltese.yuki.domain.telemetry.TelemetryBatchSink;
import app.maltese.yuki.domain.telemetry.ToolCallLogRecord;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.insert.InsertResponse;
import com.clickhouse.data.ClickHouseFormat;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Official ClickHouse Java Client v2 batch writer targeting {@code llm_span_log},
 * {@code tool_call_log}, and {@code audit_log} via {@code JSONEachRow} streaming inserts.
 */
public final class ClickHouseTelemetryWriter implements TelemetryBatchSink, AutoCloseable {

    static final DateTimeFormatter CH_DATETIME64_UTC = DateTimeFormatter
            .ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
            .withZone(ZoneOffset.UTC);

    private final Client client;
    private final String database;
    private final ObjectMapper mapper;
    private final boolean ownsClient;

    public ClickHouseTelemetryWriter(ClickHouseConfig config, ObjectMapper mapper) {
        this(config.buildClient(), config.database(), mapper, true);
    }

    public ClickHouseTelemetryWriter(Client client, String database, ObjectMapper mapper, boolean ownsClient) {
        this.client = DomainPreconditions.requireNonNull(client, "client");
        this.database = (database == null || database.isBlank()) ? "yuki" : database.trim();
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.ownsClient = ownsClient;
    }

    public void writeLlmSpans(List<LlmSpanRecord> spans) {
        if (spans == null || spans.isEmpty()) {
            return;
        }
        StringBuilder ndjson = new StringBuilder(spans.size() * 256);
        for (LlmSpanRecord s : spans) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("span_id", s.spanId().toString());
            row.put("occurred_at", formatUtc(s.occurredAt()));
            row.put("user_id", s.userId().toString());
            row.put("assistant_id", s.assistantId().toString());
            row.put("root_run_id", s.rootRunId().toString());
            row.put("run_id", s.runId().toString());
            row.put("parent_run_id", s.parentRunId() == null ? null : s.parentRunId().toString());
            row.put("agent_role", s.agentRole());
            row.put("step_no", s.stepNo());
            row.put("source", s.source());
            row.put("provider_id", s.providerId() == null ? null : s.providerId().toString());
            row.put("model", s.model());
            row.put("reasoning_effort", s.reasoningEffort());
            row.put("status_code", s.statusCode());
            row.put("outcome", s.outcome());
            row.put("error_type", s.errorType());
            row.put("ttft_ms", s.ttftMs());
            row.put("duration_ms", s.durationMs());
            row.put("input_tokens", s.inputTokens());
            row.put("cached_tokens", s.cachedTokens());
            row.put("output_tokens", s.outputTokens());
            row.put("reasoning_tokens", s.reasoningTokens());
            row.put("cost_micros", s.costMicros());
            row.put("billable", s.billable() ? 1 : 0);
            row.put("archive_bucket", s.archiveBucket());
            row.put("archive_key", s.archiveKey());
            row.put("archive_offset", s.archiveOffset());
            row.put("archive_length", s.archiveLength());
            ndjson.append(mapper.writeValueAsString(row)).append('\n');
        }
        insertNdjson(database + ".llm_span_log", ndjson.toString());
    }

    public void writeToolCalls(List<ToolCallLogRecord> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        StringBuilder ndjson = new StringBuilder(records.size() * 200);
        for (ToolCallLogRecord r : records) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("tool_call_id", r.toolCallId().toString());
            row.put("occurred_at", formatUtc(r.occurredAt()));
            row.put("user_id", r.userId().toString());
            row.put("assistant_id", r.assistantId().toString());
            row.put("root_run_id", r.rootRunId().toString());
            row.put("run_id", r.runId().toString());
            row.put("agent_role", r.agentRole());
            row.put("tool_name", r.toolName());
            row.put("is_ptc_child", r.ptcChild() ? 1 : 0);
            row.put("status", r.status());
            row.put("review_decision", r.reviewDecision());
            row.put("avc_rule", r.avcRule());
            row.put("duration_ms", r.durationMs());
            row.put("error_message", r.errorMessage());
            ndjson.append(mapper.writeValueAsString(row)).append('\n');
        }
        insertNdjson(database + ".tool_call_log", ndjson.toString());
    }

    public void writeAuditLogs(List<AuditLogRecord> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        StringBuilder ndjson = new StringBuilder(records.size() * 220);
        for (AuditLogRecord r : records) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("event_id", r.eventId().toString());
            row.put("occurred_at", formatUtc(r.occurredAt()));
            row.put("user_id", r.userId() == null ? null : r.userId().toString());
            row.put("actor_type", r.actorType());
            row.put("actor_id", r.actorId());
            row.put("category", r.category());
            row.put("action", r.action());
            row.put("severity", r.severity());
            row.put("outcome", r.outcome());
            row.put("resource_type", r.resourceType());
            row.put("resource_id", r.resourceId());
            row.put("metadata_json", r.metadataJson());
            ndjson.append(mapper.writeValueAsString(row)).append('\n');
        }
        insertNdjson(database + ".audit_log", ndjson.toString());
    }

    public boolean ping() {
        return client.ping();
    }

    private void insertNdjson(String tableName, String ndjson) {
        byte[] bytes = ndjson.getBytes(StandardCharsets.UTF_8);
        try (InsertResponse response = client.insert(
                tableName,
                new ByteArrayInputStream(bytes),
                ClickHouseFormat.JSONEachRow).get(15, TimeUnit.SECONDS)) {
            if (response == null) {
                throw new IllegalStateException("ClickHouse insert returned null response for " + tableName);
            }
        } catch (Exception ex) {
            throw new IllegalStateException("ClickHouse batch insert failed for " + tableName, ex);
        }
    }

    static String formatUtc(Instant instant) {
        return CH_DATETIME64_UTC.format(instant == null ? Instant.now() : instant);
    }

    @Override
    public void close() {
        if (ownsClient) {
            client.close();
        }
    }
}
