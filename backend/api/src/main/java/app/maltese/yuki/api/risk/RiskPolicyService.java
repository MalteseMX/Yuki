package app.maltese.yuki.api.risk;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.audit.PolicyCache;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.admin.AdminConsoleRepository;
import app.maltese.yuki.domain.audit.AuditEvent;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.audit.NewAuditEvent;
import app.maltese.yuki.domain.audit.RiskPolicy;
import app.maltese.yuki.domain.audit.RiskPolicyRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.telemetry.AnalyticsQueryRepository;
import app.maltese.yuki.domain.telemetry.AuditLogQuery;
import app.maltese.yuki.domain.telemetry.AuditLogRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Manages versioned risk AVC policies with PostgreSQL persistence, local {@link PolicyCache}
 * validation/reload, and Redis Pub/Sub cluster broadcast ({@code yuki:{env}:policy:risk}).
 */
public final class RiskPolicyService {

    public record RiskPolicyView(
            long version,
            boolean active,
            JsonNode spec,
            String note,
            UUID createdBy,
            Instant createdAt
    ) {
    }

    public record AuditEventView(
            UUID id,
            UUID userId,
            String actorType,
            String actorId,
            String category,
            String action,
            String severity,
            String outcome,
            String resourceType,
            String resourceId,
            JsonNode metadata,
            Instant occurredAt
    ) {
    }

    private static final Logger log = LoggerFactory.getLogger(RiskPolicyService.class);

    private final RiskPolicyRepository policyRepository;
    private final AuditEventRepository auditRepository;
    private final AnalyticsQueryRepository analyticsRepository;
    private final AdminConsoleRepository adminConsoleRepository;
    private final PolicyCache policyCache;
    private final StringRedisTemplate redis;
    private final RedisKeys redisKeys;
    private final ObjectMapper mapper;

    public RiskPolicyService(
            RiskPolicyRepository policyRepository,
            AuditEventRepository auditRepository,
            PolicyCache policyCache,
            StringRedisTemplate redis,
            RedisKeys redisKeys,
            ObjectMapper mapper) {
        this(policyRepository, auditRepository, null, null, policyCache, redis, redisKeys, mapper);
    }

    public RiskPolicyService(
            RiskPolicyRepository policyRepository,
            AuditEventRepository auditRepository,
            AnalyticsQueryRepository analyticsRepository,
            PolicyCache policyCache,
            StringRedisTemplate redis,
            RedisKeys redisKeys,
            ObjectMapper mapper) {
        this(policyRepository, auditRepository, analyticsRepository, null, policyCache, redis, redisKeys, mapper);
    }

    public RiskPolicyService(
            RiskPolicyRepository policyRepository,
            AuditEventRepository auditRepository,
            AnalyticsQueryRepository analyticsRepository,
            AdminConsoleRepository adminConsoleRepository,
            PolicyCache policyCache,
            StringRedisTemplate redis,
            RedisKeys redisKeys,
            ObjectMapper mapper) {
        this.policyRepository = DomainPreconditions.requireNonNull(policyRepository, "policyRepository");
        this.auditRepository = auditRepository;
        this.analyticsRepository = analyticsRepository;
        this.adminConsoleRepository = adminConsoleRepository;
        this.policyCache = DomainPreconditions.requireNonNull(policyCache, "policyCache");
        this.redis = redis;
        this.redisKeys = DomainPreconditions.requireNonNull(redisKeys, "redisKeys");
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    public RiskPolicyView getActivePolicy() {
        return policyRepository.findActive()
                .map(this::toView)
                .orElseGet(() -> new RiskPolicyView(
                        policyCache.currentVersion(),
                        true,
                        parseJson(policyCache.currentSpecJson()),
                        "builtin-default",
                        null,
                        Instant.now()));
    }

    public List<RiskPolicyView> listPolicyHistory(int limit) {
        if (adminConsoleRepository == null) {
            return List.of(getActivePolicy());
        }
        return adminConsoleRepository.listRiskPolicyHistory(limit).stream()
                .map(this::toView)
                .toList();
    }

    public RiskPolicyView publishPolicy(UUID adminId, JsonNode specNode, String note) {
        if (specNode == null || !specNode.isObject()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "spec must be a JSON object");
        }
        String specJson = mapper.writeValueAsString(specNode);
        // Validate syntax & regexes before persisting
        try {
            new PolicyCache(0L, specJson, mapper);
        } catch (RuntimeException ex) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR,
                    "Invalid risk policy specification: " + ex.getMessage());
        }

        RiskPolicy published = policyRepository.publish(specJson, note == null ? "" : note.trim(), adminId);
        policyCache.applySnapshot(published.version(), published.specJson());

        if (redis != null) {
            String msg = mapper.writeValueAsString(Map.of("version", published.version()));
            redis.convertAndSend(redisKeys.riskPolicyChannel(), msg);
        }

        if (auditRepository != null) {
            auditRepository.record(new NewAuditEvent(
                    UuidV7.next(),
                    null,
                    "admin",
                    adminId == null ? "" : adminId.toString(),
                    "risk_policy",
                    "publish",
                    "high",
                    "success",
                    "risk_policy",
                    String.valueOf(published.version()),
                    mapper.writeValueAsString(Map.of("version", published.version(), "note", published.note()))));
        }

        return toView(published);
    }

    public List<AuditEventView> listAuditEvents(UUID userId, String category, int limit) {
        return searchAuditLogs(new AuditLogQuery(userId, category, null, null, null, null, null, null, limit, 0));
    }

    public List<AuditEventView> searchAuditLogs(AuditLogQuery query) {
        AuditLogQuery q = query == null
                ? new AuditLogQuery(null, null, null, null, null, null, null, null, 50, 0)
                : query;
        if (analyticsRepository != null) {
            try {
                return analyticsRepository.searchAuditLogs(q).stream()
                        .map(this::toAuditView)
                        .toList();
            } catch (RuntimeException ex) {
                log.warn("ClickHouse audit log search failed, falling back to PostgreSQL: {}", ex.getMessage());
            }
        }
        if (auditRepository == null) {
            return List.of();
        }
        return auditRepository.listRecent(q.userId(), q.category(), q.limit()).stream()
                .map(this::toAuditView)
                .toList();
    }

    public RiskPolicyView toView(RiskPolicy p) {
        return new RiskPolicyView(
                p.version(), p.active(), parseJson(p.specJson()), p.note(), p.createdBy(), p.createdAt());
    }

    private AuditEventView toAuditView(AuditEvent e) {
        return new AuditEventView(
                e.id(), e.userId(), e.actorType(), e.actorId(), e.category(), e.action(),
                e.severity(), e.outcome(), e.resourceType(), e.resourceId(),
                parseJson(e.metadataJson()), e.occurredAt());
    }

    private AuditEventView toAuditView(AuditLogRecord r) {
        return new AuditEventView(
                r.eventId(), r.userId(), r.actorType(), r.actorId(), r.category(), r.action(),
                r.severity(), r.outcome(), r.resourceType(), r.resourceId(),
                parseJson(r.metadataJson()), r.occurredAt());
    }

    private JsonNode parseJson(String raw) {
        try {
            return mapper.readTree(raw == null || raw.isBlank() ? "{}" : raw);
        } catch (Exception ex) {
            return mapper.createObjectNode();
        }
    }
}
