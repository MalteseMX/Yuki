package app.maltese.yuki.domain.billing;

import app.maltese.yuki.domain.shared.Money;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CreditAccountTest {

    @Test
    void computesAvailableBalanceFromTotalAndReservedMicros() {
        Money balance = Money.ofUsd(10);
        Money reserved = Money.ofMicros(250_000);
        assertThat(balance.micros()).isEqualTo(10_000_000L);
        assertThat(balance.minus(reserved).micros()).isEqualTo(9_750_000L);

        CreditAccount account = new CreditAccount(
                UUID.randomUUID(),
                balance,
                reserved,
                CreditAccountStatus.ACTIVE,
                "",
                null,
                Instant.now());
        assertThat(account.available()).isEqualTo(Money.ofMicros(9_750_000L));
        assertThat(account.isFrozen()).isFalse();
    }
}
