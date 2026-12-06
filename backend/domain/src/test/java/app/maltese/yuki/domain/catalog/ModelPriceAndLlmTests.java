package app.maltese.yuki.domain.catalog;

import app.maltese.yuki.domain.llm.LlmContentPart;
import app.maltese.yuki.domain.shared.Money;
import app.maltese.yuki.domain.shared.TokenUsage;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ModelPriceAndLlmTests {

    @Test
    void modelPriceCalculatesUncachedCachedAndOutputMicrosWithCeilingRounding() {
        ModelPrice price = new ModelPrice(
                UUID.randomUUID(),
                "gpt-5.2",
                2_000_000L,  // $2 / 1M input
                500_000L,    // $0.50 / 1M cached input
                8_000_000L,  // $8 / 1M output
                Instant.now(),
                Instant.now());

        // 1,000 input (400 cached, 600 uncached) + 500 output:
        // uncached = 600 * 2 = 1200 micros; cached = 400 * 0.5 = 200 micros; output = 500 * 8 = 4000 micros -> 5400 micros
        Money exact = price.calculateCost(new TokenUsage(1_000, 400, 500, 100));
        assertThat(exact).isEqualTo(Money.ofMicros(5_400L));

        // 1 uncached token at $2/1M = 2 micros
        assertThat(price.calculateCost(new TokenUsage(1, 0, 0, 0))).isEqualTo(Money.ofMicros(2L));
        // 1 cached token at $0.50/1M = 0.5 micros -> ceil to 1 micro
        assertThat(price.calculateCost(new TokenUsage(1, 1, 0, 0))).isEqualTo(Money.ofMicros(1L));
        assertThat(price.calculateCost(TokenUsage.ZERO)).isEqualTo(Money.ZERO);
    }

    @Test
    void inputImageRejectsNonDataUri() {
        assertThat(LlmContentPart.inputImageDataUri("data:image/png;base64,AAAA", "high").detail())
                .isEqualTo("high");
        assertThatThrownBy(() -> LlmContentPart.inputImageDataUri("https://example.com/a.png", "auto"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
