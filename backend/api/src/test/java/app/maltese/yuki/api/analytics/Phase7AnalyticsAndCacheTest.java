package app.maltese.yuki.api.analytics;

import app.maltese.yuki.runtime.cache.CacheInvalidationPublisher;
import app.maltese.yuki.runtime.cache.CachedAssistantTemplateRepository;
import app.maltese.yuki.runtime.cache.CachedModelCatalogRepository;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.risk.RiskPolicyService;
import app.maltese.yuki.audit.PolicyCache;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.assistant.AssistantTemplate;
import app.maltese.yuki.domain.assistant.AssistantTemplateRepository;
import app.maltese.yuki.domain.audit.AuditEvent;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.audit.RiskPolicyRepository;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.catalog.NewModelPrice;
import app.maltese.yuki.domain.catalog.NewModelProvider;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.telemetry.AnalyticsQueryRepository;
import app.maltese.yuki.domain.telemetry.AuditLogQuery;
import app.maltese.yuki.domain.telemetry.AuditLogRecord;
import app.maltese.yuki.domain.telemetry.LatencyPercentiles;
import app.maltese.yuki.domain.telemetry.PlatformOverviewMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class Phase7AnalyticsAndCacheTest {

    private static final Clock FIXED_CLOCK =
            Clock.fixed(Instant.parse("2026-12-16T12:00:00Z"), ZoneOffset.UTC);

    @Test
    void adminOverviewServiceHandlesClickHouseEnabledDisabledDegradedAndValidation() {
        AnalyticsQueryRepository repo = mock(AnalyticsQueryRepository.class);
        Instant from = Instant.parse("2026-12-16T00:00:00Z");
        Instant to = Instant.parse("2026-12-16T12:00:00Z");
        PlatformOverviewMetrics expected = new PlatformOverviewMetrics(
                from, to, 42, 1, 100_000, 75_000, 12_000, 2_000, 0.75, 950_000,
                new LatencyPercentiles(110, 320, 480),
                new LatencyPercentiles(900, 2100, 3500),
                18, 2, List.of(), List.of(), "clickhouse");
        when(repo.queryOverview(from, to, null)).thenReturn(expected);

        AdminOverviewService enabled = new AdminOverviewService(repo, FIXED_CLOCK);
        PlatformOverviewMetrics actual = enabled.getOverview(from, to, null);
        assertThat(actual.totalRequests()).isEqualTo(42);
        assertThat(actual.promptCacheHitRate()).isEqualTo(0.75);
        assertThat(actual.analyticsSource()).isEqualTo("clickhouse");

        assertThatThrownBy(() -> enabled.getOverview(to, from, null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("strictly before");

        AdminOverviewService disabled = new AdminOverviewService(null, FIXED_CLOCK);
        PlatformOverviewMetrics disabledMetrics = disabled.getOverview(null, null, null);
        assertThat(disabledMetrics.analyticsSource()).isEqualTo("disabled");
        assertThat(disabledMetrics.totalRequests()).isZero();

        when(repo.queryOverview(any(), any(), any())).thenThrow(new IllegalStateException("ch down"));
        PlatformOverviewMetrics degraded = enabled.getOverview(from, to, null);
        assertThat(degraded.analyticsSource()).isEqualTo("degraded");
    }

    @Test
    void riskPolicyServiceQueriesClickHouseFirstAndFallsBackToPostgres() {
        RiskPolicyRepository policyRepo = mock(RiskPolicyRepository.class);
        AuditEventRepository pgAudit = mock(AuditEventRepository.class);
        AnalyticsQueryRepository chRepo = mock(AnalyticsQueryRepository.class);
        ObjectMapper mapper = new ObjectMapper();
        PolicyCache cache = new PolicyCache(1L, "{}", mapper);

        UUID chEventId = UUID.randomUUID();
        when(chRepo.searchAuditLogs(any())).thenReturn(List.of(new AuditLogRecord(
                chEventId, Instant.now(), null, "admin", "adm-1",
                "risk_policy", "publish", "high", "success",
                "risk_policy", "2", "{\"note\":\"from ch\"}")));

        RiskPolicyService svc = new RiskPolicyService(
                policyRepo, pgAudit, chRepo, cache, null, RedisKeys.of("test"), mapper);

        List<RiskPolicyService.AuditEventView> chRes = svc.searchAuditLogs(
                new AuditLogQuery(null, "risk_policy", "publish", "high", "success", "ch", null, null, 20, 0));
        assertThat(chRes).hasSize(1);
        assertThat(chRes.get(0).id()).isEqualTo(chEventId);

        // Fallback to PostgreSQL when ClickHouse fails
        UUID pgEventId = UUID.randomUUID();
        when(chRepo.searchAuditLogs(any())).thenThrow(new IllegalStateException("timeout"));
        when(pgAudit.listRecent(any(), any(), anyInt())).thenReturn(List.of(new AuditEvent(
                pgEventId, null, "admin", "adm-1", "risk_policy", "publish",
                "high", "success", "risk_policy", "1", "{}", Instant.now())));

        List<RiskPolicyService.AuditEventView> pgRes = svc.searchAuditLogs(
                new AuditLogQuery(null, "risk_policy", null, null, null, null, null, null, 20, 0));
        assertThat(pgRes).hasSize(1);
        assertThat(pgRes.get(0).id()).isEqualTo(pgEventId);
    }

    @Test
    void cachedCatalogAndTemplatesServeFromCaffeineBindMetricsAndBroadcastInvalidation() {
        ModelCatalogRepository delegate = mock(ModelCatalogRepository.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisKeys keys = RedisKeys.of("test");
        ObjectMapper mapper = new ObjectMapper();
        CacheInvalidationPublisher publisher = new CacheInvalidationPublisher(redis, keys, mapper);

        ModelProvider provider = new ModelProvider(
                UUID.randomUUID(), "openai-main", "openai_responses", "https://api.openai.com/v1",
                "enc", "v1", 100, 1, true, 60, 100_000, Instant.now(), Instant.now());
        ModelPrice price = new ModelPrice(
                UUID.randomUUID(), "gpt-5", 1_000_000L, 250_000L, 4_000_000L, Instant.now(), Instant.now());

        when(delegate.listEnabledProviders()).thenReturn(List.of(provider));
        when(delegate.findActivePrice(eq("gpt-5"), any())).thenReturn(Optional.of(price));
        when(delegate.createProvider(any())).thenReturn(provider);
        when(delegate.createPrice(any())).thenReturn(price);

        CachedModelCatalogRepository cachedCatalog = new CachedModelCatalogRepository(
                delegate, publisher, Duration.ofSeconds(60), Duration.ofMinutes(5));
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        cachedCatalog.bindMetrics(meters);

        // Two reads should only hit underlying repository once
        assertThat(cachedCatalog.listEnabledProviders()).hasSize(1);
        assertThat(cachedCatalog.listEnabledProviders()).hasSize(1);
        verify(delegate, times(1)).listEnabledProviders();

        assertThat(cachedCatalog.findActivePrice("gpt-5", Instant.now())).isPresent();
        assertThat(cachedCatalog.findActivePrice("gpt-5", Instant.now())).isPresent();
        verify(delegate, times(1)).findActivePrice(eq("gpt-5"), any());

        // Write invalidates cache and publishes Redis Pub/Sub notice
        cachedCatalog.createPrice(new NewModelPrice("gpt-5", 1_200_000L, 300_000L, 4_500_000L, Instant.now()));
        verify(redis, times(1)).convertAndSend(eq(keys.cacheInvalidateChannel()), anyString());

        assertThat(cachedCatalog.findActivePrice("gpt-5", Instant.now())).isPresent();
        verify(delegate, times(2)).findActivePrice(eq("gpt-5"), any());

        // Verify Caffeine metrics registered
        assertThat(meters.find("cache.gets").tag("cache", "yuki_model_providers").functionCounters()).isNotEmpty();

        // Assistant templates cache
        AssistantTemplateRepository tplDelegate = mock(AssistantTemplateRepository.class);
        UUID tplId = UUID.randomUUID();
        AssistantTemplate tpl = new AssistantTemplate(
                tplId, "Researcher", "", "Bio", "Prompt", "gpt-5",
                new JsonObject("{}"), new JsonObject("{}"), 1, true, Instant.now(), Instant.now());
        when(tplDelegate.listEnabled()).thenReturn(List.of(tpl));
        when(tplDelegate.findById(tplId)).thenReturn(Optional.of(tpl));

        CachedAssistantTemplateRepository cachedTemplates =
                new CachedAssistantTemplateRepository(tplDelegate, Duration.ofMinutes(5));
        cachedTemplates.bindMetrics(meters);

        assertThat(cachedTemplates.listEnabled()).hasSize(1);
        assertThat(cachedTemplates.listEnabled()).hasSize(1);
        verify(tplDelegate, times(1)).listEnabled();

        cachedTemplates.invalidateLocal();
        assertThat(cachedTemplates.listEnabled()).hasSize(1);
        verify(tplDelegate, times(2)).listEnabled();
    }
}
