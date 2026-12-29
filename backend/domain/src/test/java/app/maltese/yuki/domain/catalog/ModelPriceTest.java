package app.maltese.yuki.domain.catalog;

import app.maltese.yuki.domain.shared.Money;
import app.maltese.yuki.domain.shared.TokenUsage;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ModelPriceTest {

    @Test
    void calculatesUncachedCachedAndOutputMicrosWithCeilingRounding() {
        ModelPrice price = new ModelPrice(
                UUID.randomUUID(),
                "gpt-5.2",
                2_000_000L,  // $2 / 1M input
                500_000L,    // $0.50 / 1M cached input
                8_000_000L,  // $8 / 1M output
                Instant.now(),
                Instant.now());

        Money exact = price.calculateCost(new TokenUsage(1_000, 400, 500, 100));
        assertThat(exact).isEqualTo(Money.ofMicros(5_400L));
        assertThat(price.calculateCost(new TokenUsage(1, 0, 0, 0))).isEqualTo(Money.ofMicros(2L));
        assertThat(price.calculateCost(new TokenUsage(1, 1, 0, 0))).isEqualTo(Money.ofMicros(1L));
        assertThat(price.calculateCost(TokenUsage.ZERO)).isEqualTo(Money.ZERO);
    }
}
