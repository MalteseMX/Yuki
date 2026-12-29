package app.maltese.yuki.audit.clickhouse;

import app.maltese.yuki.domain.telemetry.AuditLogQuery;
import app.maltese.yuki.domain.telemetry.AuditLogRecord;
import app.maltese.yuki.domain.telemetry.LlmSpanRecord;
import app.maltese.yuki.domain.telemetry.PlatformOverviewMetrics;
import app.maltese.yuki.domain.telemetry.ToolCallLogRecord;
import com.clickhouse.client.api.Client;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

@Testcontainers
class ClickHouseAnalyticsIntegrationTest {

    @Container
    static final GenericContainer<?> CLICKHOUSE = new GenericContainer<>("clickhouse/clickhouse-server:25.8")
            .withExposedPorts(8123)
            .withEnv("CLICKHOUSE_DB", "yuki")
            .withEnv("CLICKHOUSE_USER", "yuki")
            .withEnv("CLICKHOUSE_PASSWORD", "yukipassword")
            .withEnv("CLICKHOUSE_DEFAULT_ACCESS_MANAGEMENT", "1")
            .waitingFor(Wait.forHttp("/ping").forPort(8123).forStatusCode(200)
                    .withStartupTimeout(Duration.ofSeconds(60)));

    private static Client client;
    private static ClickHouseTelemetryWriter writer;
    private static ClickHouseAnalyticsRepository analytics;

    @BeforeAll
    static void setupSchema() throws Exception {
        String endpoint = "http://" + CLICKHOUSE.getHost() + ":" + CLICKHOUSE.getMappedPort(8123);
        ClickHouseConfig cfg = new ClickHouseConfig(
                endpoint, "yuki", "yuki", "yukipassword",
                Duration.ofSeconds(5), Duration.ofSeconds(15));
        client = cfg.buildClient();

        Path initSql = Path.of("../../infra/clickhouse/init.sql").toAbsolutePath().normalize();
        String ddl = Files.readString(initSql);
        for (String stmt : ddl.split(";")) {
            String trimmed = stmt.trim();
            if (!trimmed.isEmpty()) {
                client.execute(trimmed).get(15, TimeUnit.SECONDS);
            }
        }

        ObjectMapper mapper = new ObjectMapper();
        writer = new ClickHouseTelemetryWriter(client, "yuki", mapper, false);
        analytics = new ClickHouseAnalyticsRepository(client, "yuki", mapper, false);
    }

    @AfterAll
    static void tearDown() {
        if (client != null) {
            client.close();
        }
    }

    @Test
    void writesBatchesPopulatesHourlyMvAndServesOverviewAndAuditSearch() throws Exception {
        assertThat(writer.ping()).isTrue();

        UUID userA = UUID.randomUUID();
        UUID assistant1 = UUID.randomUUID();
        UUID assistant2 = UUID.randomUUID();
        UUID run1 = UUID.randomUUID();
        UUID run2 = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        Instant base = Instant.parse("2026-12-16T10:00:00Z");

        LlmSpanRecord span1 = new LlmSpanRecord(
                UUID.randomUUID(), base.plusSeconds(10), userA, assistant1, run1, run1, null,
                "main", 1, "chat", providerId, "gpt-5", "medium", 200, "success", null,
                100, 800, 1000, 600, 200, 40, 5000, true,
                "yuki-data", "archives/llm/2026/12/16/b1.ndjson.gz", 0L, 128, null);
        LlmSpanRecord span2 = new LlmSpanRecord(
                UUID.randomUUID(), base.plusSeconds(20), userA, assistant1, run1, run2, run1,
                "subagent", 1, "subagent", providerId, "gpt-5-mini", "low", 200, "success", null,
                200, 1200, 1000, 200, 300, 10, 1500, true,
                "yuki-data", "archives/llm/2026/12/16/b1.ndjson.gz", 128L, 140, null);
        LlmSpanRecord span3 = new LlmSpanRecord(
                UUID.randomUUID(), base.plusSeconds(30), userA, assistant2, run2, run2, null,
                "main", 2, "chat", providerId, "gpt-5", "high", 502, "error", "upstream_502",
                500, 3000, 0, 0, 0, 0, 0, true,
                null, null, 0L, 0, null);

        writer.writeLlmSpans(List.of(span1, span2, span3));

        writer.writeToolCalls(List.of(
                new ToolCallLogRecord(
                        UUID.randomUUID(), base.plusSeconds(12), userA, assistant1, run1, run1,
                        "main", "web_search", false, "succeeded", "skipped", null, 420, null),
                new ToolCallLogRecord(
                        UUID.randomUUID(), base.plusSeconds(15), userA, assistant1, run1, run1,
                        "main", "delete_account", false, "blocked_by_reviewer", "deny",
                        "destructive_guard", 15, "denied by policy")
        ));

        UUID audit1Id = UUID.randomUUID();
        UUID audit2Id = UUID.randomUUID();
        writer.writeAuditLogs(List.of(
                new AuditLogRecord(
                        audit1Id, base.plusSeconds(16), userA, "agent", assistant1.toString(),
                        "tool_security", "tool.blocked", "high", "denied",
                        "tool_call", "delete_account", "{\"reason\":\"destructive_guard\"}"),
                new AuditLogRecord(
                        audit2Id, base.plusSeconds(40), null, "admin", "admin-1",
                        "risk_policy", "publish", "high", "success",
                        "risk_policy", "2", "{\"note\":\"tighten rules\"}")
        ));

        long queryStartNs = System.nanoTime();
        PlatformOverviewMetrics overview = analytics.queryOverview(
                base.minusSeconds(60), base.plusSeconds(300), userA);
        long queryMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - queryStartNs);

        assertThat(overview.analyticsSource()).isEqualTo("clickhouse");
        assertThat(overview.totalRequests()).isEqualTo(3L);
        assertThat(overview.failedRequests()).isEqualTo(1L);
        assertThat(overview.totalInputTokens()).isEqualTo(2000L);
        assertThat(overview.totalCachedTokens()).isEqualTo(800L);
        assertThat(overview.totalOutputTokens()).isEqualTo(500L);
        assertThat(overview.totalReasoningTokens()).isEqualTo(50L);
        assertThat(overview.promptCacheHitRate()).isCloseTo(0.4, within(0.001));
        assertThat(overview.totalCostMicros()).isEqualTo(6500L);
        assertThat(overview.ttft().p50Ms()).isEqualTo(200.0);
        assertThat(overview.ttft().p99Ms()).isGreaterThanOrEqualTo(200.0);
        assertThat(overview.totalToolCalls()).isEqualTo(2L);
        assertThat(overview.blockedToolCalls()).isEqualTo(1L);
        assertThat(overview.modelBreakdowns()).hasSize(2);
        assertThat(overview.modelBreakdowns().get(0).model()).isEqualTo("gpt-5");
        assertThat(overview.modelBreakdowns().get(0).costMicros()).isEqualTo(5000L);
        assertThat(overview.assistantBreakdowns()).hasSize(2);
        assertThat(overview.assistantBreakdowns().get(0).assistantId()).isEqualTo(assistant1);
        assertThat(overview.assistantBreakdowns().get(0).costMicros()).isEqualTo(6500L);
        assertThat(overview.timeSeries()).isNotEmpty();
        assertThat(overview.roleBreakdowns()).hasSize(2);
        assertThat(overview.toolBreakdowns()).hasSize(2);
        assertThat(overview.errorBreakdowns()).hasSize(1);
        assertThat(overview.errorBreakdowns().get(0).statusCode()).isEqualTo(502);
        assertThat(overview.errorBreakdowns().get(0).errorType()).isEqualTo("upstream_502");
        assertThat(overview.reviewFunnel().denied()).isEqualTo(1L);
        assertThat(overview.reviewFunnel().skipped()).isEqualTo(1L);
        assertThat(overview.reviewFunnel().topAvcRules()).hasSize(1);
        assertThat(overview.reviewFunnel().topAvcRules().get(0).rule()).isEqualTo("destructive_guard");
        assertThat(queryMs).isLessThan(2000L);

        // Verify deduplicating view yuki.usage_hourly aggregates accurately
        var viewRecords = client.queryAll(
                "SELECT sum(request_count) AS cnt, sum(cost_micros) AS cost FROM yuki.usage_hourly WHERE user_id = '"
                        + userA + "'");
        assertThat(viewRecords).hasSize(1);
        assertThat(viewRecords.get(0).getLong("cnt")).isEqualTo(3L);
        assertThat(viewRecords.get(0).getLong("cost")).isEqualTo(6500L);

        // Replay an existing span_id (Kafka at-least-once duplicate) and verify zero double-counting
        writer.writeLlmSpans(List.of(span1));

        PlatformOverviewMetrics overviewAfterReplay = analytics.queryOverview(
                base.minusSeconds(60), base.plusSeconds(300), userA);
        assertThat(overviewAfterReplay.totalRequests()).isEqualTo(3L);
        assertThat(overviewAfterReplay.totalCostMicros()).isEqualTo(6500L);

        var viewAfterReplay = client.queryAll(
                "SELECT sum(request_count) AS cnt, sum(cost_micros) AS cost FROM yuki.usage_hourly WHERE user_id = '"
                        + userA + "'");
        assertThat(viewAfterReplay).hasSize(1);
        assertThat(viewAfterReplay.get(0).getLong("cnt")).isEqualTo(3L);
        assertThat(viewAfterReplay.get(0).getLong("cost")).isEqualTo(6500L);

        // Verify multi-dimensional audit search
        List<AuditLogRecord> blocked = analytics.searchAuditLogs(new AuditLogQuery(
                userA, "tool_security", "tool.blocked", "high", "denied",
                "destructive_guard", base.minusSeconds(10), base.plusSeconds(120), 20, 0));
        assertThat(blocked).hasSize(1);
        assertThat(blocked.get(0).eventId()).isEqualTo(audit1Id);

        List<AuditLogRecord> policyEvents = analytics.searchAuditLogs(new AuditLogQuery(
                null, "risk_policy", null, null, null, "tighten", null, null, 20, 0));
        assertThat(policyEvents).hasSize(1);
        assertThat(policyEvents.get(0).eventId()).isEqualTo(audit2Id);
    }
}
