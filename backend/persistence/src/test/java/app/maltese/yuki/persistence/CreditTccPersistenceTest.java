package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.NewAssistant;
import app.maltese.yuki.domain.billing.CreditAccount;
import app.maltese.yuki.domain.billing.CreditLedgerEntry;
import app.maltese.yuki.domain.billing.CreditLedgerKind;
import app.maltese.yuki.domain.billing.CreditReservation;
import app.maltese.yuki.domain.billing.CreditSourceType;
import app.maltese.yuki.domain.billing.ReservationStatus;
import app.maltese.yuki.domain.shared.Money;
import app.maltese.yuki.domain.shared.RawJson;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class CreditTccPersistenceTest {

    private static PostgresTestContainerSupport.IsolatedDatabase db;

    @BeforeAll
    static void setUp() {
        db = PostgresTestContainerSupport.openIsolatedDatabase("credit_tcc", 20);
    }

    @AfterAll
    static void tearDown() {
        if (db != null) {
            db.close();
        }
    }

    @Test
    void preventsConcurrentOverdraftAndHandlesSettleReleaseAndExpiry() throws Exception {
        JooqUserAccountRepository users = new JooqUserAccountRepository(db.dsl());
        JooqAssistantRepository assistants = new JooqAssistantRepository(db.dsl());
        JooqCreditRepository credits = new JooqCreditRepository(db.dsl());

        UserAccount user = users.create(new NewUserAccount(
                "billing@example.com", "billinguser", "hash", "Billing", "", RawJson.EMPTY_OBJECT));
        Assistant assistant = assistants.create(new NewAssistant(
                user.id(), "Yuki", null, "", "", "gpt-5.2", RawJson.EMPTY_OBJECT, RawJson.EMPTY_OBJECT));

        CreditAccount toppedUp = credits.adjust(
                user.id(), null, "topup-1", CreditLedgerKind.GRANT, CreditSourceType.ADJUSTMENT,
                "signup_grant", "Welcome grant", Money.ofUsd(1), "[]");
        assertThat(toppedUp.balance().micros()).isEqualTo(1_000_000L);

        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        List<CreditReservation> created = new ArrayList<>();
        try {
            List<Callable<CreditReservation>> tasks = new ArrayList<>();
            Instant expiresAt = Instant.now().plusSeconds(300);
            for (int i = 0; i < threads; i++) {
                final int index = i;
                tasks.add(() -> {
                    try {
                        CreditReservation reservation = credits.reserve(
                                user.id(), assistant.id(), "res-race-" + index, null,
                                CreditSourceType.LLM, Money.ofMicros(200_000L), expiresAt);
                        succeeded.incrementAndGet();
                        return reservation;
                    } catch (IllegalStateException ex) {
                        rejected.incrementAndGet();
                        return null;
                    }
                });
            }
            for (Future<CreditReservation> future : pool.invokeAll(tasks)) {
                CreditReservation reservation = future.get();
                if (reservation != null) {
                    created.add(reservation);
                }
            }
        } finally {
            pool.shutdown();
        }

        assertThat(succeeded.get()).isEqualTo(5);
        assertThat(rejected.get()).isEqualTo(11);
        CreditAccount afterRace = credits.findAccount(user.id()).orElseThrow();
        assertThat(afterRace.balance().micros()).isEqualTo(1_000_000L);
        assertThat(afterRace.reserved().micros()).isEqualTo(1_000_000L);
        assertThat(afterRace.available().micros()).isZero();

        CreditReservation settled = credits.settle(
                created.get(0).id(), "settle-0", CreditSourceType.LLM, "gpt-5.2",
                "assistant_turn", true, Money.ofMicros(50_000L), "[]");
        assertThat(settled.status()).isEqualTo(ReservationStatus.SETTLED);
        assertThat(settled.settled().micros()).isEqualTo(50_000L);

        CreditReservation released = credits.release(created.get(1).id());
        assertThat(released.status()).isEqualTo(ReservationStatus.RELEASED);

        CreditAccount afterSettleAndRelease = credits.findAccount(user.id()).orElseThrow();
        assertThat(afterSettleAndRelease.balance().micros()).isEqualTo(950_000L);
        assertThat(afterSettleAndRelease.reserved().micros()).isEqualTo(600_000L);
        assertThat(afterSettleAndRelease.available().micros()).isEqualTo(350_000L);

        List<CreditLedgerEntry> ledger = credits.listLedger(user.id(), null, null, 20);
        assertThat(ledger).hasSize(2);
        assertThat(ledger.get(0).kind()).isEqualTo(CreditLedgerKind.USAGE);
        assertThat(ledger.get(0).delta().micros()).isEqualTo(-50_000L);

        int expired = credits.releaseExpiredReservations(Instant.now().plusSeconds(600), 10);
        assertThat(expired).isEqualTo(3);
        CreditAccount finalAccount = credits.findAccount(user.id()).orElseThrow();
        assertThat(finalAccount.reserved().micros()).isZero();
        assertThat(finalAccount.available().micros()).isEqualTo(950_000L);
    }
}
