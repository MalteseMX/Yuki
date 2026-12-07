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
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.account.UserAccountRepository;
import app.maltese.yuki.domain.agent.AgentRunRepository;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.CoreMemoryDeltaProvider;
import app.maltese.yuki.domain.agent.MediaHydrator;
import app.maltese.yuki.domain.agent.RunCancellationPort;
import app.maltese.yuki.domain.agent.RunEventPublisher;
import app.maltese.yuki.domain.billing.CreditRepository;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.conversation.ConversationRepository;
import app.maltese.yuki.domain.llm.LlmClient;
import app.maltese.yuki.domain.llm.RateLimitPort;
import app.maltese.yuki.domain.tool.ToolAvcEvaluator;
import app.maltese.yuki.domain.tool.ToolCallRepository;
import app.maltese.yuki.domain.tool.ToolDispatcher;
import app.maltese.yuki.domain.tool.ToolRegistry;
import app.maltese.yuki.domain.tool.ToolReviewer;
import app.maltese.yuki.domain.workspace.ObjectStoragePort;
import app.maltese.yuki.domain.workspace.WorkspaceFileSystem;
import app.maltese.yuki.domain.workspace.WorkspaceNodeRepository;
import app.maltese.yuki.execution.tool.DefaultToolDispatcher;
import app.maltese.yuki.execution.tool.DefaultToolRegistry;
import app.maltese.yuki.execution.workspace.InMemoryObjectStorage;
import app.maltese.yuki.execution.workspace.ManagedWorkspaceFileSystem;
import app.maltese.yuki.execution.workspace.S3ObjectStorage;
import app.maltese.yuki.execution.workspace.WorkspaceTools;
import app.maltese.yuki.persistence.JooqAgentRunRepository;
import app.maltese.yuki.persistence.JooqContextRepository;
import app.maltese.yuki.persistence.JooqConversationRepository;
import app.maltese.yuki.persistence.JooqCreditRepository;
import app.maltese.yuki.persistence.JooqModelCatalogRepository;
import app.maltese.yuki.persistence.JooqToolCallRepository;
import app.maltese.yuki.persistence.JooqUserAccountRepository;
import app.maltese.yuki.persistence.JooqWorkspaceNodeRepository;
import org.springframework.beans.factory.ObjectProvider;
import app.maltese.yuki.worker.stream.RedisRunCancellationPort;
import app.maltese.yuki.worker.stream.RedisRunEventPublisher;
import app.maltese.yuki.worker.temporal.ConversationLoopActivities;
import app.maltese.yuki.worker.temporal.ConversationLoopActivitiesImpl;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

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
    public ConversationRepository conversationRepository(DSLContext dsl) {
        return new JooqConversationRepository(dsl);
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
    public ModelCatalogRepository modelCatalogRepository(DSLContext dsl) {
        return new JooqModelCatalogRepository(dsl);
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
            ObjectMapper mapper,
            @Value("${yuki.llm.request-timeout-seconds:600}") long timeoutSeconds) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
        Duration timeout = Duration.ofSeconds(timeoutSeconds);
        ResilientLlmGateway.ProviderClientFactory factory = (provider, apiKey) ->
                new OpenAiResponsesClient(provider.baseUrl(), apiKey, httpClient, mapper, timeout);
        ResilientLlmGateway gateway = new ResilientLlmGateway(catalog, cipher, factory, rateLimitPort, null);
        return new BillingLlmClient(gateway, creditService, mapper);
    }

    @Bean
    public RunEventPublisher runEventPublisher(StringRedisTemplate redis, RedisKeys keys) {
        return new RedisRunEventPublisher(redis, keys);
    }

    @Bean
    public RunCancellationPort runCancellationPort(StringRedisTemplate redis, RedisKeys keys) {
        return new RedisRunCancellationPort(redis, keys);
    }

    @Bean
    @ConditionalOnMissingBean
    public MediaHydrator mediaHydrator() {
        return MediaHydrator.empty();
    }

    @Bean
    @ConditionalOnMissingBean
    public CoreMemoryDeltaProvider coreMemoryDeltaProvider() {
        return CoreMemoryDeltaProvider.empty();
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
            ObjectStoragePort storage,
            RunEventPublisher eventPublisher,
            ObjectMapper mapper) {
        return new ManagedWorkspaceFileSystem(repository, storage, eventPublisher, mapper);
    }

    @Bean
    public ToolRegistry workerToolRegistry(WorkspaceFileSystem workspaceFileSystem, ObjectMapper mapper) {
        DefaultToolRegistry registry = new DefaultToolRegistry();
        WorkspaceTools.registerAll(registry, workspaceFileSystem, mapper);
        return registry;
    }

    @Bean
    public ToolDispatcher workerToolDispatcher(
            ToolRegistry registry,
            ToolCallRepository toolCallRepository,
            ObjectProvider<ToolAvcEvaluator> avcEvaluator,
            ObjectProvider<ToolReviewer> reviewer,
            RunEventPublisher eventPublisher,
            ObjectMapper mapper) {
        return new DefaultToolDispatcher(
                registry,
                toolCallRepository,
                avcEvaluator.getIfAvailable(),
                reviewer.getIfAvailable(),
                eventPublisher,
                mapper);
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
            ConversationRepository conversationRepository,
            CoreMemoryDeltaProvider coreMemoryDeltaProvider,
            ContextItemCodec codec) {
        return new ContextCompactor(llmClient, contextRepository, conversationRepository, coreMemoryDeltaProvider, codec);
    }

    @Bean
    public AgentLoopEngine agentLoopEngine(
            ConversationRepository conversationRepository,
            UserAccountRepository userAccountRepository,
            AgentRunRepository agentRunRepository,
            ContextRepository contextRepository,
            ContextAssembler contextAssembler,
            ReminderBuilder reminderBuilder,
            ContextCompactor contextCompactor,
            LlmClient llmClient,
            ToolDispatcher toolDispatcher,
            RunEventPublisher eventPublisher,
            RunCancellationPort cancellationPort,
            ContextItemCodec codec,
            ObjectMapper mapper,
            Clock clock) {
        return new AgentLoopEngine(
                conversationRepository,
                userAccountRepository,
                agentRunRepository,
                contextRepository,
                contextAssembler,
                reminderBuilder,
                contextCompactor,
                llmClient,
                toolDispatcher,
                eventPublisher,
                cancellationPort,
                codec,
                mapper,
                clock);
    }

    @Bean
    public ConversationLoopActivities conversationLoopActivities(
            AgentLoopEngine engine,
            AgentRunRepository agentRunRepository,
            ConversationRepository conversationRepository,
            ContextAssembler contextAssembler,
            ContextCompactor contextCompactor,
            RunEventPublisher eventPublisher,
            RunCancellationPort cancellationPort,
            ObjectMapper mapper) {
        return new ConversationLoopActivitiesImpl(
                engine,
                agentRunRepository,
                conversationRepository,
                contextAssembler,
                contextCompactor,
                eventPublisher,
                cancellationPort,
                mapper);
    }
}
