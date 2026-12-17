package app.maltese.yuki.api.config;

import app.maltese.yuki.agent.billing.CreditService;
import app.maltese.yuki.agent.context.ContextItemCodec;
import app.maltese.yuki.api.admin.AdminConsoleService;
import app.maltese.yuki.api.analytics.AdminOverviewService;
import app.maltese.yuki.api.assistant.AssistantService;
import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.api.auth.JwtService;
import app.maltese.yuki.api.auth.PasswordHasher;
import app.maltese.yuki.api.cache.CacheInvalidationPublisher;
import app.maltese.yuki.api.cache.CachedAssistantTemplateRepository;
import app.maltese.yuki.api.cache.CachedModelCatalogRepository;
import app.maltese.yuki.api.cache.CachedSystemSettingsRepository;
import app.maltese.yuki.api.conversation.ApiRunCancellationPort;
import app.maltese.yuki.api.desktop.DesktopControlService;
import app.maltese.yuki.api.desktop.RedisDesktopTicketStore;
import app.maltese.yuki.api.mcp.McpServerService;
import app.maltese.yuki.api.media.MediaService;
import app.maltese.yuki.api.risk.RiskPolicyService;
import app.maltese.yuki.api.schedule.ScheduleService;
import app.maltese.yuki.api.webhook.WebhookService;
import app.maltese.yuki.api.ws.ApiWsEventPublisher;
import app.maltese.yuki.api.ws.UserWsHub;
import app.maltese.yuki.api.ws.YukiWebSocketHandler;
import app.maltese.yuki.audit.PolicyCache;
import app.maltese.yuki.audit.clickhouse.ClickHouseAnalyticsRepository;
import app.maltese.yuki.audit.clickhouse.ClickHouseConfig;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.account.AdminAccountRepository;
import app.maltese.yuki.domain.account.AdminSessionRepository;
import app.maltese.yuki.domain.account.UserAccountRepository;
import app.maltese.yuki.domain.account.UserDeviceRepository;
import app.maltese.yuki.domain.account.UserSessionRepository;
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
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.desktop.DesktopProvider;
import app.maltese.yuki.domain.desktop.DesktopSandboxRepository;
import app.maltese.yuki.domain.desktop.DesktopTicketStore;
import app.maltese.yuki.domain.llm.RateLimitPort;
import app.maltese.yuki.domain.mcp.McpServerRepository;
import app.maltese.yuki.domain.media.MediaAssetRepository;
import app.maltese.yuki.domain.media.MediaStoragePort;
import app.maltese.yuki.domain.memory.CoreMemoryRepository;
import app.maltese.yuki.domain.memory.EpisodicMemoryRepository;
import app.maltese.yuki.domain.memory.EpochSummaryRepository;
import app.maltese.yuki.domain.memory.MemoryGraphPort;
import app.maltese.yuki.domain.outbox.OutboxRepository;
import app.maltese.yuki.domain.settings.SystemSettingsRepository;
import app.maltese.yuki.domain.telemetry.AnalyticsQueryRepository;
import app.maltese.yuki.domain.tool.ToolApprovalRepository;
import app.maltese.yuki.domain.tool.ToolRegistry;
import app.maltese.yuki.domain.workspace.ObjectStoragePort;
import app.maltese.yuki.domain.workspace.WorkspaceFileSystem;
import app.maltese.yuki.domain.workspace.WorkspaceNodeRepository;
import app.maltese.yuki.execution.desktop.DesktopConfig;
import app.maltese.yuki.execution.desktop.DesktopTools;
import app.maltese.yuki.execution.desktop.DesktopWorkspaceSyncService;
import app.maltese.yuki.execution.desktop.DisabledDesktopProvider;
import app.maltese.yuki.execution.desktop.E2bDesktopProvider;
import app.maltese.yuki.execution.desktop.E2bHttpClient;
import app.maltese.yuki.execution.mcp.HttpMcpClient;
import app.maltese.yuki.execution.media.InMemoryMediaStorage;
import app.maltese.yuki.execution.media.S3MediaStorage;
import app.maltese.yuki.execution.memory.MemoryTools;
import app.maltese.yuki.execution.search.TavilySearchTool;
import app.maltese.yuki.execution.subagent.SpawnSubagentTool;
import app.maltese.yuki.execution.tool.DefaultToolRegistry;
import app.maltese.yuki.execution.tool.SendMessageTool;
import app.maltese.yuki.execution.workspace.InMemoryObjectStorage;
import app.maltese.yuki.execution.workspace.ManagedWorkspaceFileSystem;
import app.maltese.yuki.execution.workspace.S3ObjectStorage;
import app.maltese.yuki.execution.workspace.WorkspaceTools;
import app.maltese.yuki.persistence.JooqAdminAccountRepository;
import app.maltese.yuki.persistence.JooqAdminConsoleRepository;
import app.maltese.yuki.persistence.JooqAdminSessionRepository;
import app.maltese.yuki.persistence.JooqAgentRunRepository;
import app.maltese.yuki.persistence.JooqAssistantRepository;
import app.maltese.yuki.persistence.JooqAssistantScheduleRepository;
import app.maltese.yuki.persistence.JooqAssistantTemplateRepository;
import app.maltese.yuki.persistence.JooqAssistantWebhookRepository;
import app.maltese.yuki.persistence.JooqAuditEventRepository;
import app.maltese.yuki.persistence.JooqContextRepository;
import app.maltese.yuki.persistence.JooqCoreMemoryRepository;
import app.maltese.yuki.persistence.JooqCreditRepository;
import app.maltese.yuki.persistence.JooqDesktopSandboxRepository;
import app.maltese.yuki.persistence.JooqEpisodicMemoryRepository;
import app.maltese.yuki.persistence.JooqEpochSummaryRepository;
import app.maltese.yuki.persistence.JooqMcpServerRepository;
import app.maltese.yuki.persistence.JooqMediaAssetRepository;
import app.maltese.yuki.persistence.JooqModelCatalogRepository;
import app.maltese.yuki.persistence.JooqOutboxRepository;
import app.maltese.yuki.persistence.JooqRiskPolicyRepository;
import app.maltese.yuki.persistence.JooqSystemSettingsRepository;
import app.maltese.yuki.persistence.JooqToolApprovalRepository;
import app.maltese.yuki.persistence.JooqUserAccountRepository;
import app.maltese.yuki.persistence.JooqUserDeviceRepository;
import app.maltese.yuki.persistence.JooqUserSessionRepository;
import app.maltese.yuki.persistence.JooqWorkspaceNodeRepository;
import io.micrometer.core.instrument.MeterRegistry;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;

@Configuration
public class ApiCoreConfig {

    @Bean
    public Clock systemClock() {
        return Clock.systemUTC();
    }

    @Bean
    public RedisKeys redisKeys(@Value("${yuki.env:development}") String env) {
        return RedisKeys.of(env);
    }

    @Bean
    public CredentialCipher credentialCipher(
            @Value("${yuki.security.credential-key}") String base64Key,
            @Value("${yuki.security.key-version:v1}") String keyVersion) {
        return CredentialCipher.fromBase64(base64Key, keyVersion);
    }

    @Bean
    public PasswordHasher passwordHasher() {
        return new PasswordHasher();
    }

    @Bean
    public JwtService jwtService(
            @Value("${yuki.auth.jwt-secret}") String secret,
            @Value("${yuki.auth.access-ttl-seconds:3600}") long accessTtlSeconds,
            @Value("${yuki.auth.refresh-ttl-seconds:2592000}") long refreshTtlSeconds,
            ObjectMapper mapper,
            Clock clock) {
        return new JwtService(
                secret,
                Duration.ofSeconds(accessTtlSeconds),
                Duration.ofSeconds(refreshTtlSeconds),
                mapper,
                clock);
    }

    @Bean
    public UserAccountRepository userAccountRepository(DSLContext dsl) {
        return new JooqUserAccountRepository(dsl);
    }

    @Bean
    public UserSessionRepository userSessionRepository(DSLContext dsl) {
        return new JooqUserSessionRepository(dsl);
    }

    @Bean
    public UserDeviceRepository userDeviceRepository(DSLContext dsl) {
        return new JooqUserDeviceRepository(dsl);
    }

    @Bean
    public AdminAccountRepository adminAccountRepository(DSLContext dsl) {
        return new JooqAdminAccountRepository(dsl);
    }

    @Bean
    public CacheInvalidationPublisher cacheInvalidationPublisher(
            StringRedisTemplate redis,
            RedisKeys keys,
            ObjectMapper mapper) {
        return new CacheInvalidationPublisher(redis, keys, mapper);
    }

    @Bean
    public CachedModelCatalogRepository modelCatalogRepository(
            DSLContext dsl,
            CacheInvalidationPublisher invalidationPublisher,
            ObjectProvider<MeterRegistry> meterRegistryProvider) {
        CachedModelCatalogRepository cached = new CachedModelCatalogRepository(
                new JooqModelCatalogRepository(dsl),
                invalidationPublisher,
                Duration.ofSeconds(60),
                Duration.ofMinutes(5));
        cached.bindMetrics(meterRegistryProvider.getIfAvailable());
        return cached;
    }

    @Bean
    public CreditRepository creditRepository(DSLContext dsl) {
        return new JooqCreditRepository(dsl);
    }

    @Bean
    public AssistantRepository assistantRepository(DSLContext dsl) {
        return new JooqAssistantRepository(dsl);
    }

    @Bean
    public CachedAssistantTemplateRepository assistantTemplateRepository(
            DSLContext dsl,
            ObjectProvider<MeterRegistry> meterRegistryProvider) {
        CachedAssistantTemplateRepository cached = new CachedAssistantTemplateRepository(
                new JooqAssistantTemplateRepository(dsl),
                Duration.ofMinutes(5));
        cached.bindMetrics(meterRegistryProvider.getIfAvailable());
        return cached;
    }

    @Bean
    public CachedSystemSettingsRepository systemSettingsRepository(
            DSLContext dsl,
            CacheInvalidationPublisher invalidationPublisher,
            ObjectMapper mapper) {
        return new CachedSystemSettingsRepository(
                new JooqSystemSettingsRepository(dsl, mapper),
                invalidationPublisher,
                Duration.ofSeconds(60));
    }

    @Bean
    public AdminSessionRepository adminSessionRepository(DSLContext dsl) {
        return new JooqAdminSessionRepository(dsl);
    }

    @Bean
    public ApplicationRunner apiCacheInvalidationSubscriber(
            RedisMessageListenerContainer listenerContainer,
            RedisKeys keys,
            CachedModelCatalogRepository cachedCatalog,
            CachedAssistantTemplateRepository cachedTemplates,
            CachedSystemSettingsRepository cachedSettings,
            ObjectMapper mapper) {
        return args -> listenerContainer.addMessageListener(
                (msg, pattern) -> {
                    String scope = CacheInvalidationPublisher.SCOPE_ALL;
                    try {
                        JsonNode node = mapper.readTree(new String(msg.getBody(), StandardCharsets.UTF_8));
                        if (node.has("scope")) {
                            scope = node.get("scope").asString();
                        }
                    } catch (RuntimeException ignored) {
                    }
                    if (CacheInvalidationPublisher.SCOPE_ALL.equals(scope)
                            || CacheInvalidationPublisher.SCOPE_MODEL_CATALOG.equals(scope)) {
                        cachedCatalog.invalidateLocal();
                    }
                    if (CacheInvalidationPublisher.SCOPE_ALL.equals(scope)
                            || CacheInvalidationPublisher.SCOPE_ASSISTANT_TEMPLATES.equals(scope)) {
                        cachedTemplates.invalidateLocal();
                    }
                    if (CacheInvalidationPublisher.SCOPE_ALL.equals(scope)
                            || CacheInvalidationPublisher.SCOPE_SYSTEM_SETTINGS.equals(scope)) {
                        cachedSettings.invalidateLocal();
                    }
                },
                new ChannelTopic(keys.cacheInvalidateChannel()));
    }

    @Bean
    public AssistantScheduleRepository assistantScheduleRepository(DSLContext dsl) {
        return new JooqAssistantScheduleRepository(dsl);
    }

    @Bean
    public AssistantWebhookRepository assistantWebhookRepository(DSLContext dsl) {
        return new JooqAssistantWebhookRepository(dsl);
    }

    @Bean
    public CoreMemoryRepository coreMemoryRepository(DSLContext dsl) {
        return new JooqCoreMemoryRepository(dsl);
    }

    @Bean
    public EpisodicMemoryRepository episodicMemoryRepository(DSLContext dsl) {
        return new JooqEpisodicMemoryRepository(dsl);
    }

    @Bean
    public EpochSummaryRepository epochSummaryRepository(DSLContext dsl) {
        return new JooqEpochSummaryRepository(dsl);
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
    public AgentRunRepository agentRunRepository(DSLContext dsl) {
        return new JooqAgentRunRepository(dsl);
    }

    @Bean
    public ContextRepository contextRepository(DSLContext dsl) {
        return new JooqContextRepository(dsl);
    }

    @Bean
    public OutboxRepository outboxRepository(DSLContext dsl) {
        return new JooqOutboxRepository(dsl);
    }

    @Bean
    public ToolApprovalRepository toolApprovalRepository(DSLContext dsl) {
        return new JooqToolApprovalRepository(dsl);
    }

    @Bean
    public RiskPolicyRepository riskPolicyRepository(DSLContext dsl) {
        return new JooqRiskPolicyRepository(dsl);
    }

    @Bean
    public AuditEventRepository auditEventRepository(DSLContext dsl) {
        return new JooqAuditEventRepository(dsl);
    }

    @Bean
    public McpServerRepository mcpServerRepository(DSLContext dsl) {
        return new JooqMcpServerRepository(dsl);
    }

    @Bean
    public PolicyCache apiPolicyCache(
            RiskPolicyRepository riskPolicyRepository,
            ObjectMapper mapper,
            RedisKeys keys,
            RedisMessageListenerContainer listenerContainer) {
        PolicyCache cache = new PolicyCache(riskPolicyRepository, mapper);
        listenerContainer.addMessageListener(
                (msg, pattern) -> cache.reloadFromRepository(),
                new org.springframework.data.redis.listener.ChannelTopic(keys.riskPolicyChannel()));
        return cache;
    }

    @Bean
    @ConditionalOnProperty(name = "yuki.clickhouse.enabled", havingValue = "true")
    public ClickHouseAnalyticsRepository clickHouseAnalyticsRepository(
            @Value("${yuki.clickhouse.endpoint:http://localhost:8123}") String endpoint,
            @Value("${yuki.clickhouse.database:yuki}") String database,
            @Value("${yuki.clickhouse.username:yuki}") String username,
            @Value("${yuki.clickhouse.password:yukipassword}") String password,
            ObjectMapper mapper) {
        return new ClickHouseAnalyticsRepository(
                new ClickHouseConfig(endpoint, database, username, password,
                        Duration.ofSeconds(5), Duration.ofSeconds(15)),
                mapper);
    }

    @Bean
    public AdminConsoleRepository adminConsoleRepository(DSLContext dsl) {
        return new JooqAdminConsoleRepository(dsl);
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

    @Bean
    public HttpMcpClient apiHttpMcpClient(
            McpServerRepository mcpServerRepository,
            CredentialCipher cipher,
            ObjectMapper mapper) {
        return new HttpMcpClient(mcpServerRepository, cipher, mapper);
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
    public WorkspaceNodeRepository workspaceNodeRepository(DSLContext dsl) {
        return new JooqWorkspaceNodeRepository(dsl);
    }

    @Bean
    public MediaAssetRepository mediaAssetRepository(DSLContext dsl) {
        return new JooqMediaAssetRepository(dsl);
    }

    @Bean
    public MediaStoragePort apiMediaStorage(
            @Value("${yuki.workspace.storage:s3}") String storageMode,
            @Value("${yuki.s3.endpoint:http://localhost:9000}") String endpoint,
            @Value("${yuki.s3.public-endpoint:${yuki.s3.endpoint:http://localhost:9000}}") String publicEndpoint,
            @Value("${yuki.s3.region:us-east-1}") String region,
            @Value("${yuki.s3.access-key:yuki}") String accessKey,
            @Value("${yuki.s3.secret-key:yukirustfssecret}") String secretKey,
            @Value("${yuki.s3.bucket:yuki-data}") String bucket) {
        if ("memory".equalsIgnoreCase(storageMode)) {
            return new InMemoryMediaStorage();
        }
        return new S3MediaStorage(endpoint, publicEndpoint, region, accessKey, secretKey, bucket);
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
    public ObjectStoragePort apiObjectStorage(
            @Value("${yuki.workspace.storage:s3}") String storageMode,
            @Value("${yuki.s3.endpoint:http://localhost:9000}") String endpoint,
            @Value("${yuki.s3.region:us-east-1}") String region,
            @Value("${yuki.s3.access-key:yuki}") String accessKey,
            @Value("${yuki.s3.secret-key:yukirustfssecret}") String secretKey,
            @Value("${yuki.s3.bucket:yuki-workspaces}") String bucket) {
        if ("memory".equalsIgnoreCase(storageMode)) {
            return new InMemoryObjectStorage();
        }
        return new S3ObjectStorage(endpoint, region, accessKey, secretKey, bucket);
    }

    @Bean
    public WsEventPublisher apiWsEventPublisher(
            StringRedisTemplate redis,
            RedisKeys keys,
            ObjectMapper mapper,
            Clock clock) {
        return new ApiWsEventPublisher(redis, keys, mapper, clock);
    }

    @Bean
    public WorkspaceFileSystem workspaceFileSystem(
            WorkspaceNodeRepository repository,
            ObjectStoragePort objectStorage) {
        return new ManagedWorkspaceFileSystem(repository, objectStorage);
    }

    @Bean
    public ToolRegistry apiToolRegistry(
            AssistantRepository assistantRepository,
            CoreMemoryRepository coreMemoryRepository,
            ContextRepository contextRepository,
            WsEventPublisher wsPublisher,
            OutboxRepository outboxRepository,
            WorkspaceFileSystem workspaceFileSystem,
            ModelCatalogRepository catalog,
            CredentialCipher cipher,
            DesktopProvider desktopProvider,
            @Value("${yuki.tavily.api-key:}") String fallbackTavilyKey,
            @Value("${yuki.tavily.endpoint:https://api.tavily.com/search}") String fallbackTavilyEndpoint,
            ObjectMapper mapper) {
        DefaultToolRegistry registry = new DefaultToolRegistry();
        registry.register(new SendMessageTool(assistantRepository, wsPublisher, outboxRepository, mapper));
        WorkspaceTools.registerAll(registry, workspaceFileSystem, mapper);
        MemoryTools.registerAll(registry, coreMemoryRepository, MemoryGraphPort.noop(), contextRepository, mapper);
        registry.register(new SpawnSubagentTool(mapper));
        if (desktopProvider != null && desktopProvider.isEnabled()) {
            DesktopTools.createAll(desktopProvider, workspaceFileSystem, mapper).forEach(registry::register);
        }
        registry.register(new TavilySearchTool(() -> {
            ModelProvider search = catalog.findDefaultEnabledProvider("search").orElse(null);
            if (search != null && search.hasApiKey()) {
                try {
                    String key = cipher.decrypt(new EncryptedSecret(search.apiKeyEnc(), search.keyVersion()));
                    int timeout = 30;
                    int cacheTtl = 600;
                    try {
                        JsonNode extra = mapper.readTree(search.extraConfig().raw());
                        if (extra.has("timeoutSeconds") && extra.get("timeoutSeconds").isNumber()) {
                            timeout = extra.get("timeoutSeconds").asInt();
                        }
                        if (extra.has("cacheTtlSeconds") && extra.get("cacheTtlSeconds").isNumber()) {
                            cacheTtl = extra.get("cacheTtlSeconds").asInt();
                        }
                    } catch (RuntimeException ignored) {
                    }
                    return new TavilySearchTool.TavilyConfig(key, search.baseUrl(), timeout, cacheTtl);
                } catch (RuntimeException ignored) {
                }
            }
            return new TavilySearchTool.TavilyConfig(fallbackTavilyKey, fallbackTavilyEndpoint, 20, 0);
        }, null, mapper));
        return registry;
    }

    @Bean
    public DesktopSandboxRepository desktopSandboxRepository(DSLContext dsl) {
        return new JooqDesktopSandboxRepository(dsl);
    }

    @Bean
    public DesktopTicketStore desktopTicketStore(
            StringRedisTemplate redis,
            RedisKeys keys,
            ObjectMapper mapper,
            Clock clock) {
        return new RedisDesktopTicketStore(redis, keys, mapper, clock);
    }

    @Bean
    public DesktopConfig apiDesktopConfig(
            @Value("${yuki.desktop.enabled:false}") boolean enabled,
            @Value("${yuki.desktop.mode:e2b}") String mode,
            @Value("${yuki.desktop.gateway-base-url:ws://127.0.0.1:8085}") String gatewayBaseUrl,
            @Value("${yuki.desktop.e2b.api-base-url:https://api.e2b.app}") String e2bApiBaseUrl,
            @Value("${yuki.desktop.e2b.api-key:}") String e2bApiKey,
            @Value("${yuki.desktop.e2b.template-id:yuki-desktop-v1}") String e2bTemplateId,
            @Value("${yuki.desktop.e2b.sandbox-domain:e2b.app}") String e2bSandboxDomain,
            @Value("${yuki.desktop.local.daemon-base-url:http://127.0.0.1:6080}") String localDaemonBaseUrl,
            @Value("${yuki.desktop.local.traffic-token:}") String localTrafficToken,
            @Value("${yuki.desktop.local.vnc-password:yukivnc8}") String localVncPassword,
            @Value("${yuki.desktop.sandbox-timeout-seconds:900}") long sandboxTimeoutSeconds,
            @Value("${yuki.desktop.ticket-ttl-seconds:600}") long ticketTtlSeconds,
            @Value("${yuki.desktop.proxy-url:}") String proxyUrl,
            @Value("${yuki.desktop.restic.enabled:false}") boolean resticEnabled,
            @Value("${yuki.desktop.restic.s3-endpoint:${yuki.s3.endpoint:http://localhost:9000}}") String resticEndpoint,
            @Value("${yuki.desktop.restic.bucket:${yuki.s3.bucket:yuki-data}}") String resticBucket,
            @Value("${yuki.desktop.restic.access-key:${yuki.s3.access-key:rustfsadmin}}") String resticAccessKey,
            @Value("${yuki.desktop.restic.secret-key:${yuki.s3.secret-key:rustfsadmin}}") String resticSecretKey,
            @Value("${yuki.desktop.restic.key-prefix:desktop-backups}") String resticKeyPrefix) {
        return new DesktopConfig(
                enabled,
                mode,
                gatewayBaseUrl,
                e2bApiBaseUrl,
                e2bApiKey,
                e2bTemplateId,
                e2bSandboxDomain,
                localDaemonBaseUrl,
                localTrafficToken,
                localVncPassword,
                Duration.ofSeconds(sandboxTimeoutSeconds),
                Duration.ofSeconds(ticketTtlSeconds),
                proxyUrl,
                new DesktopConfig.ResticConfig(
                        resticEnabled,
                        resticEndpoint,
                        resticBucket,
                        resticAccessKey,
                        resticSecretKey,
                        resticKeyPrefix));
    }

    @Bean
    public DesktopProvider desktopProvider(
            DesktopConfig config,
            DesktopSandboxRepository sandboxRepository,
            DesktopTicketStore ticketStore,
            CredentialCipher cipher,
            WorkspaceFileSystem workspaceFileSystem,
            ObjectMapper mapper,
            Clock clock) {
        if (!config.enabled()) {
            return new DisabledDesktopProvider();
        }
        E2bHttpClient e2bClient = config.isLocalMode()
                ? null
                : new E2bHttpClient(config.e2bApiBaseUrl(), config.e2bApiKey(), config.e2bSandboxDomain(), null, mapper);
        DesktopWorkspaceSyncService syncService = e2bClient == null
                ? null
                : new DesktopWorkspaceSyncService(workspaceFileSystem, e2bClient);
        return new E2bDesktopProvider(config, sandboxRepository, ticketStore, cipher, e2bClient, syncService, clock);
    }

    @Bean
    public DesktopControlService desktopControlService(
            AssistantRepository assistantRepository,
            DesktopProvider desktopProvider) {
        return new DesktopControlService(assistantRepository, desktopProvider);
    }

    @Bean
    public RunCancellationPort apiRunCancellationPort(StringRedisTemplate redis, RedisKeys keys) {
        return new ApiRunCancellationPort(redis, keys);
    }

    @Bean
    public ContextItemCodec contextItemCodec(ObjectMapper mapper) {
        return new ContextItemCodec(mapper);
    }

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
    public CreditService creditService(CreditRepository credits, ModelCatalogRepository catalog, Clock clock) {
        return new CreditService(credits, catalog, clock, CreditService.DEFAULT_RESERVATION_TTL);
    }

    @Bean
    public AuthService authService(
            UserAccountRepository users,
            UserSessionRepository sessions,
            UserDeviceRepository devices,
            AdminAccountRepository admins,
            AdminSessionRepository adminSessions,
            CreditRepository credits,
            PasswordHasher passwordHasher,
            JwtService jwtService,
            CredentialCipher cipher,
            StringRedisTemplate redis,
            RedisKeys redisKeys,
            ObjectMapper mapper,
            Clock clock) {
        return new AuthService(
                users, sessions, devices, admins, adminSessions, credits, passwordHasher,
                jwtService, cipher, redis, redisKeys, mapper, clock);
    }

    @Bean
    @Primary
    public RedisMessageListenerContainer wsRedisListenerContainer(RedisConnectionFactory connectionFactory) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        return container;
    }

    @Bean
    public UserWsHub userWsHub(RedisKeys keys, RedisMessageListenerContainer wsRedisListenerContainer) {
        return new UserWsHub(keys, wsRedisListenerContainer);
    }

    @Bean
    public YukiWebSocketHandler yukiWebSocketHandler(
            AuthService authService,
            AssistantService assistantService,
            UserWsHub hub,
            ObjectMapper mapper,
            Clock clock) {
        return new YukiWebSocketHandler(authService, assistantService, hub, mapper, clock);
    }

    @Bean
    public ApplicationRunner bootstrapAdminRunner(
            AuthService authService,
            @Value("${YUKI_BOOTSTRAP_ADMIN_EMAIL:}") String email,
            @Value("${YUKI_BOOTSTRAP_ADMIN_PASSWORD:}") String password) {
        return args -> authService.bootstrapAdminIfEmpty(email, password);
    }
}
