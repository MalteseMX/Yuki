package app.maltese.yuki.domain.llm;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LlmContentPartTest {

    @Test
    void acceptsBase64DataUriAndRejectsExternalImageUrls() {
        assertThat(LlmContentPart.inputImageDataUri("data:image/png;base64,AAAA", "high").detail())
                .isEqualTo("high");
        assertThatThrownBy(() -> LlmContentPart.inputImageDataUri("https://example.com/a.png", "auto"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
