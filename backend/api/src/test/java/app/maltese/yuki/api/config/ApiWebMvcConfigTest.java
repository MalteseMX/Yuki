package app.maltese.yuki.api.config;

import app.maltese.yuki.api.auth.AuthService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ApiWebMvcConfigTest {

    @Test
    void alwaysIncludesDesktopOriginsWhileKeepingConfiguredCorsWhitelist() {
        AuthService authService = mock(AuthService.class);

        ApiWebMvcConfig prodConfigured = new ApiWebMvcConfig(
                authService, "production", "https://yuki.maltese.app,https://admin.maltese.app");
        assertThat(prodConfigured.resolveAllowedOriginPatterns())
                .contains(
                        "https://yuki.maltese.app",
                        "https://admin.maltese.app",
                        "tauri://localhost",
                        "http://tauri.localhost",
                        "https://tauri.localhost")
                .doesNotContain("*");

        ApiWebMvcConfig prodEmpty = new ApiWebMvcConfig(authService, "production", "");
        assertThat(prodEmpty.resolveAllowedOriginPatterns())
                .contains("tauri://localhost", "http://tauri.localhost", "https://tauri.localhost")
                .doesNotContain("*", "http://localhost:*");

        ApiWebMvcConfig devDefault = new ApiWebMvcConfig(authService, "development", "");
        assertThat(devDefault.resolveAllowedOriginPatterns())
                .contains("http://localhost:*", "tauri://localhost")
                .doesNotContain("*");
    }
}
