package app.maltese.yuki.execution.browser;

import app.maltese.yuki.common.crypto.Hashing;
import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.audit.NewAuditEvent;
import app.maltese.yuki.domain.telemetry.AuditLogRecord;
import app.maltese.yuki.domain.telemetry.TelemetryPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Records sanitized {@code category="browser"} audit events to both PostgreSQL {@code audit_events}
 * and ClickHouse telemetry without logging sensitive input text, passwords, or query tokens.
 */
public final class BrowserAuditRecorder {

    private static final Logger log = LoggerFactory.getLogger(BrowserAuditRecorder.class);

    private final AuditEventRepository auditRepository;
    private final TelemetryPublisher telemetryPublisher;
    private final ObjectMapper mapper;

    public BrowserAuditRecorder(
            AuditEventRepository auditRepository,
            TelemetryPublisher telemetryPublisher,
            ObjectMapper mapper) {
        this.auditRepository = auditRepository;
        this.telemetryPublisher = telemetryPublisher == null ? TelemetryPublisher.noop() : telemetryPublisher;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    public static BrowserAuditRecorder noop() {
        return new BrowserAuditRecorder(null, TelemetryPublisher.noop(), new ObjectMapper());
    }

    public void record(
            UUID userId,
            UUID assistantId,
            String action,
            String severity,
            String outcome,
            String resourceId,
            Map<String, Object> details) {
        if (userId == null || assistantId == null || (auditRepository == null && telemetryPublisher == TelemetryPublisher.noop())) {
            return;
        }
        UUID eventId = UuidV7.next();
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("assistantId", assistantId.toString());
        if (details != null) {
            meta.putAll(details);
        }
        String metaJson;
        try {
            metaJson = mapper.writeValueAsString(meta);
        } catch (RuntimeException ex) {
            metaJson = "{}";
        }
        String safeSeverity = (severity == null || severity.isBlank()) ? "info" : severity;
        String safeOutcome = (outcome == null || outcome.isBlank()) ? "success" : outcome;
        String safeResource = resourceId == null ? assistantId.toString() : resourceId;

        if (auditRepository != null) {
            try {
                auditRepository.record(new NewAuditEvent(
                        eventId,
                        userId,
                        "assistant",
                        assistantId.toString(),
                        "browser",
                        action,
                        safeSeverity,
                        safeOutcome,
                        "browser_sandbox",
                        safeResource,
                        metaJson));
            } catch (RuntimeException ex) {
                log.debug("Failed to persist browser audit event action={}: {}", action, ex.getMessage());
            }
        }
        try {
            telemetryPublisher.publishAudit(new AuditLogRecord(
                    eventId,
                    Instant.now(),
                    userId,
                    "assistant",
                    assistantId.toString(),
                    "browser",
                    action,
                    safeSeverity,
                    safeOutcome,
                    "browser_sandbox",
                    safeResource,
                    metaJson));
        } catch (RuntimeException ex) {
            log.debug("Failed to publish browser audit telemetry action={}: {}", action, ex.getMessage());
        }
    }

    public static String sanitizeUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return "";
        }
        try {
            URI uri = URI.create(rawUrl.trim());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme();
            String host = uri.getHost() == null ? "" : uri.getHost();
            int port = uri.getPort();
            String path = uri.getPath() == null ? "" : uri.getPath();
            if (host.isEmpty()) {
                return rawUrl.trim().length() > 120 ? rawUrl.trim().substring(0, 120) : rawUrl.trim();
            }
            return scheme + "://" + host + (port > 0 ? ":" + port : "") + path;
        } catch (IllegalArgumentException ex) {
            return rawUrl.length() > 120 ? rawUrl.substring(0, 120) : rawUrl;
        }
    }

    public static String hashExpression(String expr) {
        return Hashing.sha256Hex(expr == null ? "" : expr);
    }
}
