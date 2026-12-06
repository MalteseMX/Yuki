package app.maltese.yuki.agent.llm;

import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.catalog.NewModelPrice;
import app.maltese.yuki.domain.catalog.NewModelProvider;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.llm.LlmRequest;
import app.maltese.yuki.domain.llm.LlmResponse;
import app.maltese.yuki.domain.llm.LlmStreamListener;
import app.maltese.yuki.domain.llm.RateLimitPort;
import app.maltese.yuki.domain.shared.ReasoningEffort;
import app.maltese.yuki.domain.shared.TokenUsage;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResilientLlmGatewayTest {

    private static CredentialCipher testCipher() {
        byte[] key = new byte[32];
        for (int i = 0; i < 32; i++) {
            key[i] = (byte) (i + 7);
        }
        return new CredentialCipher(key, "v1");
    }

    private static ModelProvider provider(String name, int priority, CredentialCipher cipher, int rpm, long tpm) {
        EncryptedSecret enc = cipher.encrypt("sk-" + name);
        return new ModelProvider(
                UUID.randomUUID(), name, "openai_responses", "https://" + name + ".example/v1",
                enc.ciphertext(), enc.keyVersion(), 100, priority, true, rpm, tpm, Instant.now(), Instant.now());
    }

    private static LlmRequest sampleReq() {
        return new LlmRequest(
                "gpt-5.2", "sys", List.of(LlmInputItem.userText("hello")), List.of(),
                512, ReasoningEffort.LOW, "", true, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), 1, "chat", true, "idem-1");
    }

    @Test
    void opensCircuitAfterRetryableFailuresAndFailsOverToBackup() {
        CredentialCipher cipher = testCipher();
        ModelProvider primary = provider("primary", 10, cipher, 0, 0);
        ModelProvider backup = provider("backup", 20, cipher, 60, 100_000);

        AtomicInteger primaryCalls = new AtomicInteger();
        AtomicInteger backupCalls = new AtomicInteger();
        AtomicLong reconciledDelta = new AtomicLong();

        RateLimitPort limiter = new RateLimitPort() {
            @Override
            public LimitDecision tryAcquire(String scope, String id, int rpmLimit, long tpmLimit, long estimatedTokens) {
                return new LimitDecision(true, rpmLimit - 1, tpmLimit - estimatedTokens, 0);
            }

            @Override
            public void reconcileTokens(String scope, String id, long tokenDelta) {
                reconciledDelta.set(tokenDelta);
            }
        };

        CircuitBreakerConfig cbCfg = CircuitBreakerConfig.custom()
                .slidingWindowSize(2)
                .minimumNumberOfCalls(2)
                .failureRateThreshold(50.0f)
                .waitDurationInOpenState(Duration.ofMinutes(5))
                .recordException(ex -> ex instanceof LlmGatewayException g && g.retryable())
                .build();

        ResilientLlmGateway gateway = new ResilientLlmGateway(
                stubCatalog(List.of(primary, backup)),
                cipher,
                (p, key) -> (req, listener) -> {
                    if (p.id().equals(primary.id())) {
                        primaryCalls.incrementAndGet();
                        throw new LlmGatewayException("upstream 503", 503, true);
                    }
                    backupCalls.incrementAndGet();
                    return new LlmResponse("resp-backup", List.of(), new TokenUsage(100, 0, 50, 0), 10, 50);
                },
                limiter,
                cbCfg);

        // First 2 requests hit primary (both fail -> circuit opens) and succeed on backup.
        assertThat(gateway.streamResponse(sampleReq(), LlmStreamListener.NOOP).responseId()).isEqualTo("resp-backup");
        assertThat(gateway.streamResponse(sampleReq(), LlmStreamListener.NOOP).responseId()).isEqualTo("resp-backup");
        assertThat(gateway.circuitState(primary)).isEqualTo(CircuitBreaker.State.OPEN);

        // Third request skips primary completely because circuit is OPEN!
        assertThat(gateway.streamResponse(sampleReq(), LlmStreamListener.NOOP).responseId()).isEqualTo("resp-backup");
        assertThat(primaryCalls.get()).isEqualTo(2);
        assertThat(backupCalls.get()).isEqualTo(3);
        assertThat(reconciledDelta.get()).isNotZero();
    }

    @Test
    void doesNotFailOverOnNonRetryableClientError() {
        CredentialCipher cipher = testCipher();
        ModelProvider primary = provider("primary", 10, cipher, 0, 0);
        ModelProvider backup = provider("backup", 20, cipher, 0, 0);
        AtomicInteger backupCalls = new AtomicInteger();

        ResilientLlmGateway gateway = new ResilientLlmGateway(
                stubCatalog(List.of(primary, backup)),
                cipher,
                (p, key) -> (req, listener) -> {
                    if (p.id().equals(primary.id())) {
                        throw new LlmGatewayException("invalid request schema", 400, false);
                    }
                    backupCalls.incrementAndGet();
                    return new LlmResponse("resp", List.of(), TokenUsage.ZERO, 1, 2);
                },
                null,
                null);

        assertThatThrownBy(() -> gateway.streamResponse(sampleReq(), LlmStreamListener.NOOP))
                .isInstanceOf(LlmGatewayException.class)
                .matches(e -> ((LlmGatewayException) e).statusCode() == 400);
        assertThat(backupCalls.get()).isZero();
    }

    private static ModelCatalogRepository stubCatalog(List<ModelProvider> providers) {
        return new ModelCatalogRepository() {
            @Override
            public ModelProvider createProvider(NewModelProvider provider) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Optional<ModelProvider> findProviderById(UUID id) {
                return providers.stream().filter(p -> p.id().equals(id)).findFirst();
            }

            @Override
            public List<ModelProvider> listEnabledProviders() {
                return providers;
            }

            @Override
            public List<ModelProvider> listAllProviders() {
                return providers;
            }

            @Override
            public ModelProvider updateProviderEnabled(UUID id, boolean enabled) {
                throw new UnsupportedOperationException();
            }

            @Override
            public ModelPrice createPrice(NewModelPrice price) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Optional<ModelPrice> findActivePrice(String modelName, Instant asOf) {
                return Optional.empty();
            }
        };
    }
}
