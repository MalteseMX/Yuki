package app.maltese.yuki.worker.config;

import app.maltese.yuki.agent.billing.BillingLlmClient;
import app.maltese.yuki.agent.billing.CreditService;
import app.maltese.yuki.agent.context.ContextAssembler;
import app.maltese.yuki.agent.context.ContextCompactor;
import app.maltese.yuki.agent.context.ContextItemCodec;
import app.maltese.yuki.agent.context.ReminderBuilder;
import app.maltese.yuki.agent.llm.OpenAiResponsesClient;
import app.maltese.yuki.agent.llm.ResilientLlmGateway;
import app.maltese.yuki.agent.loop.AgentLoopEngine;
import app.maltese.yuki.agent.memory.EpochSummaryService;
import app.maltese.yuki.agent.memory.MemoryCurator;
import app.maltese.yuki.agent.safety.LlmToolReviewer;
import app.maltese.yuki.agent.telemetry.TelemetryLlmClient;
import app.maltese.yuki.audit.PolicyCache;
import app.maltese.yuki.audit.archive.PayloadSanitizer;
import app.maltese.yuki.audit.archive.RustFsArchiveWriter;
import app.maltese.yuki.audit.clickhouse.ClickHouseConfig;
import app.maltese.yuki.audit.clickhouse.ClickHouseTelemetryWriter;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.account.UserAccountRepository;
import app.maltese.yuki.domain.account.UserDeviceRepository;
import app.maltese.yuki.domain.agent.AgentRunRepository;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.CoreMemoryDeltaProvider;
import app.maltese.yuki.domain.agent.MediaHydrator;
import app.maltese.yuki.domain.agent.RunCancellationPort;
import app.maltese.yuki.domain.agent.WsEventPublisher;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.assistant.AssistantScheduleRepository;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.audit.RiskPolicyRepository;
import app.maltese.yuki.domain.billing.CreditRepository;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.catalog.ProviderModel;
import app.maltese.yuki.domain.desktop.DesktopProvider;
import app.maltese.yuki.domain.desktop.DesktopSandboxRepository;
import app.maltese.yuki.domain.desktop.DesktopTicketStore;
import app.maltese.yuki.domain.llm.LlmClient;
import app.maltese.yuki.domain.llm.RateLimitPort;
import app.maltese.yuki.domain.mcp.McpServerRepository;
import app.maltese.yuki.domain.media.MediaAssetRepository;
import app.maltese.yuki.domain.media.MediaStoragePort;
import app.maltese.yuki.domain.memory.CoreMemoryRepository;
import app.maltese.yuki.domain.memory.EmbeddingPort;
import app.maltese.yuki.domain.memory.EpisodicMemoryRepository;
import app.maltese.yuki.domain.memory.EpochSummaryRepository;
import app.maltese.yuki.domain.memory.MemorySearchPort;
import app.maltese.yuki.domain.memory.SummaryChunker;
import app.maltese.yuki.domain.outbox.OutboxRepository;
import app.maltese.yuki.domain.settings.SystemSettings;
import app.maltese.yuki.domain.settings.SystemSettingsRepository;
import app.maltese.yuki.domain.shared.ReasoningEffort;
import app.maltese.yuki.domain.telemetry.TelemetryPublisher;
import app.maltese.yuki.domain.tool.ProgramRuntimeClient;
import app.maltese.yuki.domain.tool.ProgramStepRepository;
import app.maltese.yuki.domain.tool.ToolApprovalRepository;
import app.maltese.yuki.domain.tool.ToolAvcEvaluator;
import app.maltese.yuki.domain.tool.ToolCallRepository;
import app.maltese.yuki.domain.tool.ToolDispatcher;
import app.maltese.yuki.domain.tool.ToolRegistry;
import app.maltese.yuki.domain.tool.ToolReviewer;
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
import app.maltese.yuki.execution.media.StorageMediaHydrator;
import app.maltese.yuki.execution.memory.MemoryTools;
import app.maltese.yuki.execution.ptc.GrpcJsRuntimeClient;
import app.maltese.yuki.execution.ptc.ProgramJournal;
import app.maltese.yuki.execution.ptc.RunCodeTool;
import app.maltese.yuki.execution.search.TavilySearchTool;
import app.maltese.yuki.execution.subagent.SpawnSubagentTool;
import app.maltese.yuki.execution.tool.DefaultToolDispatcher;
import app.maltese.yuki.execution.tool.DefaultToolRegistry;
import app.maltese.yuki.execution.tool.SendMessageTool;
import app.maltese.yuki.execution.workspace.InMemoryObjectStorage;
import app.maltese.yuki.execution.workspace.ManagedWorkspaceFileSystem;
import app.maltese.yuki.execution.workspace.S3ObjectStorage;
import app.maltese.yuki.execution.workspace.WorkspaceTools;
import app.maltese.yuki.memory.CoreMemoryDeltaService;
import app.maltese.yuki.memory.ElasticsearchMemoryClient;
import app.maltese.yuki.memory.EmbeddingCachePort;
import app.maltese.yuki.memory.HybridMemoryRetriever;
import app.maltese.yuki.memory.MarkdownSummaryChunker;
import app.maltese.yuki.memory.OpenAiEmbeddingClient;
import app.maltese.yuki.persistence.JooqAgentRunRepository;
import app.maltese.yuki.persistence.JooqAssistantRepository;
import app.maltese.yuki.persistence.JooqAssistantScheduleRepository;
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
import app.maltese.yuki.persistence.JooqProgramStepRepository;
import app.maltese.yuki.persistence.JooqRiskPolicyRepository;
import app.maltese.yuki.persistence.JooqSystemSettingsRepository;
import app.maltese.yuki.persistence.JooqToolApprovalRepository;
import app.maltese.yuki.persistence.JooqToolCallRepository;
import app.maltese.yuki.persistence.JooqUserAccountRepository;
import app.maltese.yuki.persistence.JooqUserDeviceRepository;
import app.maltese.yuki.persistence.JooqWorkspaceNodeRepository;
import app.maltese.yuki.worker.cache.WorkerCachedModelCatalogRepository;
import app.maltese.yuki.worker.cache.WorkerCachedSystemSettingsRepository;
import app.maltese.yuki.worker.desktop.IdleDesktopReaper;
import app.maltese.yuki.worker.desktop.RedisDesktopTicketStore;
import app.maltese.yuki.worker.memory.RedisEmbeddingCache;
import app.maltese.yuki.worker.observability.OtelTemporalContextPropagator;
import app.maltese.yuki.worker.observability.YukiMetrics;
import app.maltese.yuki.worker.push.ExpoPushDeliveryClient;
import app.maltese.yuki.worker.push.PushDeliveryClient;
import app.maltese.yuki.worker.stream.RedisRunCancellationPort;
import app.maltese.yuki.worker.stream.RedisWsEventPublisher;
import app.maltese.yuki.worker.telemetry.ClickHouseTelemetrySinkConsumer;
import app.maltese.yuki.worker.telemetry.KafkaTelemetryPublisher;
import app.maltese.yuki.worker.temporal.AssistantLoopActivities;
import app.maltese.yuki.worker.temporal.AssistantLoopActivitiesImpl;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

@Configuration
public class WorkerCoreConfig {

    @Bean
    public Clock workerClock() {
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
    public CreditRepository creditRepository(DSLContext dsl) {
        return new JooqCreditRepository(dsl);
    }

    @Bean
    public UserAccountRepository userAccountRepository(DSLContext dsl) {
        return new JooqUserAccountRepository(dsl);
    }

    @Bean
    public UserDeviceRepository userDeviceRepository(DSLContext dsl) {
        return new JooqUserDeviceRepository(dsl);
    }

    @Bean
    public AssistantRepository assistantRepository(DSLContext dsl) {
        return new JooqAssistantRepository(dsl);
    }

    @Bean
    public AssistantScheduleRepository assistantScheduleRepository(DSLContext dsl) {
        return new JooqAssistantScheduleRepository(dsl);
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
    public OutboxRepository outboxRepository(DSLContext dsl) {
        return new JooqOutboxRepository(dsl);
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
    public YukiMetrics yukiMetrics(ObjectProvider<MeterRegistry> meterRegistryProvider) {
        return new YukiMetrics(meterRegistryProvider.getIfAvailable());
    }

    @Bean
    public WorkerCachedModelCatalogRepository modelCatalogRepository(
            DSLContext dsl,
            ObjectProvider<MeterRegistry> meterRegistryProvider) {
        WorkerCachedModelCatalogRepository cached = new WorkerCachedModelCatalogRepository(
                new JooqModelCatalogRepository(dsl),
                Duration.ofSeconds(60),
                Duration.ofMinutes(5));
        cached.bindMetrics(meterRegistryProvider.getIfAvailable());
        return cached;
    }

    @Bean
    public WorkerCachedSystemSettingsRepository systemSettingsRepository(DSLContext dsl, ObjectMapper mapper) {
        return new WorkerCachedSystemSettingsRepository(
                new JooqSystemSettingsRepository(dsl, mapper),
                Duration.ofSeconds(60));
    }

    @Bean
    public ApplicationRunner workerCacheInvalidationSubscriber(
            org.springframework.data.redis.listener.RedisMessageListenerContainer listenerContainer,
            RedisKeys keys,
            WorkerCachedModelCatalogRepository cachedCatalog,
            WorkerCachedSystemSettingsRepository cachedSettings,
            ObjectMapper mapper) {
        return args -> listenerContainer.addMessageListener(
                (msg, pattern) -> {
                    String scope = "all";
                    try {
                        JsonNode node = mapper.readTree(new String(msg.getBody(), StandardCharsets.UTF_8));
                        if (node.has("scope")) {
                            scope = node.get("scope").asString();
                        }
                    } catch (RuntimeException ignored) {
                    }
                    if ("all".equals(scope) || "model_catalog".equals(scope)) {
                        cachedCatalog.invalidateLocal();
                    }
                    if ("all".equals(scope) || "system_settings".equals(scope)) {
                        cachedSettings.invalidateLocal();
                    }
                },
                new org.springframework.data.redis.listener.ChannelTopic(keys.cacheInvalidateChannel()));
    }

    @Bean
    public TelemetryPublisher workerTelemetryPublisher(
            @Value("${yuki.kafka.telemetry.enabled:false}") boolean enabled,
            ObjectProvider<KafkaTemplate<String, String>> kafkaProvider,
            ObjectProvider<Tracer> tracerProvider,
            ObjectMapper mapper) {
        if (!enabled) {
            return TelemetryPublisher.noop();
        }
        KafkaTemplate<String, String> kafka = kafkaProvider.getIfAvailable();
        if (kafka == null) {
            return TelemetryPublisher.noop();
        }
        return new KafkaTelemetryPublisher(kafka, mapper, tracerProvider.getIfAvailable());
    }

    @Bean
    @ConditionalOnProperty(name = "yuki.clickhouse.enabled", havingValue = "true")
    public ClickHouseTelemetryWriter clickHouseTelemetryWriter(
            @Value("${yuki.clickhouse.endpoint:http://localhost:8123}") String endpoint,
            @Value("${yuki.clickhouse.database:yuki}") String database,
            @Value("${yuki.clickhouse.username:yuki}") String username,
            @Value("${yuki.clickhouse.password:yukipassword}") String password,
            ObjectMapper mapper) {
        return new ClickHouseTelemetryWriter(
                new ClickHouseConfig(endpoint, database, username, password,
                        Duration.ofSeconds(5), Duration.ofSeconds(15)),
                mapper);
    }

    @Bean
    @ConditionalOnProperty(name = "yuki.clickhouse.enabled", havingValue = "true")
    public RustFsArchiveWriter rustFsArchiveWriter(
            ObjectStoragePort storage,
            @Value("${yuki.s3.bucket:yuki-data}") String bucket,
            ObjectMapper mapper) {
        return new RustFsArchiveWriter(storage, bucket, new PayloadSanitizer(mapper));
    }

    @Bean
    @ConditionalOnProperty(name = "yuki.clickhouse.enabled", havingValue = "true")
    public ClickHouseTelemetrySinkConsumer clickHouseTelemetrySinkConsumer(
            ClickHouseTelemetryWriter writer,
            ObjectProvider<RustFsArchiveWriter> archiveWriterProvider,
            ObjectProvider<KafkaTemplate<String, String>> kafkaProvider,
            YukiMetrics metrics,
            ObjectMapper mapper,
            Clock clock,
            @Value("${yuki.telemetry.sink.batch-size:200}") int batchSize) {
        return new ClickHouseTelemetrySinkConsumer(
                writer,
                archiveWriterProvider.getIfAvailable(),
                kafkaProvider.getIfAvailable(),
                metrics,
                mapper,
                clock,
                batchSize);
    }

    @Bean
    public ToolApprovalRepository toolApprovalRepository(DSLContext dsl) {
        return new JooqToolApprovalRepository(dsl);
    }

    @Bean
    public CreditService creditService(CreditRepository credits, ModelCatalogRepository catalog, Clock clock) {
        return new CreditService(credits, catalog, clock, CreditService.DEFAULT_RESERVATION_TTL);
    }

    @Bean
    @ConditionalOnMissingBean
    public RateLimitPort workerRateLimitPort() {
        return new RateLimitPort() {
            @Override
            public LimitDecision tryAcquire(
                    String scope, String id, int rpmLimit, long tpmLimit, long estimatedTokens) {
                return new LimitDecision(true, rpmLimit, tpmLimit, 0L);
            }

            @Override
            public void reconcileTokens(String scope, String id, long tokenDelta) {
            }
        };
    }

    @Bean
    public LlmClient workerLlmClient(
            ModelCatalogRepository catalog,
            CredentialCipher cipher,
            RateLimitPort rateLimitPort,
            CreditService creditService,
            TelemetryPublisher telemetryPublisher,
            YukiMetrics metrics,
            ObjectMapper mapper,
            Clock clock,
            @Value("${yuki.llm.request-timeout-seconds:600}") long timeoutSeconds,
            @Value("${yuki.telemetry.archive-raw-payloads:true}") boolean archiveRawPayloads) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
        Duration timeout = Duration.ofSeconds(timeoutSeconds);
        ResilientLlmGateway.ProviderClientFactory factory = (provider, apiKey) ->
                new OpenAiResponsesClient(provider.baseUrl(), apiKey, httpClient, mapper, timeout);
        ResilientLlmGateway gateway = new ResilientLlmGateway(catalog, cipher, factory, rateLimitPort, null);
        BillingLlmClient billed = new BillingLlmClient(gateway, creditService, mapper);
        return new TelemetryLlmClient(
                billed, telemetryPublisher, creditService, mapper, archiveRawPayloads,
                metrics::recordLlmSpan, clock);
    }

    @Bean
    public WsEventPublisher wsEventPublisher(
            StringRedisTemplate redis,
            RedisKeys keys,
            ObjectMapper mapper,
            Clock clock) {
        return new RedisWsEventPublisher(redis, keys, mapper, clock);
    }

    @Bean
    public RunCancellationPort runCancellationPort(StringRedisTemplate redis, RedisKeys keys) {
        return new RedisRunCancellationPort(redis, keys);
    }

    @Bean
    public MediaAssetRepository mediaAssetRepository(DSLContext dsl) {
        return new JooqMediaAssetRepository(dsl);
    }

    @Bean
    public MediaStoragePort workerMediaStorage(
            @Value("${yuki.workspace.storage:s3}") String storageMode,
            @Value("${yuki.s3.endpoint:http://localhost:9000}") String endpoint,
            @Value("${yuki.s3.public-endpoint:${yuki.s3.endpoint:http://localhost:9000}}") String publicEndpoint,
            @Value("${yuki.s3.region:us-east-1}") String region,
            @Value("${yuki.s3.access-key:rustfsadmin}") String accessKey,
            @Value("${yuki.s3.secret-key:rustfsadmin}") String secretKey,
            @Value("${yuki.s3.bucket:yuki-data}") String bucket) {
        if ("memory".equalsIgnoreCase(storageMode)) {
            return new InMemoryMediaStorage();
        }
        return new S3MediaStorage(endpoint, publicEndpoint, region, accessKey, secretKey, bucket);
    }

    @Bean
    @ConditionalOnMissingBean
    public MediaHydrator mediaHydrator(MediaAssetRepository mediaAssets, MediaStoragePort mediaStorage) {
        return new StorageMediaHydrator(mediaAssets, mediaStorage);
    }

    @Bean
    public EmbeddingCachePort embeddingCachePort(StringRedisTemplate redis, RedisKeys keys) {
        return new RedisEmbeddingCache(redis, keys);
    }

    @Bean
    public EmbeddingPort embeddingPort(
            ModelCatalogRepository catalog,
            SystemSettingsRepository settingsRepo,
            CredentialCipher cipher,
            @Value("${yuki.embedding.base-url:}") String fallbackBaseUrl,
            @Value("${yuki.embedding.api-key:}") String fallbackApiKey,
            @Value("${yuki.embedding.model:text-embedding-3-small}") String fallbackModel,
            @Value("${yuki.embedding.dims:1536}") int fallbackDims,
            EmbeddingCachePort cache) {
        return new OpenAiEmbeddingClient(() -> {
            SystemSettings settings = settingsRepo.load();
            String model = (settings.embeddingModel() != null && !settings.embeddingModel().isBlank())
                    ? settings.embeddingModel()
                    : fallbackModel;
            int dims = fallbackDims > 0 ? fallbackDims : 1536;
            ModelProvider matchedProvider = null;
            List<ProviderModel> embeddingModels = catalog.listModels(null, "embedding", true);
            for (ProviderModel pm : embeddingModels) {
                if (pm.modelId().equals(model)) {
                    if (pm.embeddingDimensions() > 0) {
                        dims = pm.embeddingDimensions();
                    }
                    matchedProvider = catalog.findProviderById(pm.providerId()).orElse(null);
                    break;
                }
            }
            if (matchedProvider == null || !matchedProvider.enabled() || !matchedProvider.hasApiKey()) {
                matchedProvider = catalog.findDefaultEnabledProvider("llm").orElse(null);
            }
            if (matchedProvider != null && matchedProvider.hasApiKey()) {
                try {
                    String key = cipher.decrypt(new EncryptedSecret(matchedProvider.apiKeyEnc(), matchedProvider.keyVersion()));
                    return new OpenAiEmbeddingClient.EmbeddingConfig(matchedProvider.baseUrl(), key, model, dims);
                } catch (RuntimeException ignored) {
                }
            }
            if (fallbackApiKey == null || fallbackApiKey.isBlank()) {
                return null;
            }
            return new OpenAiEmbeddingClient.EmbeddingConfig(fallbackBaseUrl, fallbackApiKey, model, dims);
        }, cache);
    }

    @Bean
    public ElasticsearchMemoryClient elasticsearchMemoryClient(
            @Value("${yuki.elasticsearch.enabled:false}") boolean enabled,
            @Value("${yuki.elasticsearch.url:http://localhost:9200}") String url,
            @Value("${yuki.elasticsearch.username:}") String username,
            @Value("${yuki.elasticsearch.password:}") String password) {
        if (!enabled || url == null || url.isBlank()) {
            return null;
        }
        return new ElasticsearchMemoryClient(url, username, password);
    }

    @Bean
    public MemorySearchPort memorySearchPort(
            ObjectProvider<ElasticsearchMemoryClient> esClientProvider,
            EmbeddingPort embeddingPort,
            EpisodicMemoryRepository episodicRepo,
            EpochSummaryRepository summaryRepo,
            ContextRepository contextRepo) {
        return new HybridMemoryRetriever(
                esClientProvider.getIfAvailable(), embeddingPort, episodicRepo, summaryRepo, contextRepo);
    }

    @Bean
    public SummaryChunker summaryChunker() {
        return new MarkdownSummaryChunker();
    }

    @Bean
    public CoreMemoryDeltaProvider coreMemoryDeltaProvider(CoreMemoryRepository coreMemoryRepository) {
        return new CoreMemoryDeltaService(coreMemoryRepository);
    }

    @Bean
    public MemoryCurator memoryCurator(
            LlmClient llmClient,
            AssistantRepository assistants,
            ContextRepository contexts,
            CoreMemoryRepository coreMemory,
            EpisodicMemoryRepository episodicMemory,
            OutboxRepository outbox,
            ObjectMapper mapper) {
        return new MemoryCurator(llmClient, assistants, contexts, coreMemory, episodicMemory, outbox, mapper);
    }

    @Bean
    public EpochSummaryService epochSummaryService(
            LlmClient llmClient,
            AssistantRepository assistants,
            ContextRepository contexts,
            EpochSummaryRepository summaries,
            SummaryChunker chunker,
            OutboxRepository outbox,
            ObjectMapper mapper) {
        return new EpochSummaryService(llmClient, assistants, contexts, summaries, chunker, outbox, mapper);
    }

    @Bean
    public PushDeliveryClient pushDeliveryClient(
            @Value("${yuki.push.enabled:false}") boolean enabled,
            @Value("${yuki.push.expo-url:https://exp.host/--/api/v2/push/send}") String expoUrl,
            @Value("${yuki.push.expo-access-token:}") String accessToken,
            ObjectMapper mapper) {
        if (!enabled) {
            return PushDeliveryClient.noop();
        }
        return new ExpoPushDeliveryClient(expoUrl, accessToken, mapper);
    }

    @Bean
    public WorkspaceNodeRepository workspaceNodeRepository(DSLContext dsl) {
        return new JooqWorkspaceNodeRepository(dsl);
    }

    @Bean
    public ToolCallRepository toolCallRepository(DSLContext dsl) {
        return new JooqToolCallRepository(dsl);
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
    public ProgramStepRepository programStepRepository(DSLContext dsl) {
        return new JooqProgramStepRepository(dsl);
    }

    @Bean
    public McpServerRepository mcpServerRepository(DSLContext dsl) {
        return new JooqMcpServerRepository(dsl);
    }

    @Bean
    @Primary
    public org.springframework.data.redis.listener.RedisMessageListenerContainer workerRedisListenerContainer(
            org.springframework.data.redis.connection.RedisConnectionFactory connectionFactory) {
        org.springframework.data.redis.listener.RedisMessageListenerContainer container =
                new org.springframework.data.redis.listener.RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        return container;
    }

    @Bean
    public PolicyCache workerPolicyCache(
            RiskPolicyRepository riskPolicyRepository,
            ObjectMapper mapper,
            RedisKeys keys,
            org.springframework.data.redis.listener.RedisMessageListenerContainer listenerContainer) {
        PolicyCache cache = new PolicyCache(riskPolicyRepository, mapper);
        listenerContainer.addMessageListener(
                (msg, pattern) -> cache.reloadFromRepository(),
                new org.springframework.data.redis.listener.ChannelTopic(keys.riskPolicyChannel()));
        return cache;
    }

    @Bean
    public ToolReviewer workerToolReviewer(
            LlmClient llmClient,
            SystemSettingsRepository settingsRepo,
            @Value("${yuki.safety.reviewer-model:gpt-4.1-mini}") String fallbackReviewerModel,
            ObjectMapper mapper) {
        return new LlmToolReviewer(
                llmClient,
                () -> {
                    String m = settingsRepo.load().reviewerModel();
                    return (m == null || m.isBlank()) ? fallbackReviewerModel : m;
                },
                () -> parseEffort(settingsRepo.load().reviewerReasoningEffort()),
                mapper);
    }

    private static ReasoningEffort parseEffort(String raw) {
        if (raw == null || raw.isBlank() || "off".equalsIgnoreCase(raw) || "none".equalsIgnoreCase(raw)) {
            return ReasoningEffort.NONE;
        }
        try {
            return ReasoningEffort.fromWire(raw.trim().toLowerCase());
        } catch (IllegalArgumentException ex) {
            return ReasoningEffort.NONE;
        }
    }

    @Bean
    public HttpMcpClient workerHttpMcpClient(
            McpServerRepository mcpServerRepository,
            CredentialCipher cipher,
            ObjectMapper mapper) {
        return new HttpMcpClient(mcpServerRepository, cipher, mapper);
    }

    @Bean
    public ProgramJournal programJournal(
            ProgramStepRepository stepRepository,
            ToolCallRepository toolCallRepository) {
        return new ProgramJournal(stepRepository, toolCallRepository);
    }

    @Bean
    public ProgramRuntimeClient programRuntimeClient(
            @Value("${yuki.ptc.enabled:false}") boolean enabled,
            @Value("${yuki.ptc.js-runtime-address:localhost:50055}") String target,
            ObjectProvider<Tracer> tracerProvider) {
        if (!enabled) {
            return null;
        }
        return new GrpcJsRuntimeClient(
                target,
                () -> OtelTemporalContextPropagator.currentTraceparent(tracerProvider.getIfAvailable()));
    }

    @Bean
    public ObjectStoragePort workerObjectStorage(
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
    public WorkspaceFileSystem workerWorkspaceFileSystem(
            WorkspaceNodeRepository repository,
            ObjectStoragePort storage) {
        return new ManagedWorkspaceFileSystem(repository, storage);
    }

    @Bean
    public DesktopSandboxRepository workerDesktopSandboxRepository(DSLContext dsl) {
        return new JooqDesktopSandboxRepository(dsl);
    }

    @Bean
    public DesktopTicketStore workerDesktopTicketStore(
            StringRedisTemplate redis,
            RedisKeys keys,
            ObjectMapper mapper,
            Clock clock) {
        return new RedisDesktopTicketStore(redis, keys, mapper, clock);
    }

    @Bean
    public DesktopConfig workerDesktopConfig(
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
    public DesktopProvider workerDesktopProvider(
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
    @ConditionalOnProperty(name = "yuki.desktop.enabled", havingValue = "true")
    public IdleDesktopReaper idleDesktopReaper(
            DesktopSandboxRepository sandboxRepository,
            DesktopProvider desktopProvider,
            DesktopConfig config,
            @Value("${yuki.desktop.reaper-batch-limit:50}") int batchLimit,
            Clock clock) {
        return new IdleDesktopReaper(sandboxRepository, desktopProvider, config.sandboxTimeout(), batchLimit, clock);
    }

    @Bean
    public ToolRegistry workerToolRegistry(
            AssistantRepository assistantRepository,
            CoreMemoryRepository coreMemoryRepository,
            MemorySearchPort memorySearchPort,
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
        MemoryTools.registerAll(registry, coreMemoryRepository, memorySearchPort, mapper);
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
    public ToolDispatcher workerToolDispatcher(
            ToolRegistry registry,
            ToolCallRepository toolCallRepository,
            ObjectProvider<ToolAvcEvaluator> avcEvaluator,
            ObjectProvider<ToolReviewer> reviewer,
            ToolApprovalRepository approvalRepository,
            AssistantRepository assistantRepository,
            WsEventPublisher wsPublisher,
            AuditEventRepository auditRepository,
            HttpMcpClient mcpClient,
            ObjectProvider<ProgramRuntimeClient> programRuntimeClientProvider,
            ProgramJournal programJournal,
            TelemetryPublisher telemetryPublisher,
            YukiMetrics metrics,
            ObjectMapper mapper) {
        DefaultToolDispatcher dispatcher = new DefaultToolDispatcher(
                registry,
                toolCallRepository,
                avcEvaluator.getIfAvailable(),
                reviewer.getIfAvailable(),
                approvalRepository,
                assistantRepository,
                wsPublisher,
                auditRepository,
                mcpClient,
                mapper,
                telemetryPublisher,
                metrics::recordToolCall);
        ProgramRuntimeClient ptcClient = programRuntimeClientProvider.getIfAvailable();
        if (ptcClient != null && registry instanceof DefaultToolRegistry mutableRegistry) {
            mutableRegistry.register(new RunCodeTool(ptcClient, programJournal, registry, () -> dispatcher, mapper));
        }
        return dispatcher;
    }

    @Bean
    public ContextItemCodec contextItemCodec(ObjectMapper mapper) {
        return new ContextItemCodec(mapper);
    }

    @Bean
    public ContextAssembler contextAssembler(
            ContextRepository contextRepository,
            ContextItemCodec codec,
            MediaHydrator mediaHydrator) {
        return new ContextAssembler(contextRepository, codec, mediaHydrator);
    }

    @Bean
    public ReminderBuilder reminderBuilder(CoreMemoryDeltaProvider coreMemoryDeltaProvider) {
        return new ReminderBuilder(coreMemoryDeltaProvider);
    }

    @Bean
    public ContextCompactor contextCompactor(
            LlmClient llmClient,
            ContextRepository contextRepository,
            AssistantRepository assistantRepository,
            CoreMemoryDeltaProvider coreMemoryDeltaProvider,
            ContextItemCodec codec,
            SystemSettingsRepository systemSettingsRepository) {
        return new ContextCompactor(
                llmClient, contextRepository, assistantRepository, coreMemoryDeltaProvider, codec,
                systemSettingsRepository);
    }

    @Bean
    public AgentLoopEngine agentLoopEngine(
            AssistantRepository assistantRepository,
            UserAccountRepository userAccountRepository,
            AgentRunRepository agentRunRepository,
            ContextRepository contextRepository,
            ContextAssembler contextAssembler,
            ReminderBuilder reminderBuilder,
            ContextCompactor contextCompactor,
            LlmClient llmClient,
            ToolDispatcher toolDispatcher,
            WsEventPublisher wsPublisher,
            RunCancellationPort cancellationPort,
            ContextItemCodec codec,
            ObjectMapper mapper,
            Clock clock,
            SystemSettingsRepository systemSettingsRepository,
            ModelCatalogRepository modelCatalogRepository) {
        return new AgentLoopEngine(
                assistantRepository,
                userAccountRepository,
                agentRunRepository,
                contextRepository,
                contextAssembler,
                reminderBuilder,
                contextCompactor,
                llmClient,
                toolDispatcher,
                wsPublisher,
                cancellationPort,
                codec,
                mapper,
                clock,
                systemSettingsRepository,
                modelCatalogRepository);
    }

    @Bean
    public AssistantLoopActivities assistantLoopActivities(
            AgentLoopEngine engine,
            AgentRunRepository agentRunRepository,
            AssistantRepository assistantRepository,
            ContextAssembler contextAssembler,
            ContextCompactor contextCompactor,
            WsEventPublisher wsPublisher,
            RunCancellationPort cancellationPort,
            ObjectMapper mapper,
            SystemSettingsRepository systemSettingsRepository) {
        return new AssistantLoopActivitiesImpl(
                engine,
                agentRunRepository,
                assistantRepository,
                contextAssembler,
                contextCompactor,
                wsPublisher,
                cancellationPort,
                mapper,
                systemSettingsRepository);
    }
}
