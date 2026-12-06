package app.maltese.yuki.worker.billing;

import app.maltese.yuki.domain.billing.CreditRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CreditReservationReconcilerTest {

    @Test
    void releasesExpiredReservationsAndIncrementsPrometheusCounter() {
        CreditRepository repo = mock(CreditRepository.class);
        Instant now = Instant.parse("2026-12-14T12:00:00Z");
        when(repo.releaseExpiredReservations(now, 50)).thenReturn(3);

        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        CreditReservationReconciler reconciler = new CreditReservationReconciler(
                repo, Clock.fixed(now, ZoneOffset.UTC), meters, 50);

        int released = reconciler.reconcileExpired();
        assertThat(released).isEqualTo(3);
        assertThat(meters.counter("yuki_credit_reservations_expired_total").count()).isEqualTo(3.0);
    }
}
