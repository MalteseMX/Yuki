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
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * ClickHouse-backed implementation of {@link AnalyticsQueryRepository} using server-side
 * parameterized queries and {@code JSONEachRow} streaming responses.
 */
public final class ClickHouseAnalyticsRepository implements AnalyticsQueryRepository, AutoCloseable {

    private static final DateTimeFormatter CH_PARSE_UTC = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private static final DateTimeFormatter CH_PARSE_SEC = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final Client client;
    private final String database;
    private final ObjectMapper mapper;
    private final boolean ownsClient;

    public ClickHouseAnalyticsRepository(ClickHouseConfig config, ObjectMapper mapper) {
        this(config.buildClient(), config.database(), mapper, true);
    }

    public ClickHouseAnalyticsRepository(Client client, String database, ObjectMapper mapper, boolean ownsClient) {
        this.client = DomainPreconditions.requireNonNull(client, "client");
        this.database = (database == null || database.isBlank()) ? "yuki" : database.trim();
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.ownsClient = ownsClient;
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
        Duration window = Duration.between(effectiveFrom, effectiveTo);
        if (window.isZero() || window.isNegative()) {
            return PreviousPeriodSummary.ZERO;
        }
        Instant prevFrom = effectiveFrom.minus(window);
        Instant prevTo = effectiveFrom;

        Map<String, Object> prevParams = new LinkedHashMap<>();
        prevParams.put("from_ts", ClickHouseTelemetryWriter.formatUtc(prevFrom));
        prevParams.put("to_ts", ClickHouseTelemetryWriter.formatUtc(prevTo));
        String userFilter = "";
        if (userId != null) {
            prevParams.put("user_id", userId.toString());
            userFilter = " AND user_id = {user_id:UUID}";
        }

        String llmSql = """
                SELECT
                    count() AS total_requests,
                    countIf(outcome != 'success') AS failed_requests,
                    sum(input_tokens) AS total_input_tokens,
                    sum(cached_tokens) AS total_cached_tokens,
                    sum(cost_micros) AS total_cost_micros,
                    ifNull(quantileExact(0.95)(ttft_ms), 0) AS ttft_p95,
                    ifNull(quantileExact(0.95)(duration_ms), 0) AS dur_p95
                FROM %s.llm_span_log FINAL
                WHERE occurred_at >= {from_ts:DateTime64(3, 'UTC')}
                  AND occurred_at < {to_ts:DateTime64(3, 'UTC')}%s
                """.formatted(database, userFilter);

        long reqs = 0L;
        long failed = 0L;
        long inTok = 0L;
        long cachedTok = 0L;
        long cost = 0L;
        double ttftP95 = 0.0;
        double durP95 = 0.0;

        List<JsonNode> llmRows = queryJsonRows(llmSql, prevParams);
        if (!llmRows.isEmpty()) {
            JsonNode r = llmRows.get(0);
            reqs = longVal(r, "total_requests");
            failed = longVal(r, "failed_requests");
            inTok = longVal(r, "total_input_tokens");
            cachedTok = longVal(r, "total_cached_tokens");
            cost = longVal(r, "total_cost_micros");
            if (reqs > 0) {
                ttftP95 = doubleVal(r, "ttft_p95");
                durP95 = doubleVal(r, "dur_p95");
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

        long toolCalls = 0L;
        long blocked = 0L;
        List<JsonNode> toolRows = queryJsonRows(toolSql, prevParams);
        if (!toolRows.isEmpty()) {
            toolCalls = longVal(toolRows.get(0), "total_tool_calls");
            blocked = longVal(toolRows.get(0), "blocked_tool_calls");
        }

        double cacheRate = inTok > 0 ? (double) cachedTok / (double) inTok : 0.0;
        return new PreviousPeriodSummary(
                reqs, failed, inTok, cachedTok, cacheRate, cost, toolCalls, blocked, ttftP95, durP95);
    }

    private List<OverviewTimeSeriesPoint> queryTimeSeries(
            Instant from,
            Instant to,
            String userFilter,
            Map<String, Object> baseParams) {
        long hours = Math.max(1L, Duration.between(from, to).toHours());
        final String bucketExpr;
        final long stepSeconds;
        if (hours <= 48L) {
            bucketExpr = "toStartOfHour(occurred_at)";
            stepSeconds = 3600L;
        } else if (hours <= 14L * 24L) {
            bucketExpr = "toStartOfInterval(occurred_at, INTERVAL 4 HOUR)";
            stepSeconds = 4L * 3600L;
        } else {
            bucketExpr = "toStartOfDay(occurred_at)";
            stepSeconds = 24L * 3600L;
        }

        String llmSeriesSql = """
                SELECT
                    %s AS bucket,
                    count() AS request_count,
                    countIf(outcome != 'success') AS failed_requests,
                    sum(input_tokens) AS input_tokens,
                    sum(cached_tokens) AS cached_tokens,
                    sum(output_tokens) AS output_tokens,
                    sum(reasoning_tokens) AS reasoning_tokens,
                    sum(cost_micros) AS cost_micros,
                    ifNull(quantileExact(0.50)(ttft_ms), 0) AS ttft_p50,
                    ifNull(quantileExact(0.95)(ttft_ms), 0) AS ttft_p95,
                    ifNull(quantileExact(0.95)(duration_ms), 0) AS dur_p95
                FROM %s.llm_span_log FINAL
                WHERE occurred_at >= {from_ts:DateTime64(3, 'UTC')}
                  AND occurred_at < {to_ts:DateTime64(3, 'UTC')}%s
                GROUP BY bucket
                ORDER BY bucket ASC
                """.formatted(bucketExpr, database, userFilter);

        Map<Instant, JsonNode> llmByBucket = new HashMap<>();
        for (JsonNode r : queryJsonRows(llmSeriesSql, baseParams)) {
            Instant b = parseUtc(textVal(r, "bucket"));
            llmByBucket.put(b, r);
        }

        String toolSeriesSql = """
                SELECT
                    %s AS bucket,
                    count() AS tool_calls,
                    countIf(status = 'blocked_by_reviewer' OR review_decision = 'deny') AS blocked_tool_calls
                FROM %s.tool_call_log FINAL
                WHERE occurred_at >= {from_ts:DateTime64(3, 'UTC')}
                  AND occurred_at < {to_ts:DateTime64(3, 'UTC')}%s
                GROUP BY bucket
                ORDER BY bucket ASC
                """.formatted(bucketExpr, database, userFilter);

        Map<Instant, JsonNode> toolByBucket = new HashMap<>();
        for (JsonNode r : queryJsonRows(toolSeriesSql, baseParams)) {
            Instant b = parseUtc(textVal(r, "bucket"));
            toolByBucket.put(b, r);
        }

        // Emit a continuous bucket timeline so charts never misrepresent idle periods.
        Instant cursor = alignBucketStart(from, stepSeconds);
        List<OverviewTimeSeriesPoint> points = new ArrayList<>();
        int guard = 0;
        while (cursor.isBefore(to) && guard < 120) {
            JsonNode llm = llmByBucket.get(cursor);
            JsonNode tool = toolByBucket.get(cursor);
            long reqs = llm == null ? 0L : longVal(llm, "request_count");
            points.add(new OverviewTimeSeriesPoint(
                    cursor,
                    reqs,
                    llm == null ? 0L : longVal(llm, "failed_requests"),
                    llm == null ? 0L : longVal(llm, "input_tokens"),
                    llm == null ? 0L : longVal(llm, "cached_tokens"),
                    llm == null ? 0L : longVal(llm, "output_tokens"),
                    llm == null ? 0L : longVal(llm, "reasoning_tokens"),
                    llm == null ? 0L : longVal(llm, "cost_micros"),
                    reqs > 0 ? doubleVal(llm, "ttft_p50") : 0.0,
                    reqs > 0 ? doubleVal(llm, "ttft_p95") : 0.0,
                    reqs > 0 ? doubleVal(llm, "dur_p95") : 0.0,
                    tool == null ? 0L : longVal(tool, "tool_calls"),
                    tool == null ? 0L : longVal(tool, "blocked_tool_calls")));
            cursor = cursor.plusSeconds(stepSeconds);
            guard++;
        }
        return points;
    }

    private static Instant alignBucketStart(Instant ts, long stepSeconds) {
        if (stepSeconds >= 86400L) {
            return ts.truncatedTo(ChronoUnit.DAYS);
        }
        long epochSec = ts.getEpochSecond();
        long aligned = (epochSec / stepSeconds) * stepSeconds;
        return Instant.ofEpochSecond(aligned);
    }

    private List<RoleSourceBreakdown> queryRoleBreakdowns(String userFilter, Map<String, Object> baseParams) {
        String sql = """
                SELECT
                    agent_role,
                    source,
                    count() AS request_count,
                    sum(input_tokens) AS input_tokens,
                    sum(cached_tokens) AS cached_tokens,
                    sum(output_tokens) AS output_tokens,
                    sum(reasoning_tokens) AS reasoning_tokens,
                    sum(cost_micros) AS cost_micros
                FROM %s.llm_span_log FINAL
                WHERE occurred_at >= {from_ts:DateTime64(3, 'UTC')}
                  AND occurred_at < {to_ts:DateTime64(3, 'UTC')}%s
                GROUP BY agent_role, source
                ORDER BY cost_micros DESC, request_count DESC
                LIMIT 20
                """.formatted(database, userFilter);

        List<RoleSourceBreakdown> list = new ArrayList<>();
        for (JsonNode r : queryJsonRows(sql, baseParams)) {
            list.add(new RoleSourceBreakdown(
                    textVal(r, "agent_role"),
                    textVal(r, "source"),
                    longVal(r, "request_count"),
                    longVal(r, "input_tokens"),
                    longVal(r, "cached_tokens"),
                    longVal(r, "output_tokens"),
                    longVal(r, "reasoning_tokens"),
                    longVal(r, "cost_micros")));
        }
        return list;
    }

    private List<ToolUsageBreakdown> queryToolBreakdowns(String userFilter, Map<String, Object> baseParams) {
        String sql = """
                SELECT
                    tool_name,
                    count() AS call_count,
                    countIf(status = 'failed' OR status = 'error') AS failed_count,
                    countIf(status = 'blocked_by_reviewer' OR review_decision IN ('deny', 'denied', 'blocked', 'fail_closed')) AS blocked_count,
                    countIf(review_decision IN ('escalate_to_user', 'require_user_approval')) AS escalated_count,
                    ifNull(avg(duration_ms), 0) AS avg_duration_ms,
                    ifNull(quantileExact(0.95)(duration_ms), 0) AS p95_duration_ms
                FROM %s.tool_call_log FINAL
                WHERE occurred_at >= {from_ts:DateTime64(3, 'UTC')}
                  AND occurred_at < {to_ts:DateTime64(3, 'UTC')}%s
                GROUP BY tool_name
                ORDER BY call_count DESC, blocked_count DESC
                LIMIT 15
                """.formatted(database, userFilter);

        List<ToolUsageBreakdown> list = new ArrayList<>();
        for (JsonNode r : queryJsonRows(sql, baseParams)) {
            list.add(new ToolUsageBreakdown(
                    textVal(r, "tool_name"),
                    longVal(r, "call_count"),
                    longVal(r, "failed_count"),
                    longVal(r, "blocked_count"),
                    longVal(r, "escalated_count"),
                    doubleVal(r, "avg_duration_ms"),
                    doubleVal(r, "p95_duration_ms")));
        }
        return list;
    }

    private List<ErrorBreakdown> queryErrorBreakdowns(String userFilter, Map<String, Object> baseParams) {
        String sql = """
                SELECT
                    status_code,
                    ifNull(nullIf(error_type, ''), concat('http_', toString(status_code))) AS err_type,
                    count() AS cnt
                FROM %s.llm_span_log FINAL
                WHERE occurred_at >= {from_ts:DateTime64(3, 'UTC')}
                  AND occurred_at < {to_ts:DateTime64(3, 'UTC')}
                  AND outcome != 'success'%s
                GROUP BY status_code, err_type
                ORDER BY cnt DESC
                LIMIT 10
                """.formatted(database, userFilter);

        List<ErrorBreakdown> list = new ArrayList<>();
        for (JsonNode r : queryJsonRows(sql, baseParams)) {
            list.add(new ErrorBreakdown(
                    (int) longVal(r, "status_code"),
                    textVal(r, "err_type"),
                    longVal(r, "cnt")));
        }
        return list;
    }

    private ReviewFunnelSummary queryReviewFunnel(String userFilter, Map<String, Object> baseParams) {
        String funnelSql = """
                SELECT
                    countIf(lower(review_decision) IN ('allow', 'allowed', 'approved', 'auto_approved')) AS allowed_cnt,
                    countIf(lower(review_decision) IN ('deny', 'denied', 'blocked') OR status = 'blocked_by_reviewer') AS denied_cnt,
                    countIf(lower(review_decision) IN ('escalate_to_user', 'require_user_approval')) AS escalated_cnt,
                    countIf(lower(review_decision) = 'fail_closed') AS fail_closed_cnt,
                    countIf(lower(review_decision) IN ('', 'skipped', 'not_required')) AS skipped_cnt
                FROM %s.tool_call_log FINAL
                WHERE occurred_at >= {from_ts:DateTime64(3, 'UTC')}
                  AND occurred_at < {to_ts:DateTime64(3, 'UTC')}%s
                """.formatted(database, userFilter);

        long allowed = 0L;
        long denied = 0L;
        long escalated = 0L;
        long failClosed = 0L;
        long skipped = 0L;
        List<JsonNode> funnelRows = queryJsonRows(funnelSql, baseParams);
        if (!funnelRows.isEmpty()) {
            JsonNode r = funnelRows.get(0);
            allowed = longVal(r, "allowed_cnt");
            denied = longVal(r, "denied_cnt");
            escalated = longVal(r, "escalated_cnt");
            failClosed = longVal(r, "fail_closed_cnt");
            skipped = longVal(r, "skipped_cnt");
        }

        String ruleSql = """
                SELECT
                    avc_rule,
                    count() AS cnt
                FROM %s.tool_call_log FINAL
                WHERE occurred_at >= {from_ts:DateTime64(3, 'UTC')}
                  AND occurred_at < {to_ts:DateTime64(3, 'UTC')}
                  AND avc_rule IS NOT NULL
                  AND avc_rule != ''%s
                GROUP BY avc_rule
                ORDER BY cnt DESC
                LIMIT 8
                """.formatted(database, userFilter);

        List<ReviewFunnelSummary.AvcRuleHit> rules = new ArrayList<>();
        for (JsonNode r : queryJsonRows(ruleSql, baseParams)) {
            rules.add(new ReviewFunnelSummary.AvcRuleHit(textVal(r, "avc_rule"), longVal(r, "cnt")));
        }

        return new ReviewFunnelSummary(allowed, denied, escalated, failClosed, skipped, rules);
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

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static long longVal(JsonNode node, String field) {
        JsonNode v = node.get(field);
        if (v == null || v.isNull()) {
            return 0L;
        }
        if (v.isNumber()) {
            return v.asLong();
        }
        String text = v.asString();
        return text == null || text.isBlank() ? 0L : Long.parseLong(text);
    }

    private static double doubleVal(JsonNode node, String field) {
        JsonNode v = node.get(field);
        if (v == null || v.isNull()) {
            return 0.0;
        }
        if (v.isNumber()) {
            return v.asDouble();
        }
        String text = v.asString();
        if (text == null || text.isBlank() || "nan".equalsIgnoreCase(text)) {
            return 0.0;
        }
        return Double.parseDouble(text);
    }

    private static String textVal(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return (v == null || v.isNull()) ? "" : v.asString();
    }

    private static UUID uuidVal(JsonNode node, String field) {
        String text = textVal(node, field);
        return text.isBlank() ? null : UUID.fromString(text);
    }

    private static Instant parseUtc(String raw) {
        if (raw == null || raw.isBlank()) {
            return Instant.now();
        }
        try {
            return Instant.parse(raw);
        } catch (Exception ignored) {
            if (raw.length() == 10) {
                return LocalDateTime.parse(raw + " 00:00:00", CH_PARSE_SEC).toInstant(ZoneOffset.UTC);
            }
            if (raw.length() == 19) {
                return LocalDateTime.parse(raw, CH_PARSE_SEC).toInstant(ZoneOffset.UTC);
            }
            return LocalDateTime.parse(raw, CH_PARSE_UTC).toInstant(ZoneOffset.UTC);
        }
    }

    @Override
    public void close() {
        if (ownsClient) {
            client.close();
        }
    }
}
