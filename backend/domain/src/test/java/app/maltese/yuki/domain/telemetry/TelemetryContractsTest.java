package app.maltese.yuki.domain.telemetry;

import app.maltese.yuki.domain.llm.LlmRequest;
import app.maltese.yuki.domain.shared.ReasoningEffort;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TelemetryContractsTest {

    @Test
    void llmSpanRecordNormalizesDefaultsAndStripsRawPayloadOnArchive() {
        UUID runId = UUID.randomUUID();
        LlmSpanRecord raw = new LlmSpanRecord(
                null, null, null, null, null, runId, null,
                null, 0, null, null, "gpt-5", null, 200,
                null, null, -5, -1, -10, -2, -3, -4, 1500, true,
                null, null, -1, -1, "{\"secret\":\"abc\"}");

        assertThat(raw.spanId()).isNotNull();
        assertThat(raw.rootRunId()).isEqualTo(runId);
        assertThat(raw.agentRole()).isEqualTo("main");
        assertThat(raw.ttftMs()).isZero();
        assertThat(raw.rawPayloadJson()).isNotBlank();

        LlmSpanRecord archived = raw.withArchive("yuki-data", "archives/llm/2026/12/16/b.ndjson.gz", 128L, 64);
        assertThat(archived.rawPayloadJson()).isNull();
        assertThat(archived.archiveBucket()).isEqualTo("yuki-data");
        assertThat(archived.archiveOffset()).isEqualTo(128L);
        assertThat(archived.archiveLength()).isEqualTo(64);
    }

    @Test
    void auditLogQueryAndOverviewMetricsClampBounds() {
        AuditLogQuery q = new AuditLogQuery(null, null, null, null, null, null, null, null, 9999, -10);
        assertThat(q.limit()).isEqualTo(500);
        assertThat(q.offset()).isZero();

        PlatformOverviewMetrics empty = PlatformOverviewMetrics.empty(
                Instant.parse("2026-12-16T00:00:00Z"),
                Instant.parse("2026-12-16T12:00:00Z"),
                "disabled");
        assertThat(empty.promptCacheHitRate()).isZero();
        assertThat(empty.analyticsSource()).isEqualTo("disabled");
    }

    @Test
    void llmRequestCompatConstructorPopulatesRootRunAndRole() {
        UUID runId = UUID.randomUUID();
        LlmRequest req = new LlmRequest(
                "gpt-5", "hi", List.of(), List.of(), 1024, ReasoningEffort.LOW,
                "k", true, UUID.randomUUID(), UUID.randomUUID(), runId, 1,
                "chat", true, "idem-1");
        assertThat(req.rootRunId()).isEqualTo(runId);
        assertThat(req.parentRunId()).isNull();
        assertThat(req.agentRole()).isEqualTo("main");
    }
}
