package app.maltese.yuki.api.config;

import app.maltese.yuki.domain.billing.CreditService;
import app.maltese.yuki.agent.context.ContextItemCodec;
import app.maltese.yuki.api.admin.AdminConsoleService;
import app.maltese.yuki.api.analytics.AdminOverviewService;
import app.maltese.yuki.api.assistant.AssistantService;
import app.maltese.yuki.api.assistant.AssistantToolCatalogService;
import app.maltese.yuki.api.billing.CreditBillingService;
import app.maltese.yuki.api.browser.BrowserControlService;
import app.maltese.yuki.api.catalog.CatalogAdminService;
import app.maltese.yuki.api.mcp.McpServerService;
import app.maltese.yuki.api.media.MediaService;
import app.maltese.yuki.api.memory.CoreMemoryService;
import app.maltese.yuki.api.risk.RiskPolicyService;
import app.maltese.yuki.api.schedule.ScheduleService;
import app.maltese.yuki.api.webhook.WebhookService;
import app.maltese.yuki.audit.PolicyCache;
import app.maltese.yuki.audit.clickhouse.ClickHouseAnalyticsRepository;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.admin.AdminConsoleRepository;
import app.maltese.yuki.domain.agent.AgentRunRepository;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.RunCancellationPort;
import app.maltese.yuki.domain.agent.WsEventPublisher;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.assistant.AssistantScheduleRepository;
import app.maltese.yuki.domain.assistant.AssistantTemplateRepository;
import app.maltese.yuki.domain.assistant.AssistantWebhookRepository;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.audit.RiskPolicyRepository;
import app.maltese.yuki.domain.billing.CreditRepository;
import app.maltese.yuki.domain.browser.BrowserLockPort;
import app.maltese.yuki.domain.browser.BrowserProvider;
import app.maltese.yuki.domain.browser.BrowserTakeoverRepository;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.llm.RateLimitPort;
import app.maltese.yuki.domain.mcp.McpServerRepository;
import app.maltese.yuki.domain.media.MediaAssetRepository;
import app.maltese.yuki.domain.media.MediaStoragePort;
import app.maltese.yuki.domain.memory.CoreMemoryRepository;
import app.maltese.yuki.domain.outbox.OutboxRepository;
import app.maltese.yuki.domain.settings.SystemSettingsRepository;
import app.maltese.yuki.domain.telemetry.AnalyticsQueryRepository;
import app.maltese.yuki.domain.tool.ToolApprovalRepository;
import app.maltese.yuki.execution.browser.BrowserConfig;
import app.maltese.yuki.execution.mcp.HttpMcpClient;
import app.maltese.yuki.runtime.cache.CacheInvalidationPublisher;
import app.maltese.yuki.runtime.cache.CachedAssistantTemplateRepository;
import app.maltese.yuki.runtime.cache.CachedModelCatalogRepository;
import app.maltese.yuki.runtime.config.YukiClickHouseProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;

@Configuration
public class ApiServiceConfig {

    @Bean
    public AssistantService assistantService(
            AssistantRepository assistants,
            AssistantTemplateRepository templates,
            AgentRunRepository runs,
            ContextRepository contexts,
            OutboxRepository outbox,
            ToolApprovalRepository approvals,
            RunCancellationPort cancellationPort,
            WsEventPublisher wsPublisher,
            ContextItemCodec codec,
            ObjectMapper mapper,
            Clock clock,
            SystemSettingsRepository systemSettings) {
        return new AssistantService(
                assistants, templates, runs, contexts, outbox, approvals,
                cancellationPort, wsPublisher, codec, mapper, clock, systemSettings);
    }

    @Bean
    public ScheduleService scheduleService(
            AssistantRepository assistants,
            AssistantScheduleRepository schedules,
            OutboxRepository outbox,
            ObjectMapper mapper,
            Clock clock) {
        return new ScheduleService(assistants, schedules, outbox, mapper, clock);
    }

    @Bean
    public WebhookService webhookService(
            AssistantRepository assistants,
            AssistantWebhookRepository webhooks,
            AgentRunRepository runs,
            ContextRepository contexts,
            OutboxRepository outbox,
            RateLimitPort rateLimiter,
            ContextItemCodec codec,
            ObjectMapper mapper,
            Clock clock) {
        return new WebhookService(assistants, webhooks, runs, contexts, outbox, rateLimiter, codec, mapper, clock);
    }

    @Bean
    public MediaService mediaService(
            MediaAssetRepository repository,
            MediaStoragePort storage,
            @Value("${yuki.media.part-bytes:5242880}") int partBytes,
            @Value("${yuki.media.upload-part-ttl-seconds:900}") long uploadPartTtlSeconds,
            @Value("${yuki.media.download-ttl-seconds:900}") long downloadTtlSeconds,
            Clock clock) {
        return new MediaService(
                repository,
                storage,
                partBytes,
                Duration.ofSeconds(uploadPartTtlSeconds),
                Duration.ofSeconds(downloadTtlSeconds),
                clock);
    }

    @Bean
    public McpServerService mcpServerService(
            McpServerRepository mcpServerRepository,
            HttpMcpClient mcpClient,
            CredentialCipher cipher,
            ObjectMapper mapper) {
        return new McpServerService(mcpServerRepository, mcpClient, cipher, mapper);
    }

    @Bean
    public BrowserControlService browserControlService(
            AssistantRepository assistantRepository,
            BrowserProvider browserProvider,
            ObjectProvider<BrowserTakeoverRepository> takeoverRepositoryProvider,
            ObjectProvider<BrowserLockPort> lockPortProvider,
            ObjectProvider<OutboxRepository> outboxRepositoryProvider,
            ObjectProvider<WsEventPublisher> wsPublisherProvider,
            ObjectProvider<AgentRunRepository> agentRunRepositoryProvider,
            ObjectProvider<ContextRepository> contextRepositoryProvider,
            ObjectProvider<ContextItemCodec> codecProvider,
            ObjectMapper mapper) {
        return new BrowserControlService(
                assistantRepository,
                browserProvider,
                takeoverRepositoryProvider.getIfAvailable(),
                lockPortProvider.getIfAvailable(BrowserLockPort::inMemory),
                outboxRepositoryProvider.getIfAvailable(),
                wsPublisherProvider.getIfAvailable(WsEventPublisher::noop),
                agentRunRepositoryProvider.getIfAvailable(),
                contextRepositoryProvider.getIfAvailable(),
                codecProvider.getIfAvailable(),
                mapper);
    }

    @Bean
    @ConditionalOnProperty(name = "yuki.clickhouse.enabled", havingValue = "true")
    public ClickHouseAnalyticsRepository clickHouseAnalyticsRepository(
            YukiClickHouseProperties clickHouse,
            ObjectMapper mapper) {
        return new ClickHouseAnalyticsRepository(clickHouse.toClickHouseConfig(), mapper);
    }

    @Bean
    public AdminConsoleService adminConsoleService(
            AdminConsoleRepository adminConsoleRepository,
            CreditRepository creditRepository,
            AuditEventRepository auditEventRepository,
            CachedAssistantTemplateRepository cachedTemplates,
            CachedModelCatalogRepository cachedCatalog,
            SystemSettingsRepository systemSettingsRepository,
            CacheInvalidationPublisher invalidationPublisher,
            CredentialCipher cipher,
            ObjectMapper mapper) {
        return new AdminConsoleService(
                adminConsoleRepository,
                creditRepository,
                auditEventRepository,
                cachedTemplates,
                cachedCatalog,
                systemSettingsRepository,
                invalidationPublisher,
                cipher,
                mapper);
    }

    @Bean
    public AdminOverviewService adminOverviewService(
            ObjectProvider<AnalyticsQueryRepository> analyticsProvider,
            AdminConsoleRepository adminConsoleRepository,
            Clock clock) {
        return new AdminOverviewService(analyticsProvider.getIfAvailable(), adminConsoleRepository, clock);
    }

    @Bean
    public AssistantToolCatalogService assistantToolCatalogService(
            ObjectProvider<BrowserConfig> browserConfigProvider,
            @Value("${yuki.ptc.enabled:false}") boolean ptcEnabled,
            ObjectProvider<HttpMcpClient> mcpClientProvider) {
        return new AssistantToolCatalogService(
                browserConfigProvider.getIfAvailable(),
                ptcEnabled,
                mcpClientProvider.getIfAvailable());
    }

    @Bean
    public CoreMemoryService coreMemoryService(
            AssistantRepository assistants,
            CoreMemoryRepository coreMemory) {
        return new CoreMemoryService(assistants, coreMemory);
    }

    @Bean
    public CreditBillingService creditBillingService(
            CreditService creditService,
            CreditRepository creditRepository,
            AuditEventRepository auditEventRepository,
            ObjectMapper mapper) {
        return new CreditBillingService(creditService, creditRepository, auditEventRepository, mapper);
    }

    @Bean
    public CatalogAdminService catalogAdminService(
            ModelCatalogRepository catalog,
            CredentialCipher cipher,
            AdminConsoleService adminConsoleService,
            AuditEventRepository auditEventRepository,
            ObjectMapper mapper) {
        return new CatalogAdminService(catalog, cipher, adminConsoleService, auditEventRepository, mapper);
    }

    @Bean
    public RiskPolicyService riskPolicyService(
            RiskPolicyRepository policyRepository,
            AuditEventRepository auditRepository,
            ObjectProvider<AnalyticsQueryRepository> analyticsProvider,
            PolicyCache policyCache,
            StringRedisTemplate redis,
            RedisKeys keys,
            ObjectMapper mapper) {
        return new RiskPolicyService(
                policyRepository, auditRepository, analyticsProvider.getIfAvailable(),
                policyCache, redis, keys, mapper);
    }
}
