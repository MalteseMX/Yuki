package app.maltese.yuki.agent.llm;

import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.common.crypto.TokenEstimator;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.catalog.ProviderModel;
import app.maltese.yuki.domain.llm.LlmClient;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.llm.LlmRequest;
import app.maltese.yuki.domain.llm.LlmResponse;
import app.maltese.yuki.domain.llm.LlmStreamListener;
import app.maltese.yuki.domain.llm.RateLimitPort;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Multi-provider LLM routing gateway with per-provider Resilience4j circuit breaking,
 * RPM/TPM distributed rate-limit enforcement, and automatic failover across enabled providers.
 */
public final class ResilientLlmGateway implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(ResilientLlmGateway.class);

    @FunctionalInterface
    public interface ProviderClientFactory {
        LlmClient create(ModelProvider provider, String plaintextApiKey);
    }

    private final ModelCatalogRepository catalog;
    private final CredentialCipher cipher;
    private final ProviderClientFactory clientFactory;
    private final RateLimitPort rateLimiter;
    private final CircuitBreakerRegistry circuitBreakers;

    public ResilientLlmGateway(
            ModelCatalogRepository catalog,
            CredentialCipher cipher,
            ProviderClientFactory clientFactory,
            RateLimitPort rateLimiter,
            CircuitBreakerConfig circuitBreakerConfig) {
        this.catalog = DomainPreconditions.requireNonNull(catalog, "catalog");
        this.cipher = DomainPreconditions.requireNonNull(cipher, "cipher");
        this.clientFactory = DomainPreconditions.requireNonNull(clientFactory, "clientFactory");
        this.rateLimiter = rateLimiter;
        CircuitBreakerConfig cfg = circuitBreakerConfig != null
                ? circuitBreakerConfig
                : defaultCircuitBreakerConfig();
        this.circuitBreakers = CircuitBreakerRegistry.of(cfg);
    }

    public static CircuitBreakerConfig defaultCircuitBreakerConfig() {
        return CircuitBreakerConfig.custom()
                .slidingWindowSize(10)
                .minimumNumberOfCalls(3)
                .failureRateThreshold(50.0f)
                .waitDurationInOpenState(Duration.ofSeconds(30))
                .permittedNumberOfCallsInHalfOpenState(2)
                .recordException(ex -> ex instanceof LlmGatewayException g && g.retryable())
                .build();
    }

    @Override
    public LlmResponse streamResponse(LlmRequest request, LlmStreamListener listener) {
        DomainPreconditions.requireNonNull(request, "request");
        List<ModelProvider> providers = resolveCandidateProviders(request.model());
        if (providers.isEmpty()) {
            throw new LlmGatewayException("no enabled LLM providers configured", 503, true);
        }

        long estimatedTokens = estimateRequestTokens(request);
        RuntimeException lastFailure = null;

        for (ModelProvider provider : providers) {
            if (rateLimiter != null && (provider.rpmLimit() > 0 || provider.tpmLimit() > 0)) {
                RateLimitPort.LimitDecision decision = rateLimiter.tryAcquire(
                        "provider",
                        provider.id().toString(),
                        provider.rpmLimit(),
                        provider.tpmLimit(),
                        estimatedTokens);
                if (!decision.allowed()) {
                    log.warn("LLM provider {} rate limited (retryAfterMs={}), trying next provider",
                            provider.name(), decision.retryAfterMs());
                    lastFailure = new LlmGatewayException(
                            "provider " + provider.name() + " rate limited", 429, true);
                    continue;
                }
            }

            CircuitBreaker cb = circuitBreakers.circuitBreaker("llm-provider-" + provider.id());
            String apiKey = cipher.decrypt(new EncryptedSecret(provider.apiKeyEnc(), provider.keyVersion()));
            LlmClient client = clientFactory.create(provider, apiKey);

            try {
                LlmResponse response = cb.executeSupplier(() -> client.streamResponse(request, listener));
                if (rateLimiter != null && provider.tpmLimit() > 0) {
                    long actualTokens = response.usage().totalTokens();
                    rateLimiter.reconcileTokens("provider", provider.id().toString(), actualTokens - estimatedTokens);
                }
                return response;
            } catch (CallNotPermittedException open) {
                log.warn("Circuit breaker OPEN for LLM provider {}, failing over", provider.name());
                lastFailure = new LlmGatewayException(
                        "provider " + provider.name() + " circuit open", 503, true, open);
            } catch (LlmGatewayException ex) {
                if (rateLimiter != null && provider.tpmLimit() > 0) {
                    rateLimiter.reconcileTokens("provider", provider.id().toString(), -estimatedTokens);
                }
                if (!ex.retryable()) {
                    throw ex;
                }
                log.warn("Retryable error from LLM provider {} (status={}): {}",
                        provider.name(), ex.statusCode(), ex.getMessage());
                lastFailure = ex;
            }
        }

        if (lastFailure instanceof LlmGatewayException g) {
            throw g;
        }
        throw new LlmGatewayException("all enabled LLM providers failed", 503, true, lastFailure);
    }

    private List<ModelProvider> resolveCandidateProviders(String modelId) {
        List<ModelProvider> enabledProviders = catalog.listEnabledProviders();
        if (enabledProviders.isEmpty() || modelId == null || modelId.isBlank()) {
            return enabledProviders;
        }
        List<ProviderModel> enabledModels = catalog.listModels(null, null, true);
        if (enabledModels == null || enabledModels.isEmpty()) {
            return enabledProviders;
        }
        Set<UUID> matchedProviderIds = enabledModels.stream()
                .filter(pm -> pm.enabled() && modelId.equals(pm.modelId()))
                .map(ProviderModel::providerId)
                .collect(Collectors.toSet());
        if (matchedProviderIds.isEmpty()) {
            return enabledProviders;
        }
        List<ModelProvider> matched = enabledProviders.stream()
                .filter(p -> matchedProviderIds.contains(p.id()))
                .toList();
        return matched.isEmpty() ? enabledProviders : matched;
    }

    CircuitBreaker.State circuitState(ModelProvider provider) {
        return circuitBreakers.circuitBreaker("llm-provider-" + provider.id()).getState();
    }

    static long estimateRequestTokens(LlmRequest req) {
        long sum = TokenEstimator.estimateText(req.instructions());
        for (LlmInputItem item : req.input()) {
            for (var p : item.content()) {
                sum += TokenEstimator.estimateText(p.text());
            }
            sum += TokenEstimator.estimateText(item.arguments());
            sum += TokenEstimator.estimateText(item.output());
        }
        return Math.max(1L, sum + Math.min(4096L, req.maxOutputTokens()));
    }
}
