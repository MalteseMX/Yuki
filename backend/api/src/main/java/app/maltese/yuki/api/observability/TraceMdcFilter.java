package app.maltese.yuki.api.observability;

import app.maltese.yuki.common.logging.LogFields;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * Mirrors the active OpenTelemetry/Micrometer {@code traceId} into SLF4J MDC ({@code trace_id})
 * and attaches {@code X-Trace-Id} to HTTP responses for end-to-end log correlation.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE - 10)
public final class TraceMdcFilter extends OncePerRequestFilter {

    private final Tracer tracer;

    public TraceMdcFilter(org.springframework.beans.factory.ObjectProvider<Tracer> tracerProvider) {
        this.tracer = tracerProvider == null ? null : tracerProvider.getIfAvailable();
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String traceId = resolveTraceId(request);
        String previous = MDC.get(LogFields.TRACE_ID);
        MDC.put(LogFields.TRACE_ID, traceId);
        response.setHeader("X-Trace-Id", traceId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            if (previous == null) {
                MDC.remove(LogFields.TRACE_ID);
            } else {
                MDC.put(LogFields.TRACE_ID, previous);
            }
        }
    }

    private String resolveTraceId(HttpServletRequest request) {
        if (tracer != null) {
            Span span = tracer.currentSpan();
            if (span != null && span.context() != null && span.context().traceId() != null
                    && !span.context().traceId().isBlank()) {
                return span.context().traceId();
            }
        }
        String traceparent = request.getHeader("traceparent");
        if (traceparent != null && !traceparent.isBlank()) {
            String[] parts = traceparent.trim().split("-");
            if (parts.length >= 2 && parts[1].length() == 32) {
                return parts[1];
            }
        }
        return UUID.randomUUID().toString().replace("-", "");
    }
}
