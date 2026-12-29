package app.maltese.yuki.api.risk;

import app.maltese.yuki.audit.PolicyCache;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.audit.AuditEvent;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.audit.RiskPolicy;
import app.maltese.yuki.domain.audit.RiskPolicyRepository;
import app.maltese.yuki.domain.telemetry.AnalyticsQueryRepository;
import app.maltese.yuki.domain.telemetry.AuditLogQuery;
import app.maltese.yuki.domain.telemetry.AuditLogRecord;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RiskPolicyServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void publishPolicyUpdatesLocalCacheAuditsAndBroadcastsInvalidation() {
        RiskPolicyRepository policyRepo = mock(RiskPolicyRepository.class);
        AuditEventRepository auditRepo = mock(AuditEventRepository.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisKeys keys = RedisKeys.of("test");

        String spec = "{\"rules\":[{\"id\":\"r1\",\"action\":\"REQUIRE_USER_APPROVAL\",\"toolPattern\":\"mcp__.*\"}]}";
        when(policyRepo.publish(eq(spec), eq("enable mcp approval"), any()))
                .thenReturn(new RiskPolicy(5L, true, spec, "enable mcp approval", UUID.randomUUID(), Instant.now()));

        PolicyCache cache = new PolicyCache(null, MAPPER);
        RiskPolicyService service = new RiskPolicyService(policyRepo, auditRepo, cache, redis, keys, MAPPER);

        RiskPolicyService.RiskPolicyView view = service.publishPolicy(
                UUID.randomUUID(), MAPPER.readTree(spec), "enable mcp approval");

        assertThat(view.version()).isEqualTo(5L);
        assertThat(cache.currentVersion()).isEqualTo(5L);
        verify(redis).convertAndSend(eq(keys.riskPolicyChannel()), contains("\"version\":5"));
        verify(auditRepo).record(any());
    }

    @Test
    void searchAuditLogsQueriesClickHouseFirst() {
        RiskPolicyRepository policyRepo = mock(RiskPolicyRepository.class);
        AuditEventRepository postgresAuditRepo = mock(AuditEventRepository.class);
        AnalyticsQueryRepository clickHouseRepo = mock(AnalyticsQueryRepository.class);
        PolicyCache cache = new PolicyCache(1L, "{}", MAPPER);

        UUID clickHouseEventId = UUID.randomUUID();
        when(clickHouseRepo.searchAuditLogs(any())).thenReturn(List.of(new AuditLogRecord(
                clickHouseEventId, Instant.now(), null, "admin", "adm-1",
                "risk_policy", "publish", "high", "success",
                "risk_policy", "2", "{\"note\":\"from ch\"}")));

        RiskPolicyService service = new RiskPolicyService(
                policyRepo, postgresAuditRepo, clickHouseRepo, cache, null, RedisKeys.of("test"), MAPPER);

        List<RiskPolicyService.AuditEventView> results = service.searchAuditLogs(
                new AuditLogQuery(null, "risk_policy", "publish", "high", "success", "ch", null, null, 20, 0));

        assertThat(results).hasSize(1);
        assertThat(results.get(0).id()).isEqualTo(clickHouseEventId);
    }

    @Test
    void searchAuditLogsFallsBackToPostgresWhenClickHouseFails() {
        RiskPolicyRepository policyRepo = mock(RiskPolicyRepository.class);
        AuditEventRepository postgresAuditRepo = mock(AuditEventRepository.class);
        AnalyticsQueryRepository clickHouseRepo = mock(AnalyticsQueryRepository.class);
        PolicyCache cache = new PolicyCache(1L, "{}", MAPPER);

        UUID postgresEventId = UUID.randomUUID();
        when(clickHouseRepo.searchAuditLogs(any())).thenThrow(new IllegalStateException("timeout"));
        when(postgresAuditRepo.listRecent(any(), any(), anyInt())).thenReturn(List.of(new AuditEvent(
                postgresEventId, null, "admin", "adm-1", "risk_policy", "publish",
                "high", "success", "risk_policy", "1", "{}", Instant.now())));

        RiskPolicyService service = new RiskPolicyService(
                policyRepo, postgresAuditRepo, clickHouseRepo, cache, null, RedisKeys.of("test"), MAPPER);

        List<RiskPolicyService.AuditEventView> results = service.searchAuditLogs(
                new AuditLogQuery(null, "risk_policy", null, null, null, null, null, null, 20, 0));

        assertThat(results).hasSize(1);
        assertThat(results.get(0).id()).isEqualTo(postgresEventId);
    }
}
