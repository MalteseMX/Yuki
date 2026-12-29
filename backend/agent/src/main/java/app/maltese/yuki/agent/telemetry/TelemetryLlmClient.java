package app.maltese.yuki.agent.telemetry;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.billing.CreditService;
import app.maltese.yuki.agent.llm.LlmGatewayException;
import app.maltese.yuki.domain.llm.LlmClient;
import app.maltese.yuki.domain.llm.LlmRequest;
import app.maltese.yuki.domain.llm.LlmResponse;
import app.maltese.yuki.domain.llm.LlmStreamListener;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.TokenUsage;
import app.maltese.yuki.domain.telemetry.LlmSpanRecord;
import app.maltese.yuki.domain.telemetry.TelemetryPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * {@link LlmClient} decorator that captures TTFT, total latency, token usage, micro-USD cost,
 * outcome, and optional request/response snapshots, publishing {@link LlmSpanRecord} asynchronously
 * onto the telemetry pipeline without ever breaking the primary LLM call.
 */
public final class TelemetryLlmClient implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(TelemetryLlmClient.class);

    private final LlmClient delegate;
    private final TelemetryPublisher telemetryPublisher;
    private final CreditService creditService;
    private final ObjectMapper mapper;
    private final boolean captureRawPayloads;
    private final Consumer<LlmSpanRecord> spanObserver;
    private final Clock clock;

    public TelemetryLlmClient(
            LlmClient delegate,
            TelemetryPublisher telemetryPublisher,
            CreditService creditService,
            ObjectMapper mapper,
            boolean captureRawPayloads) {
        this(delegate, telemetryPublisher, creditService, mapper, captureRawPayloads, null, Clock.systemUTC());
    }

    public TelemetryLlmClient(
            LlmClient delegate,
            TelemetryPublisher telemetryPublisher,
            CreditService creditService,
            ObjectMapper mapper,
            boolean captureRawPayloads,
            Consumer<LlmSpanRecord> spanObserver,
            Clock clock) {
        this.delegate = DomainPreconditions.requireNonNull(delegate, "delegate");
        this.telemetryPublisher = telemetryPublisher == null ? TelemetryPublisher.noop() : telemetryPublisher;
        this.creditService = creditService;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.captureRawPayloads = captureRawPayloads;
        this.spanObserver = spanObserver;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Override
    public LlmResponse streamResponse(LlmRequest request, LlmStreamListener listener) {
        DomainPreconditions.requireNonNull(request, "request");
        long startNs = System.nanoTime();
        Instant occurredAt = clock.instant();

        try {
            LlmResponse response = delegate.streamResponse(request, listener);
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);
            long durationMs = response.durationMs() > 0 ? response.durationMs() : elapsedMs;
            TokenUsage usage = response.usage();
            long costMicros = computeCostMicros(request, usage);
            String rawPayload = captureRawPayloads ? serializeSnapshot(request, response, null) : null;

            LlmSpanRecord span = new LlmSpanRecord(
                    UuidV7.next(),
                    occurredAt,
                    request.userId(),
                    request.assistantId(),
                    request.rootRunId(),
                    request.runId(),
                    request.parentRunId(),
                    request.agentRole(),
                    request.stepNo(),
                    request.billingSource(),
                    null,
                    request.model(),
                    request.reasoningEffort().wireValue(),
                    200,
                    "success",
                    null,
                    response.ttftMs(),
                    durationMs,
                    usage.inputTokens(),
                    usage.cachedTokens(),
                    usage.outputTokens(),
                    usage.reasoningTokens(),
                    costMicros,
                    request.billable(),
                    null,
                    null,
                    0L,
                    0,
                    rawPayload);
            emitSafely(span);
            return response;
        } catch (RuntimeException ex) {
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);
            int statusCode = (ex instanceof LlmGatewayException g && g.statusCode() > 0)
                    ? g.statusCode()
                    : 500;
            String errorType = ex.getClass().getSimpleName();
            String rawPayload = captureRawPayloads ? serializeSnapshot(request, null, ex.getMessage()) : null;

            LlmSpanRecord span = new LlmSpanRecord(
                    UuidV7.next(),
                    occurredAt,
                    request.userId(),
                    request.assistantId(),
                    request.rootRunId(),
                    request.runId(),
                    request.parentRunId(),
                    request.agentRole(),
                    request.stepNo(),
                    request.billingSource(),
                    null,
                    request.model(),
                    request.reasoningEffort().wireValue(),
                    statusCode,
                    "error",
                    errorType,
                    0L,
                    elapsedMs,
                    0L,
                    0L,
                    0L,
                    0L,
                    0L,
                    request.billable(),
                    null,
                    null,
                    0L,
                    0,
                    rawPayload);
            emitSafely(span);
            throw ex;
        }
    }

    private long computeCostMicros(LlmRequest request, TokenUsage usage) {
        if (creditService == null || !request.billable() || usage == null) {
            return 0L;
        }
        try {
            return creditService.calculateActualCost(request.model(), usage).micros();
        } catch (RuntimeException ex) {
            log.debug("Skipping cost calculation for telemetry span (model={}): {}",
                    request.model(), ex.getMessage());
            return 0L;
        }
    }

    private String serializeSnapshot(LlmRequest request, LlmResponse response, String errorMessage) {
        try {
            Map<String, Object> snapshot = new LinkedHashMap<>();
            snapshot.put("model", request.model());
            snapshot.put("source", request.billingSource());
            snapshot.put("agentRole", request.agentRole());
            snapshot.put("instructions", request.instructions());
            snapshot.put("input", request.input());
            if (response != null) {
                snapshot.put("responseId", response.responseId());
                snapshot.put("outputItems", response.outputItems());
                snapshot.put("usage", response.usage());
            }
            if (errorMessage != null) {
                snapshot.put("error", errorMessage);
            }
            return mapper.writeValueAsString(snapshot);
        } catch (RuntimeException ex) {
            log.debug("Failed to serialize LLM telemetry snapshot: {}", ex.getMessage());
            return null;
        }
    }

    private void emitSafely(LlmSpanRecord span) {
        try {
            telemetryPublisher.publishLlmSpan(span);
        } catch (RuntimeException ex) {
            log.warn("Failed to publish LLM telemetry span {}: {}", span.spanId(), ex.getMessage());
        }
        if (spanObserver != null) {
            try {
                spanObserver.accept(span);
            } catch (RuntimeException ex) {
                log.debug("LLM span observer failed: {}", ex.getMessage());
            }
        }
    }
}
