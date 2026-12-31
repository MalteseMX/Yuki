package app.maltese.yuki.api.auth;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.settings.SystemSettings;
import app.maltese.yuki.domain.settings.SystemSettingsRepository;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class RegistrationAntiAbuseTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void normalizesGmailAliasesAndBlocksDisposableDomains() {
        assertThat(EmailHygiene.normalizeForRateLimit("Alice.Smith+promo1@gmail.com"))
                .isEqualTo("alicesmith@gmail.com");
        assertThat(EmailHygiene.normalizeForRateLimit("bob+tag@example.com"))
                .isEqualTo("bob@example.com");

        assertThat(EmailHygiene.isDisposableEmail("bot@mailinator.com")).isTrue();
        assertThat(EmailHygiene.isDisposableEmail("bot@sub.yopmail.com")).isTrue();
        assertThat(EmailHygiene.isDisposableEmail("user@gmail.com")).isFalse();
        assertThat(EmailHygiene.isDisposableEmail("user@maltese.app")).isFalse();

        assertThat(AuthRateLimiter.extractSubnetPrefix("203.0.113.42")).isEqualTo("203.0.113.0/24");
        assertThat(AuthRateLimiter.extractSubnetPrefix("2001:db8:85a3:1234::5")).isEqualTo("2001:db8:85a3:1234::/64");
    }

    @Test
    void verifiesCloudflareTurnstileTokensFailClosed() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/siteverify", ex -> {
            String form = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String json;
            if (form.contains("response=valid-tok")) {
                json = "{\"success\":true,\"hostname\":\"yuki.maltese.app\",\"action\":\"register\"}";
            } else if (form.contains("response=wrong-host")) {
                json = "{\"success\":true,\"hostname\":\"evil.example\",\"action\":\"register\"}";
            } else if (form.contains("response=wrong-action")) {
                json = "{\"success\":true,\"hostname\":\"yuki.maltese.app\",\"action\":\"login\"}";
            } else {
                json = "{\"success\":false,\"error-codes\":[\"invalid-input-response\"]}";
            }
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        });
        server.start();
        try {
            TurnstileVerifier verifier = new TurnstileVerifier(
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/siteverify",
                    null,
                    MAPPER);

            verifier.verify("secret-1", "valid-tok", "203.0.113.10", "register", List.of("yuki.maltese.app"));

            assertThatThrownBy(() -> verifier.verify("secret-1", "", "203.0.113.10", "register", List.of()))
                    .isInstanceOf(ApiException.class)
                    .hasMessageContaining("required");

            assertThatThrownBy(() -> verifier.verify("secret-1", "bad-tok", "203.0.113.10", "register", List.of()))
                    .isInstanceOf(ApiException.class)
                    .hasMessageContaining("failed");

            assertThatThrownBy(() -> verifier.verify("secret-1", "wrong-host", "203.0.113.10", "register", List.of("yuki.maltese.app")))
                    .isInstanceOf(ApiException.class)
                    .hasMessageContaining("domain mismatch");

            assertThatThrownBy(() -> verifier.verify("secret-1", "wrong-action", "203.0.113.10", "register", List.of("yuki.maltese.app")))
                    .isInstanceOf(ApiException.class)
                    .hasMessageContaining("action mismatch");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void encryptsTurnstileSecretAndMasksInAdminAndPublicViews() {
        Map<String, String> store = new LinkedHashMap<>();
        SystemSettingsRepository repo = new SystemSettingsRepository() {
            @Override
            public Map<String, String> loadRaw() {
                return Map.copyOf(store);
            }

            @Override
            public SystemSettings load() {
                return SystemSettings.DEFAULTS;
            }

            @Override
            public SystemSettings upsert(Map<String, String> jsonValuesByKey, UUID updatedBy) {
                store.putAll(jsonValuesByKey);
                return SystemSettings.DEFAULTS;
            }
        };
        CredentialCipher cipher = CredentialCipher.fromBase64(
                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", "v1");
        AuthSecuritySettingsService service = new AuthSecuritySettingsService(
                repo, cipher, mock(AuditEventRepository.class), MAPPER, true);

        // Enabling Turnstile without keys fails validation
        assertThatThrownBy(() -> service.update(UUID.randomUUID(),
                new AuthSecuritySettingsService.UpdateAuthSecurityRequest(
                        true, true, "", "", false, List.of(), true)))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("turnstileSiteKey");

        AuthSecuritySettingsService.AdminAuthSecurityView saved = service.update(UUID.randomUUID(),
                new AuthSecuritySettingsService.UpdateAuthSecurityRequest(
                        true, true, "0x4AAAAA_site", "0x4AAAAA_super_secret", false,
                        List.of("Yuki.Maltese.App"), true));

        assertThat(saved.turnstileEnabled()).isTrue();
        assertThat(saved.hasTurnstileSecretKey()).isTrue();
        assertThat(saved.turnstileSecretKeyHint()).doesNotContain("super_secret");
        assertThat(saved.turnstileAllowedHostnames()).containsExactly("yuki.maltese.app");

        AuthSecuritySettingsService.PublicAuthConfigView pub = service.getPublicConfig();
        assertThat(pub.registrationEnabled()).isTrue();
        assertThat(pub.turnstileEnabled()).isTrue();
        assertThat(pub.turnstileSiteKey()).isEqualTo("0x4AAAAA_site");

        String decrypted = service.decryptTurnstileSecret(service.load());
        assertThat(decrypted).isEqualTo("0x4AAAAA_super_secret");
    }
}
