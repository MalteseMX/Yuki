package app.maltese.yuki.worker.billing;

import app.maltese.yuki.domain.billing.CreditRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;

/**
 * Periodic TCC reconciler releasing expired credit reservations left behind by crashed processes.
 */
@Component
public final class CreditReservationReconciler {

    private static final Logger log = LoggerFactory.getLogger(CreditReservationReconciler.class);

    private final CreditRepository credits;
    private final Clock clock;
    private final int batchSize;
    private final Counter expiredCounter;

    public CreditReservationReconciler(
            CreditRepository credits,
            Clock clock,
            MeterRegistry meterRegistry,
            @Value("${yuki.billing.reconcile-batch-size:100}") int batchSize) {
        this.credits = DomainPreconditions.requireNonNull(credits, "credits");
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.batchSize = Math.max(1, batchSize);
        this.expiredCounter = Counter.builder("yuki_credit_reservations_expired_total")
                .description("Number of stale TCC credit reservations released by worker reconciliation")
                .register(DomainPreconditions.requireNonNull(meterRegistry, "meterRegistry"));
    }

    @Scheduled(fixedDelayString = "${yuki.billing.reconcile-interval-ms:60000}")
    public int reconcileExpired() {
        int released = credits.releaseExpiredReservations(clock.instant(), batchSize);
        if (released > 0) {
            expiredCounter.increment(released);
            log.info("Released {} expired TCC credit reservations", released);
        }
        return released;
    }
}
