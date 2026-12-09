CREATE DATABASE IF NOT EXISTS yuki;

CREATE TABLE IF NOT EXISTS yuki.llm_span_log
(
    span_id          UUID,
    occurred_at      DateTime64(3, 'UTC') CODEC(Delta, ZSTD(1)),
    user_id          UUID,
    assistant_id     UUID,
    root_run_id      UUID,
    run_id           UUID,
    parent_run_id    Nullable(UUID),
    agent_role       LowCardinality(String),
    step_no          UInt16,
    source           LowCardinality(String),
    provider_id      Nullable(UUID),
    model            LowCardinality(String),
    reasoning_effort LowCardinality(String),
    status_code      UInt16,
    outcome          LowCardinality(String),
    error_type       LowCardinality(Nullable(String)),
    ttft_ms          UInt32 CODEC(T64, ZSTD(1)),
    duration_ms      UInt32 CODEC(T64, ZSTD(1)),
    input_tokens     UInt64 CODEC(T64, ZSTD(1)),
    cached_tokens    UInt64 CODEC(T64, ZSTD(1)),
    output_tokens    UInt64 CODEC(T64, ZSTD(1)),
    reasoning_tokens UInt64 CODEC(T64, ZSTD(1)),
    cost_micros      Int64 CODEC(T64, ZSTD(1)),
    billable         UInt8 DEFAULT 1,
    archive_bucket   LowCardinality(Nullable(String)),
    archive_key      Nullable(String),
    archive_offset   UInt64 DEFAULT 0,
    archive_length   UInt32 DEFAULT 0
)
ENGINE = ReplacingMergeTree()
PARTITION BY toYYYYMM(occurred_at)
ORDER BY (user_id, occurred_at, span_id)
SETTINGS index_granularity = 8192;

CREATE TABLE IF NOT EXISTS yuki.usage_hourly
(
    user_id          UUID,
    assistant_id     UUID,
    bucket_hour      DateTime('UTC'),
    model            LowCardinality(String),
    agent_role       LowCardinality(String),
    source           LowCardinality(String),
    request_count    UInt64,
    input_tokens     UInt64,
    cached_tokens    UInt64,
    output_tokens    UInt64,
    reasoning_tokens UInt64,
    cost_micros      Int64
)
ENGINE = SummingMergeTree()
PARTITION BY toYYYYMM(bucket_hour)
ORDER BY (user_id, assistant_id, bucket_hour, model, agent_role, source)
SETTINGS index_granularity = 8192;

CREATE MATERIALIZED VIEW IF NOT EXISTS yuki.usage_hourly_mv
TO yuki.usage_hourly
AS SELECT
    user_id,
    assistant_id,
    toStartOfHour(occurred_at) AS bucket_hour,
    model,
    agent_role,
    source,
    toUInt64(1) AS request_count,
    input_tokens,
    cached_tokens,
    output_tokens,
    reasoning_tokens,
    cost_micros
FROM yuki.llm_span_log;

CREATE TABLE IF NOT EXISTS yuki.tool_call_log
(
    tool_call_id    UUID,
    occurred_at     DateTime64(3, 'UTC') CODEC(Delta, ZSTD(1)),
    user_id         UUID,
    assistant_id    UUID,
    root_run_id     UUID,
    run_id          UUID,
    agent_role      LowCardinality(String),
    tool_name       LowCardinality(String),
    is_ptc_child    UInt8 DEFAULT 0,
    status          LowCardinality(String),
    review_decision LowCardinality(String),
    avc_rule        LowCardinality(Nullable(String)),
    duration_ms     UInt32 CODEC(T64, ZSTD(1)),
    error_message   Nullable(String)
)
ENGINE = ReplacingMergeTree()
PARTITION BY toYYYYMM(occurred_at)
ORDER BY (user_id, tool_name, occurred_at, tool_call_id)
SETTINGS index_granularity = 8192;

CREATE TABLE IF NOT EXISTS yuki.audit_log
(
    event_id      UUID,
    occurred_at   DateTime64(3, 'UTC') CODEC(Delta, ZSTD(1)),
    user_id       Nullable(UUID),
    actor_type    LowCardinality(String),
    actor_id      String,
    category      LowCardinality(String),
    action        LowCardinality(String),
    severity      LowCardinality(String),
    outcome       LowCardinality(String),
    resource_type LowCardinality(String),
    resource_id   String,
    metadata_json String CODEC(ZSTD(1))
)
ENGINE = ReplacingMergeTree()
PARTITION BY toYYYYMM(occurred_at)
ORDER BY (category, occurred_at, event_id)
TTL toDateTime(occurred_at) + INTERVAL 90 DAY
SETTINGS index_granularity = 8192;
