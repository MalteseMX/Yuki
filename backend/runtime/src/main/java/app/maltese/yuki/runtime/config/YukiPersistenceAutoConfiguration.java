package app.maltese.yuki.runtime.config;

import app.maltese.yuki.domain.billing.CreditService;
import app.maltese.yuki.audit.PolicyCache;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.account.AdminAccountRepository;
import app.maltese.yuki.domain.account.AdminSessionRepository;
import app.maltese.yuki.domain.account.UserAccountRepository;
import app.maltese.yuki.domain.account.UserDeviceRepository;
import app.maltese.yuki.domain.account.UserSessionRepository;
import app.maltese.yuki.domain.admin.AdminConsoleRepository;
import app.maltese.yuki.domain.agent.AgentRunRepository;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.assistant.AssistantScheduleRepository;
import app.maltese.yuki.domain.assistant.AssistantTemplateRepository;
import app.maltese.yuki.domain.assistant.AssistantWebhookRepository;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.audit.RiskPolicyRepository;
import app.maltese.yuki.domain.billing.CreditRepository;
import app.maltese.yuki.domain.browser.BrowserSandboxRepository;
import app.maltese.yuki.domain.browser.BrowserTakeoverRepository;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.mcp.McpServerRepository;
import app.maltese.yuki.domain.media.MediaAssetRepository;
import app.maltese.yuki.domain.memory.CoreMemoryRepository;
import app.maltese.yuki.domain.outbox.OutboxRepository;
import app.maltese.yuki.domain.settings.SystemSettingsRepository;
import app.maltese.yuki.domain.tool.ProgramStepRepository;
import app.maltese.yuki.domain.tool.ToolApprovalRepository;
import app.maltese.yuki.domain.tool.ToolCallRepository;
import app.maltese.yuki.domain.workspace.WorkspaceNodeRepository;
import app.maltese.yuki.execution.mcp.HttpMcpClient;
import app.maltese.yuki.persistence.JooqAdminAccountRepository;
import app.maltese.yuki.persistence.JooqAdminConsoleRepository;
import app.maltese.yuki.persistence.JooqAdminSessionRepository;
import app.maltese.yuki.persistence.JooqAgentRunRepository;
import app.maltese.yuki.persistence.JooqAssistantRepository;
import app.maltese.yuki.persistence.JooqAssistantScheduleRepository;
import app.maltese.yuki.persistence.JooqAssistantTemplateRepository;
import app.maltese.yuki.persistence.JooqAssistantWebhookRepository;
import app.maltese.yuki.persistence.JooqAuditEventRepository;
import app.maltese.yuki.persistence.JooqBrowserSandboxRepository;
import app.maltese.yuki.persistence.JooqBrowserTakeoverRepository;
import app.maltese.yuki.persistence.JooqContextRepository;
import app.maltese.yuki.persistence.JooqCoreMemoryRepository;
import app.maltese.yuki.persistence.JooqCreditRepository;
import app.maltese.yuki.persistence.JooqMcpServerRepository;
import app.maltese.yuki.persistence.JooqMediaAssetRepository;
import app.maltese.yuki.persistence.JooqModelCatalogRepository;
import app.maltese.yuki.persistence.JooqOutboxRepository;
import app.maltese.yuki.persistence.JooqProgramStepRepository;
import app.maltese.yuki.persistence.JooqRiskPolicyRepository;
import app.maltese.yuki.persistence.JooqSystemSettingsRepository;
import app.maltese.yuki.persistence.JooqToolApprovalRepository;
import app.maltese.yuki.persistence.JooqToolCallRepository;
import app.maltese.yuki.persistence.JooqUserAccountRepository;
import app.maltese.yuki.persistence.JooqUserDeviceRepository;
import app.maltese.yuki.persistence.JooqUserSessionRepository;
import app.maltese.yuki.persistence.JooqWorkspaceNodeRepository;
import app.maltese.yuki.runtime.cache.CacheInvalidationPublisher;
import app.maltese.yuki.runtime.cache.CachedAssistantTemplateRepository;
import app.maltese.yuki.runtime.cache.CachedModelCatalogRepository;
import app.maltese.yuki.runtime.cache.CachedSystemSettingsRepository;
import io.micrometer.core.instrument.MeterRegistry;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;

/**
 * Shared jOOQ repository registrations, L1 Caffeine caching decorators, Redis cache/policy hot-sync,
 * and cross-application domain services for {@code api} and {@code worker}.
 */
@AutoConfiguration(
        afterName = {
                "org.springframework.boot.jooq.autoconfigure.JooqAutoConfiguration",
                "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration"
        },
        after = {
                YukiCoreAutoConfiguration.class,
                YukiRedisAutoConfiguration.class
        })
@ConditionalOnBean(DSLContext.class)
public class YukiPersistenceAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(YukiPersistenceAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean
    public UserAccountRepository userAccountRepository(DSLContext dsl) {
        return new JooqUserAccountRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public UserSessionRepository userSessionRepository(DSLContext dsl) {
        return new JooqUserSessionRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public UserDeviceRepository userDeviceRepository(DSLContext dsl) {
        return new JooqUserDeviceRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public AdminAccountRepository adminAccountRepository(DSLContext dsl) {
        return new JooqAdminAccountRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public AdminSessionRepository adminSessionRepository(DSLContext dsl) {
        return new JooqAdminSessionRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public AdminConsoleRepository adminConsoleRepository(DSLContext dsl) {
        return new JooqAdminConsoleRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public CreditRepository creditRepository(DSLContext dsl) {
        return new JooqCreditRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public AssistantRepository assistantRepository(DSLContext dsl) {
        return new JooqAssistantRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public AssistantScheduleRepository assistantScheduleRepository(DSLContext dsl) {
        return new JooqAssistantScheduleRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public AssistantWebhookRepository assistantWebhookRepository(DSLContext dsl) {
        return new JooqAssistantWebhookRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public CoreMemoryRepository coreMemoryRepository(DSLContext dsl) {
        return new JooqCoreMemoryRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentRunRepository agentRunRepository(DSLContext dsl) {
        return new JooqAgentRunRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public ContextRepository contextRepository(DSLContext dsl) {
        return new JooqContextRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public OutboxRepository outboxRepository(DSLContext dsl) {
        return new JooqOutboxRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public ToolApprovalRepository toolApprovalRepository(DSLContext dsl) {
        return new JooqToolApprovalRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public ToolCallRepository toolCallRepository(DSLContext dsl) {
        return new JooqToolCallRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public ProgramStepRepository programStepRepository(DSLContext dsl) {
        return new JooqProgramStepRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public RiskPolicyRepository riskPolicyRepository(DSLContext dsl) {
        return new JooqRiskPolicyRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public AuditEventRepository auditEventRepository(DSLContext dsl) {
        return new JooqAuditEventRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public McpServerRepository mcpServerRepository(DSLContext dsl) {
        return new JooqMcpServerRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public WorkspaceNodeRepository workspaceNodeRepository(DSLContext dsl) {
        return new JooqWorkspaceNodeRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public MediaAssetRepository mediaAssetRepository(DSLContext dsl) {
        return new JooqMediaAssetRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public BrowserSandboxRepository browserSandboxRepository(DSLContext dsl) {
        return new JooqBrowserSandboxRepository(dsl);
    }

    @Bean
    @ConditionalOnMissingBean
    public BrowserTakeoverRepository browserTakeoverRepository(DSLContext dsl) {
        return new JooqBrowserTakeoverRepository(dsl);
    }

    @Bean
    @Primary
    @ConditionalOnMissingBean(ModelCatalogRepository.class)
    public CachedModelCatalogRepository modelCatalogRepository(
            DSLContext dsl,
            ObjectProvider<CacheInvalidationPublisher> invalidationPublisherProvider,
            ObjectProvider<MeterRegistry> meterRegistryProvider) {
        CachedModelCatalogRepository cached = new CachedModelCatalogRepository(
                new JooqModelCatalogRepository(dsl),
                invalidationPublisherProvider.getIfAvailable(),
                Duration.ofSeconds(60),
                Duration.ofMinutes(5));
        cached.bindMetrics(meterRegistryProvider.getIfAvailable());
        return cached;
    }

    @Bean
    @Primary
    @ConditionalOnMissingBean(AssistantTemplateRepository.class)
    public CachedAssistantTemplateRepository assistantTemplateRepository(
            DSLContext dsl,
            ObjectProvider<CacheInvalidationPublisher> invalidationPublisherProvider,
            ObjectProvider<MeterRegistry> meterRegistryProvider) {
        CachedAssistantTemplateRepository cached = new CachedAssistantTemplateRepository(
                new JooqAssistantTemplateRepository(dsl),
                invalidationPublisherProvider.getIfAvailable(),
                Duration.ofMinutes(5));
        cached.bindMetrics(meterRegistryProvider.getIfAvailable());
        return cached;
    }

    @Bean
    @Primary
    @ConditionalOnMissingBean(SystemSettingsRepository.class)
    public CachedSystemSettingsRepository systemSettingsRepository(
            DSLContext dsl,
            ObjectProvider<CacheInvalidationPublisher> invalidationPublisherProvider,
            ObjectMapper mapper) {
        return new CachedSystemSettingsRepository(
                new JooqSystemSettingsRepository(dsl, mapper),
                invalidationPublisherProvider.getIfAvailable(),
                Duration.ofSeconds(60));
    }

    @Bean
    @ConditionalOnMissingBean
    public CreditService creditService(CreditRepository credits, ModelCatalogRepository catalog, Clock clock) {
        return new CreditService(credits, catalog, clock, CreditService.DEFAULT_RESERVATION_TTL);
    }

    @Bean
    @ConditionalOnMissingBean
    public HttpMcpClient httpMcpClient(
            McpServerRepository mcpServerRepository,
            CredentialCipher cipher,
            ObjectMapper mapper) {
        return new HttpMcpClient(mcpServerRepository, cipher, mapper);
    }

    @Bean
    @ConditionalOnMissingBean(PolicyCache.class)
    @ConditionalOnBean(RedisMessageListenerContainer.class)
    public PolicyCache policyCache(
            RiskPolicyRepository riskPolicyRepository,
            ObjectMapper mapper,
            RedisKeys keys,
            RedisMessageListenerContainer listenerContainer) {
        PolicyCache cache = new PolicyCache(riskPolicyRepository, mapper);
        listenerContainer.addMessageListener(
                (msg, pattern) -> cache.reloadFromRepository(),
                new ChannelTopic(keys.riskPolicyChannel()));
        return cache;
    }

    @Bean
    @ConditionalOnMissingBean(name = "yukiCacheInvalidationSubscriber")
    @ConditionalOnBean(RedisMessageListenerContainer.class)
    public ApplicationRunner yukiCacheInvalidationSubscriber(
            RedisMessageListenerContainer listenerContainer,
            RedisKeys keys,
            ObjectProvider<CachedModelCatalogRepository> cachedCatalogProvider,
            ObjectProvider<CachedAssistantTemplateRepository> cachedTemplatesProvider,
            ObjectProvider<CachedSystemSettingsRepository> cachedSettingsProvider,
            ObjectMapper mapper) {
        return args -> listenerContainer.addMessageListener(
                (msg, pattern) -> {
                    String scope = CacheInvalidationPublisher.SCOPE_ALL;
                    try {
                        JsonNode node = mapper.readTree(new String(msg.getBody(), StandardCharsets.UTF_8));
                        if (node.has("scope")) {
                            scope = node.get("scope").asString();
                        }
                    } catch (RuntimeException ex) {
                        log.warn("Failed to decode cache invalidation message; invalidating all local caches: {}",
                                ex.getMessage());
                    }
                    CachedModelCatalogRepository cachedCatalog = cachedCatalogProvider.getIfAvailable();
                    if (cachedCatalog != null && (CacheInvalidationPublisher.SCOPE_ALL.equals(scope)
                            || CacheInvalidationPublisher.SCOPE_MODEL_CATALOG.equals(scope))) {
                        cachedCatalog.invalidateLocal();
                    }
                    CachedAssistantTemplateRepository cachedTemplates = cachedTemplatesProvider.getIfAvailable();
                    if (cachedTemplates != null && (CacheInvalidationPublisher.SCOPE_ALL.equals(scope)
                            || CacheInvalidationPublisher.SCOPE_ASSISTANT_TEMPLATES.equals(scope))) {
                        cachedTemplates.invalidateLocal();
                    }
                    CachedSystemSettingsRepository cachedSettings = cachedSettingsProvider.getIfAvailable();
                    if (cachedSettings != null && (CacheInvalidationPublisher.SCOPE_ALL.equals(scope)
                            || CacheInvalidationPublisher.SCOPE_SYSTEM_SETTINGS.equals(scope))) {
                        cachedSettings.invalidateLocal();
                    }
                },
                new ChannelTopic(keys.cacheInvalidateChannel()));
    }
}
