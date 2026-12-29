package app.maltese.yuki.agent.billing;

import app.maltese.yuki.agent.llm.LlmGatewayException;
import app.maltese.yuki.domain.billing.CreditAccount;
import app.maltese.yuki.domain.billing.CreditAccountStatus;
import app.maltese.yuki.domain.billing.CreditLedgerEntry;
import app.maltese.yuki.domain.billing.CreditLedgerKind;
import app.maltese.yuki.domain.billing.CreditRepository;
import app.maltese.yuki.domain.billing.CreditService;
import app.maltese.yuki.domain.billing.CreditReservation;
import app.maltese.yuki.domain.billing.CreditSourceType;
import app.maltese.yuki.domain.billing.ReservationStatus;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.catalog.NewModelPrice;
import app.maltese.yuki.domain.catalog.NewModelProvider;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.llm.LlmRequest;
import app.maltese.yuki.domain.llm.LlmResponse;
import app.maltese.yuki.domain.llm.LlmStreamListener;
import app.maltese.yuki.domain.shared.Money;
import app.maltese.yuki.domain.shared.ReasoningEffort;
import app.maltese.yuki.domain.shared.TokenUsage;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BillingLlmClientTest {

    @Test
    void billableRequestReservesAndSettlesExactUsageCost() {
        AtomicReference<Money> settledCost = new AtomicReference<>();
        AtomicBoolean released = new AtomicBoolean();
        CreditService creditService = new CreditService(
                stubCredits(settledCost, released), stubCatalog());

        BillingLlmClient client = new BillingLlmClient(
                (req, listener) -> new LlmResponse("resp-1", List.of(), new TokenUsage(1000, 0, 500, 0), 5, 20),
                creditService,
                new ObjectMapper());

        LlmRequest req = new LlmRequest(
                "gpt-5.2", "sys", List.of(LlmInputItem.userText("hello")), List.of(),
                1024, ReasoningEffort.LOW, "", true, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), 1, "chat", true, "idem-ok");

        LlmResponse resp = client.streamResponse(req, LlmStreamListener.NOOP);
        assertThat(resp.responseId()).isEqualTo("resp-1");
        assertThat(settledCost.get()).isEqualTo(Money.ofMicros(6_000L));
        assertThat(released.get()).isFalse();
    }

    @Test
    void billableRequestReleasesReservationOnUpstreamFailure() {
        AtomicReference<Money> settledCost = new AtomicReference<>();
        AtomicBoolean released = new AtomicBoolean();
        CreditService creditService = new CreditService(
                stubCredits(settledCost, released), stubCatalog());

        BillingLlmClient client = new BillingLlmClient(
                (req, listener) -> {
                    throw new LlmGatewayException("upstream down", 503, true);
                },
                creditService,
                new ObjectMapper());

        LlmRequest req = new LlmRequest(
                "gpt-5.2", "sys", List.of(LlmInputItem.userText("hello")), List.of(),
                1024, ReasoningEffort.LOW, "", true, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), 1, "chat", true, "idem-fail");

        assertThatThrownBy(() -> client.streamResponse(req, LlmStreamListener.NOOP))
                .isInstanceOf(LlmGatewayException.class);
        assertThat(released.get()).isTrue();
        assertThat(settledCost.get()).isNull();
    }

    @Test
    void nonBillableMaintenanceCallSkipsUserReservation() {
        AtomicReference<Money> settledCost = new AtomicReference<>();
        AtomicBoolean released = new AtomicBoolean();
        CreditRepository failIfCalled = new CreditRepository() {
            @Override
            public CreditAccount ensureAccount(UUID userId) {
                throw new AssertionError("should not touch credit account");
            }

            @Override
            public Optional<CreditAccount> findAccount(UUID userId) {
                throw new AssertionError("should not touch credit account");
            }

            @Override
            public CreditAccount adjust(UUID userId, UUID assistantId, String idempotencyKey, CreditLedgerKind kind,
                                        CreditSourceType sourceType, String productKey, String reason,
                                        Money delta, String usageLinesJson) {
                throw new AssertionError("should not touch credit account");
            }

            @Override
            public CreditReservation reserve(UUID userId, UUID assistantId, String idempotencyKey, UUID runId,
                                             CreditSourceType sourceType, Money amount, Instant expiresAt) {
                throw new AssertionError("non-billable call must not reserve");
            }

            @Override
            public CreditReservation settle(UUID reservationId, String idempotencyKey, CreditSourceType sourceType,
                                            String productKey, String reason, boolean billable, Money actualCost,
                                            String usageLinesJson) {
                throw new AssertionError("non-billable call must not settle");
            }

            @Override
            public CreditReservation release(UUID reservationId) {
                throw new AssertionError("non-billable call must not release");
            }

            @Override
            public int releaseExpiredReservations(Instant now, int batchLimit) {
                return 0;
            }

            @Override
            public List<CreditLedgerEntry> listLedger(UUID userId, CreditSourceType sourceFilter, Long beforeId, int limit) {
                return List.of();
            }
        };

        BillingLlmClient client = new BillingLlmClient(
                (req, listener) -> new LlmResponse("resp-compact", List.of(), new TokenUsage(500, 0, 100, 0), 2, 10),
                new CreditService(failIfCalled, stubCatalog()),
                new ObjectMapper());

        LlmRequest compactReq = new LlmRequest(
                "gpt-5.2", "compact", List.of(LlmInputItem.userText("summarize")), List.of(),
                1024, ReasoningEffort.LOW, "", false, UUID.randomUUID(), UUID.randomUUID(),
                null, 0, "compact", false, "idem-compact");

        assertThat(client.streamResponse(compactReq, LlmStreamListener.NOOP).responseId())
                .isEqualTo("resp-compact");
        assertThat(settledCost.get()).isNull();
        assertThat(released.get()).isFalse();
    }

    private static ModelCatalogRepository stubCatalog() {
        ModelPrice price = new ModelPrice(
                UUID.randomUUID(), "gpt-5.2", 2_000_000L, 500_000L, 8_000_000L, Instant.EPOCH, Instant.EPOCH);
        return new ModelCatalogRepository() {
            @Override
            public ModelProvider createProvider(NewModelProvider provider) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Optional<ModelProvider> findProviderById(UUID id) {
                return Optional.empty();
            }

            @Override
            public List<ModelProvider> listEnabledProviders() {
                return List.of();
            }

            @Override
            public List<ModelProvider> listAllProviders() {
                return List.of();
            }

            @Override
            public ModelProvider updateProviderEnabled(UUID id, boolean enabled) {
                throw new UnsupportedOperationException();
            }

            @Override
            public ModelPrice createPrice(NewModelPrice p) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Optional<ModelPrice> findActivePrice(String modelName, Instant asOf) {
                return Optional.of(price);
            }
        };
    }

    private static CreditRepository stubCredits(AtomicReference<Money> settledCost, AtomicBoolean released) {
        return new CreditRepository() {
            @Override
            public CreditAccount ensureAccount(UUID userId) {
                return new CreditAccount(
                        userId, Money.ofUsd(10), Money.ZERO, CreditAccountStatus.ACTIVE, "", null, Instant.now());
            }

            @Override
            public Optional<CreditAccount> findAccount(UUID userId) {
                return Optional.of(ensureAccount(userId));
            }

            @Override
            public CreditAccount adjust(UUID userId, UUID assistantId, String idempotencyKey, CreditLedgerKind kind,
                                        CreditSourceType sourceType, String productKey, String reason,
                                        Money delta, String usageLinesJson) {
                return ensureAccount(userId);
            }

            @Override
            public CreditReservation reserve(UUID userId, UUID assistantId, String idempotencyKey, UUID runId,
                                             CreditSourceType sourceType, Money amount, Instant expiresAt) {
                return new CreditReservation(
                        UUID.randomUUID(), userId, assistantId, idempotencyKey, runId, sourceType, amount, null,
                        ReservationStatus.RESERVED, expiresAt, Instant.now(), Instant.now());
            }

            @Override
            public CreditReservation settle(UUID reservationId, String idempotencyKey, CreditSourceType sourceType,
                                            String productKey, String reason, boolean billable, Money actualCost,
                                            String usageLinesJson) {
                settledCost.set(actualCost);
                return new CreditReservation(
                        reservationId, UUID.randomUUID(), null, idempotencyKey, null, sourceType, actualCost, actualCost,
                        ReservationStatus.SETTLED, Instant.now(), Instant.now(), Instant.now());
            }

            @Override
            public CreditReservation release(UUID reservationId) {
                released.set(true);
                return new CreditReservation(
                        reservationId, UUID.randomUUID(), null, "rel", null, CreditSourceType.LLM,
                        Money.ofMicros(1000L), null, ReservationStatus.RELEASED,
                        Instant.now(), Instant.now(), Instant.now());
            }

            @Override
            public int releaseExpiredReservations(Instant now, int batchLimit) {
                return 0;
            }

            @Override
            public List<CreditLedgerEntry> listLedger(UUID userId, CreditSourceType sourceFilter, Long beforeId, int limit) {
                return List.of();
            }
        };
    }
}
