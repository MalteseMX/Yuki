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
import app.maltese.yuki.domain.tool.ToolDispatcher;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.tool.ToolSpec;
import app.maltese.yuki.persistence.JooqAgentRunRepository;
import app.maltese.yuki.persistence.JooqContextRepository;
import app.maltese.yuki.persistence.JooqConversationRepository;
import app.maltese.yuki.persistence.JooqCreditRepository;
import app.maltese.yuki.persistence.JooqModelCatalogRepository;
import app.maltese.yuki.persistence.JooqUserAccountRepository;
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
    @ConditionalOnMissingBean
    public ToolDispatcher fallbackToolDispatcher() {
        return new ToolDispatcher() {
            @Override
            public List<ToolSpec> listAvailableTools(UUID userId, String agentRole) {
                return List.of();
            }

            @Override
            public ToolResult execute(ToolExecContext context, String toolName, String argumentsJson, int callIndexInRun) {
                return ToolResult.failed("Tool dispatcher not configured for tool: " + toolName);
            }
        };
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
