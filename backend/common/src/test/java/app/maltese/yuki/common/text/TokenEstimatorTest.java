package app.maltese.yuki.common.text;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TokenEstimatorTest {

    @Test
    void estimatesZeroForEmptyAndScalesAsciiAndCjkText() {
        assertThat(TokenEstimator.estimateText(null)).isZero();
        assertThat(TokenEstimator.estimateText("")).isZero();
        assertThat(TokenEstimator.estimateText("hello world")).isEqualTo(3);
        assertThat(TokenEstimator.estimateText("你好世界")).isEqualTo(3);
    }
}
