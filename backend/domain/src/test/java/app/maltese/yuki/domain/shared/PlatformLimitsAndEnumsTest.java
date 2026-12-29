package app.maltese.yuki.domain.shared;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlatformLimitsAndEnumsTest {

    @Test
    void computesCompactionThresholdAndExposesPlatformConstants() {
        assertThat(PlatformLimits.compactThresholdTokens(1_000_000, 0.80)).isEqualTo(800_000);
        assertThat(PlatformLimits.shouldCompact(799_999, 1_000_000, 0.80)).isFalse();
        assertThat(PlatformLimits.shouldCompact(800_000, 1_000_000, 0.80)).isTrue();
        assertThat(PlatformLimits.MAX_SUBAGENT_DEPTH).isEqualTo(1);
        assertThat(PlatformLimits.DEFAULT_COALESCE_MS).isEqualTo(1_500);
    }

    @Test
    void parsesReasoningEffortStrictly() {
        assertThat(ReasoningEffort.fromWire("xhigh")).isEqualTo(ReasoningEffort.XHIGH);
        assertThatThrownBy(() -> ReasoningEffort.fromWire("invalid"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
