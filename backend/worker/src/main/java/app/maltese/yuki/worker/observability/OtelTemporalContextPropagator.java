package app.maltese.yuki.worker.observability;

import app.maltese.yuki.common.logging.LogFields;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.temporal.api.common.v1.Payload;
import io.temporal.common.context.ContextPropagator;
import io.temporal.common.converter.GlobalDataConverter;
import org.slf4j.MDC;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Temporal {@link ContextPropagator} carrying W3C {@code traceparent} and {@code trace_id}
 * across Kafka dispatch → {@code AssistantLoopWorkflow} → {@code SubAgentWorkflow} → Activities
 * and into gRPC sidecar calls.
 */
public final class OtelTemporalContextPropagator implements ContextPropagator {

    public static final String HEADER_TRACEPARENT = "traceparent";
    public static final String HEADER_TRACE_ID = "trace_id";

    private static final ThreadLocal<String> THREAD_TRACEPARENT = new ThreadLocal<>();

    public record PropagatedTrace(String traceId, String traceparent) {
    }

    private final Tracer tracer;

    public OtelTemporalContextPropagator(Tracer tracer) {
        this.tracer = tracer;
    }

    @Override
    public String getName() {
        return "yuki-w3c-trace";
    }

    @Override
    public Object getCurrentContext() {
        String traceId = resolveTraceId(tracer);
        String traceparent = resolveTraceparent(tracer, traceId);
        if (traceId == null && traceparent == null) {
            return null;
        }
        return new PropagatedTrace(traceId, traceparent);
    }

    @Override
    public Map<String, Payload> serializeContext(Object context) {
        if (!(context instanceof PropagatedTrace trace)) {
            return Map.of();
        }
        Map<String, Payload> headers = new LinkedHashMap<>();
        if (trace.traceparent() != null && !trace.traceparent().isBlank()) {
            GlobalDataConverter.get().toPayload(trace.traceparent())
                    .ifPresent(p -> headers.put(HEADER_TRACEPARENT, p));
        }
        if (trace.traceId() != null && !trace.traceId().isBlank()) {
            GlobalDataConverter.get().toPayload(trace.traceId())
                    .ifPresent(p -> headers.put(HEADER_TRACE_ID, p));
        }
        return headers;
    }

    @Override
    public Object deserializeContext(Map<String, Payload> header) {
        if (header == null || header.isEmpty()) {
            return null;
        }
        String traceparent = header.containsKey(HEADER_TRACEPARENT)
                ? GlobalDataConverter.get().fromPayload(header.get(HEADER_TRACEPARENT), String.class, String.class)
                : null;
        String traceId = header.containsKey(HEADER_TRACE_ID)
                ? GlobalDataConverter.get().fromPayload(header.get(HEADER_TRACE_ID), String.class, String.class)
                : extractTraceIdFromTraceparent(traceparent);
        if ((traceId == null || traceId.isBlank()) && (traceparent == null || traceparent.isBlank())) {
            return null;
        }
        return new PropagatedTrace(traceId, traceparent);
    }

    @Override
    public void setCurrentContext(Object context) {
        if (context instanceof PropagatedTrace trace) {
            if (trace.traceId() != null && !trace.traceId().isBlank()) {
                MDC.put(LogFields.TRACE_ID, trace.traceId());
            }
            if (trace.traceparent() != null && !trace.traceparent().isBlank()) {
                THREAD_TRACEPARENT.set(trace.traceparent());
            } else {
                THREAD_TRACEPARENT.remove();
            }
        } else {
            THREAD_TRACEPARENT.remove();
            MDC.remove(LogFields.TRACE_ID);
        }
    }

    public static String currentTraceparent(Tracer tracer) {
        String resolved = resolveTraceparent(tracer, resolveTraceId(tracer));
        return resolved;
    }

    public static String currentTraceId(Tracer tracer) {
        return resolveTraceId(tracer);
    }

    public static void setThreadTrace(String traceId, String traceparent) {
        if (traceId != null && !traceId.isBlank()) {
            MDC.put(LogFields.TRACE_ID, traceId);
        }
        if (traceparent != null && !traceparent.isBlank()) {
            THREAD_TRACEPARENT.set(traceparent);
        }
    }

    public static void clearThreadTrace() {
        THREAD_TRACEPARENT.remove();
        MDC.remove(LogFields.TRACE_ID);
    }

    private static String resolveTraceId(Tracer tracer) {
        if (tracer != null) {
            Span span = tracer.currentSpan();
            if (span != null && span.context() != null && span.context().traceId() != null
                    && !span.context().traceId().isBlank()) {
                return span.context().traceId();
            }
        }
        String mdc = MDC.get(LogFields.TRACE_ID);
        if (mdc != null && !mdc.isBlank()) {
            return mdc;
        }
        return extractTraceIdFromTraceparent(THREAD_TRACEPARENT.get());
    }

    private static String resolveTraceparent(Tracer tracer, String traceId) {
        if (tracer != null) {
            Span span = tracer.currentSpan();
            if (span != null && span.context() != null
                    && span.context().traceId() != null && span.context().traceId().length() == 32
                    && span.context().spanId() != null && span.context().spanId().length() == 16) {
                return "00-" + span.context().traceId() + "-" + span.context().spanId() + "-01";
            }
        }
        String existing = THREAD_TRACEPARENT.get();
        if (existing != null && !existing.isBlank()) {
            return existing;
        }
        if (traceId != null && traceId.length() == 32) {
            String spanHex = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            return "00-" + traceId + "-" + spanHex + "-01";
        }
        return null;
    }

    private static String extractTraceIdFromTraceparent(String traceparent) {
        if (traceparent == null || traceparent.isBlank()) {
            return null;
        }
        String[] parts = traceparent.trim().split("-");
        return parts.length >= 2 && parts[1].length() == 32 ? parts[1] : null;
    }
}
