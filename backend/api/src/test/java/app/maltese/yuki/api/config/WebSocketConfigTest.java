package app.maltese.yuki.api.config;

import app.maltese.yuki.api.ws.YukiWebSocketHandler;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class WebSocketConfigTest {

    @Test
    void restrictsWebSocketOriginsInProductionInsteadOfWildcard() {
        YukiWebSocketHandler handler = mock(YukiWebSocketHandler.class);

        WebSocketConfig prodConfigured = new WebSocketConfig(
                handler, "production", "https://yuki.maltese.app,https://admin.maltese.app");
        assertThat(prodConfigured.resolveAllowedOriginPatterns())
                .contains("https://yuki.maltese.app", "https://admin.maltese.app", "tauri://localhost")
                .doesNotContain("*");

        WebSocketConfig prodEmpty = new WebSocketConfig(handler, "production", "");
        assertThat(prodEmpty.resolveAllowedOriginPatterns())
                .contains("tauri://localhost")
                .doesNotContain("*", "http://localhost:*");

        WebSocketConfig devDefault = new WebSocketConfig(handler, "development", "");
        assertThat(devDefault.resolveAllowedOriginPatterns())
                .contains("http://localhost:*", "tauri://localhost")
                .doesNotContain("*");
    }
}
