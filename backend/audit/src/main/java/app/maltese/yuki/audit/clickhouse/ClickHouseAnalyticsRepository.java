package app.maltese.yuki.audit.clickhouse;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.telemetry.AnalyticsQueryRepository;
import app.maltese.yuki.domain.telemetry.AssistantCostBreakdown;
import app.maltese.yuki.domain.telemetry.AuditLogQuery;
import app.maltese.yuki.domain.telemetry.AuditLogRecord;
import app.maltese.yuki.domain.telemetry.ErrorBreakdown;
import app.maltese.yuki.domain.telemetry.LatencyPercentiles;
import app.maltese.yuki.domain.telemetry.ModelCostBreakdown;
import app.maltese.yuki.domain.telemetry.OverviewTimeSeriesPoint;
import app.maltese.yuki.domain.telemetry.PlatformOverviewMetrics;
import app.maltese.yuki.domain.telemetry.PreviousPeriodSummary;
import app.maltese.yuki.domain.telemetry.ReviewFunnelSummary;
import app.maltese.yuki.domain.telemetry.RoleSourceBreakdown;
import app.maltese.yuki.domain.telemetry.ToolUsageBreakdown;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.QueryResponse;
import com.clickhouse.client.api.query.QuerySettings;
import com.clickhouse.data.ClickHouseFormat;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static app.maltese.yuki.audit.clickhouse.ClickHouseOverviewQueries.doubleVal;
import static app.maltese.yuki.audit.clickhouse.ClickHouseOverviewQueries.longVal;
import static app.maltese.yuki.audit.clickhouse.ClickHouseOverviewQueries.notBlank;
import static app.maltese.yuki.audit.clickhouse.ClickHouseOverviewQueries.parseUtc;
import static app.maltese.yuki.audit.clickhouse.ClickHouseOverviewQueries.textVal;
import static app.maltese.yuki.audit.clickhouse.ClickHouseOverviewQueries.uuidVal;

/**
 * ClickHouse-backed implementation of {@link AnalyticsQueryRepository} using server-side
 * parameterized queries and {@code JSONEachRow} streaming responses.
 */
public final class ClickHouseAnalyticsRepository implements AnalyticsQueryRepository, AutoCloseable {

    private final Client client;
    private final String database;
    private final ObjectMapper mapper;
    private final boolean ownsClient;
    private final ClickHouseOverviewQueries overviewQueries;

    public ClickHouseAnalyticsRepository(ClickHouseConfig config, ObjectMapper mapper) {
        this(config.buildClient(), config.database(), mapper, true);
    }

    public ClickHouseAnalyticsRepository(Client client, String database, ObjectMapper mapper, boolean ownsClient) {
        this.client = DomainPreconditions.requireNonNull(client, "client");
        this.database = (database == null || database.isBlank()) ? "yuki" : database.trim();
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.ownsClient = ownsClient;
        this.overviewQueries = new ClickHouseOverviewQueries(this.database, this::queryJsonRows);
    }

    @Override
    public PlatformOverviewMetrics queryOverview(Instant from, Instant to, UUID userId) {
        Instant effectiveTo = to == null ? Instant.now() : to;
        Instant effectiveFrom = from == null ? effectiveTo.minusSeconds(24 * 3600L) : from;

        Map<String, Object> baseParams = new LinkedHashMap<>();
        baseParams.put("from_ts", ClickHouseTelemetryWriter.formatUtc(effectiveFrom));
        baseParams.put("to_ts", ClickHouseTelemetryWriter.formatUtc(effectiveTo));
        String userFilter = "";
        if (userId != null) {
            baseParams.put("user_id", userId.toString());
            userFilter = " AND user_id = {user_id:UUID}";
        }

        String summarySql = """
                SELECT
                    count() AS total_requests,
                    countIf(outcome != 'success') AS failed_requests,
                    sum(input_tokens) AS total_input_tokens,
                    sum(cached_tokens) AS total_cached_tokens,
                    sum(output_tokens) AS total_output_tokens,
                    sum(reasoning_tokens) AS total_reasoning_tokens,
                    sum(cost_micros) AS total_cost_micros,
                    ifNull(quantileExact(0.50)(ttft_ms), 0) AS ttft_p50,
                    ifNull(quantileExact(0.95)(ttft_ms), 0) AS ttft_p95,
                    ifNull(quantileExact(0.99)(ttft_ms), 0) AS ttft_p99,
                    ifNull(quantileExact(0.50)(duration_ms), 0) AS dur_p50,
                    ifNull(quantileExact(0.95)(duration_ms), 0) AS dur_p95,
                    ifNull(quantileExact(0.99)(duration_ms), 0) AS dur_p99
                FROM %s.llm_span_log FINAL
                WHERE occurred_at >= {from_ts:DateTime64(3, 'UTC')}
                  AND occurred_at < {to_ts:DateTime64(3, 'UTC')}%s
                """.formatted(database, userFilter);

        List<JsonNode> summaryRows = queryJsonRows(summarySql, baseParams);
        long totalRequests = 0L;
        long failedRequests = 0L;
        long totalInputTokens = 0L;
        long totalCachedTokens = 0L;
        long totalOutputTokens = 0L;
        long totalReasoningTokens = 0L;
        long totalCostMicros = 0L;
        LatencyPercentiles ttft = LatencyPercentiles.ZERO;
        LatencyPercentiles duration = LatencyPercentiles.ZERO;

        if (!summaryRows.isEmpty()) {
            JsonNode row = summaryRows.get(0);
            totalRequests = longVal(row, "total_requests");
            failedRequests = longVal(row, "failed_requests");
            totalInputTokens = longVal(row, "total_input_tokens");
            totalCachedTokens = longVal(row, "total_cached_tokens");
            totalOutputTokens = longVal(row, "total_output_tokens");
            totalReasoningTokens = longVal(row, "total_reasoning_tokens");
            totalCostMicros = longVal(row, "total_cost_micros");
            if (totalRequests > 0) {
                ttft = new LatencyPercentiles(
                        doubleVal(row, "ttft_p50"),
                        doubleVal(row, "ttft_p95"),
                        doubleVal(row, "ttft_p99"));
                duration = new LatencyPercentiles(
                        doubleVal(row, "dur_p50"),
                        doubleVal(row, "dur_p95"),
                        doubleVal(row, "dur_p99"));
            }
        }

        double cacheHitRate = totalInputTokens > 0
                ? (double) totalCachedTokens / (double) totalInputTokens
                : 0.0;

        String modelSql = """
                SELECT
                    model,
                    count() AS request_count,
                    countIf(outcome != 'success') AS failed_requests,
                    sum(input_tokens) AS input_tokens,
                    sum(cached_tokens) AS cached_tokens,
                    sum(output_tokens) AS output_tokens,
                    sum(reasoning_tokens) AS reasoning_tokens,
                    sum(cost_micros) AS cost_micros,
                    ifNull(avg(ttft_ms), 0) AS avg_ttft_ms,
                    ifNull(quantileExact(0.95)(duration_ms), 0) AS p95_duration_ms
                FROM %s.llm_span_log FINAL
                WHERE occurred_at >= {from_ts:DateTime64(3, 'UTC')}
                  AND occurred_at < {to_ts:DateTime64(3, 'UTC')}%s
                GROUP BY model
                ORDER BY cost_micros DESC, request_count DESC
                LIMIT 20
                """.formatted(database, userFilter);

        List<ModelCostBreakdown> modelBreakdowns = new ArrayList<>();
        for (JsonNode r : queryJsonRows(modelSql, baseParams)) {
            modelBreakdowns.add(new ModelCostBreakdown(
                    textVal(r, "model"),
                    longVal(r, "request_count"),
                    longVal(r, "failed_requests"),
                    longVal(r, "input_tokens"),
                    longVal(r, "cached_tokens"),
                    longVal(r, "output_tokens"),
                    longVal(r, "reasoning_tokens"),
                    longVal(r, "cost_micros"),
                    doubleVal(r, "avg_ttft_ms"),
                    doubleVal(r, "p95_duration_ms")));
        }

        String assistantSql = """
                SELECT
                    assistant_id,
                    count() AS request_count,
                    sum(input_tokens) AS input_tokens,
                    sum(cached_tokens) AS cached_tokens,
                    sum(output_tokens) AS output_tokens,
                    sum(cost_micros) AS cost_micros
                FROM %s.llm_span_log FINAL
                WHERE occurred_at >= {from_ts:DateTime64(3, 'UTC')}
                  AND occurred_at < {to_ts:DateTime64(3, 'UTC')}%s
                GROUP BY assistant_id
                ORDER BY cost_micros DESC, request_count DESC
                LIMIT 20
                """.formatted(database, userFilter);

        List<AssistantCostBreakdown> assistantBreakdowns = new ArrayList<>();
        for (JsonNode r : queryJsonRows(assistantSql, baseParams)) {
            UUID aid = uuidVal(r, "assistant_id");
            if (aid != null) {
                assistantBreakdowns.add(new AssistantCostBreakdown(
                        aid,
                        longVal(r, "request_count"),
                        longVal(r, "input_tokens"),
                        longVal(r, "cached_tokens"),
                        longVal(r, "output_tokens"),
                        longVal(r, "cost_micros")));
            }
        }

        String toolSql = """
                SELECT
                    count() AS total_tool_calls,
                    countIf(status = 'blocked_by_reviewer' OR review_decision = 'deny') AS blocked_tool_calls
                FROM %s.tool_call_log FINAL
                WHERE occurred_at >= {from_ts:DateTime64(3, 'UTC')}
                  AND occurred_at < {to_ts:DateTime64(3, 'UTC')}%s
                """.formatted(database, userFilter);

        long totalToolCalls = 0L;
        long blockedToolCalls = 0L;
        List<JsonNode> toolRows = queryJsonRows(toolSql, baseParams);
        if (!toolRows.isEmpty()) {
            totalToolCalls = longVal(toolRows.get(0), "total_tool_calls");
            blockedToolCalls = longVal(toolRows.get(0), "blocked_tool_calls");
        }

        PreviousPeriodSummary previous = queryPreviousPeriod(effectiveFrom, effectiveTo, userId);
        List<OverviewTimeSeriesPoint> timeSeries = queryTimeSeries(effectiveFrom, effectiveTo, userFilter, baseParams);
        List<RoleSourceBreakdown> roleBreakdowns = queryRoleBreakdowns(userFilter, baseParams);
        List<ToolUsageBreakdown> toolBreakdowns = queryToolBreakdowns(userFilter, baseParams);
        List<ErrorBreakdown> errorBreakdowns = queryErrorBreakdowns(userFilter, baseParams);
        ReviewFunnelSummary reviewFunnel = queryReviewFunnel(userFilter, baseParams);

        return new PlatformOverviewMetrics(
                effectiveFrom,
                effectiveTo,
                totalRequests,
                failedRequests,
                totalInputTokens,
                totalCachedTokens,
                totalOutputTokens,
                totalReasoningTokens,
                cacheHitRate,
                totalCostMicros,
                ttft,
                duration,
                totalToolCalls,
                blockedToolCalls,
                modelBreakdowns,
                assistantBreakdowns,
                "clickhouse",
                previous,
                timeSeries,
                roleBreakdowns,
                toolBreakdowns,
                errorBreakdowns,
                reviewFunnel);
    }

    private PreviousPeriodSummary queryPreviousPeriod(Instant effectiveFrom, Instant effectiveTo, UUID userId) {
        return overviewQueries.queryPreviousPeriod(effectiveFrom, effectiveTo, userId);
    }

    private List<OverviewTimeSeriesPoint> queryTimeSeries(
            Instant from,
            Instant to,
            String userFilter,
            Map<String, Object> baseParams) {
        return overviewQueries.queryTimeSeries(from, to, userFilter, baseParams);
    }

    private List<RoleSourceBreakdown> queryRoleBreakdowns(String userFilter, Map<String, Object> baseParams) {
        return overviewQueries.queryRoleBreakdowns(userFilter, baseParams);
    }

    private List<ToolUsageBreakdown> queryToolBreakdowns(String userFilter, Map<String, Object> baseParams) {
        return overviewQueries.queryToolBreakdowns(userFilter, baseParams);
    }

    private List<ErrorBreakdown> queryErrorBreakdowns(String userFilter, Map<String, Object> baseParams) {
        return overviewQueries.queryErrorBreakdowns(userFilter, baseParams);
    }

    private ReviewFunnelSummary queryReviewFunnel(String userFilter, Map<String, Object> baseParams) {
        return overviewQueries.queryReviewFunnel(userFilter, baseParams);
    }

    @Override
    public List<AuditLogRecord> searchAuditLogs(AuditLogQuery query) {
        AuditLogQuery q = query == null
                ? new AuditLogQuery(null, null, null, null, null, null, null, null, 50, 0)
                : query;

        StringBuilder sql = new StringBuilder("""
                SELECT
                    event_id,
                    occurred_at,
                    user_id,
                    actor_type,
                    actor_id,
                    category,
                    action,
                    severity,
                    outcome,
                    resource_type,
                    resource_id,
                    metadata_json
                FROM %s.audit_log FINAL
                WHERE 1 = 1
                """.formatted(database));

        Map<String, Object> params = new LinkedHashMap<>();
        if (q.userId() != null) {
            sql.append(" AND user_id = {user_id:UUID}");
            params.put("user_id", q.userId().toString());
        }
        if (notBlank(q.category())) {
            sql.append(" AND category = {category:String}");
            params.put("category", q.category().trim());
        }
        if (notBlank(q.action())) {
            sql.append(" AND action = {action:String}");
            params.put("action", q.action().trim());
        }
        if (notBlank(q.severity())) {
            sql.append(" AND severity = {severity:String}");
            params.put("severity", q.severity().trim());
        }
        if (notBlank(q.outcome())) {
            sql.append(" AND outcome = {outcome:String}");
            params.put("outcome", q.outcome().trim());
        }
        if (q.from() != null) {
            sql.append(" AND occurred_at >= {from_ts:DateTime64(3, 'UTC')}");
            params.put("from_ts", ClickHouseTelemetryWriter.formatUtc(q.from()));
        }
        if (q.to() != null) {
            sql.append(" AND occurred_at < {to_ts:DateTime64(3, 'UTC')}");
            params.put("to_ts", ClickHouseTelemetryWriter.formatUtc(q.to()));
        }
        if (notBlank(q.keyword())) {
            sql.append("""
                     AND (positionCaseInsensitive(metadata_json, {keyword:String}) > 0
                          OR positionCaseInsensitive(action, {keyword:String}) > 0
                          OR positionCaseInsensitive(resource_id, {keyword:String}) > 0
                          OR positionCaseInsensitive(actor_id, {keyword:String}) > 0)""");
            params.put("keyword", q.keyword().trim());
        }

        sql.append(" ORDER BY occurred_at DESC, event_id DESC LIMIT {lim:UInt32} OFFSET {off:UInt32}");
        params.put("lim", q.limit());
        params.put("off", q.offset());

        List<AuditLogRecord> results = new ArrayList<>();
        for (JsonNode r : queryJsonRows(sql.toString(), params)) {
            results.add(new AuditLogRecord(
                    uuidVal(r, "event_id"),
                    parseUtc(textVal(r, "occurred_at")),
                    uuidVal(r, "user_id"),
                    textVal(r, "actor_type"),
                    textVal(r, "actor_id"),
                    textVal(r, "category"),
                    textVal(r, "action"),
                    textVal(r, "severity"),
                    textVal(r, "outcome"),
                    textVal(r, "resource_type"),
                    textVal(r, "resource_id"),
                    textVal(r, "metadata_json")));
        }
        return List.copyOf(results);
    }

    private List<JsonNode> queryJsonRows(String sql, Map<String, Object> params) {
        QuerySettings settings = new QuerySettings()
                .setFormat(ClickHouseFormat.JSONEachRow);
        try (QueryResponse response = client.query(sql, params, settings).get(15, TimeUnit.SECONDS);
             BufferedReader reader = new BufferedReader(
                     new InputStreamReader(response.getInputStream(), StandardCharsets.UTF_8))) {
            List<JsonNode> rows = new ArrayList<>();
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isBlank()) {
                    rows.add(mapper.readTree(line));
                }
            }
            return rows;
        } catch (Exception ex) {
            throw new IllegalStateException("ClickHouse analytics query failed", ex);
        }
    }

    @Override
    public void close() {
        if (ownsClient) {
            client.close();
        }
    }
}
