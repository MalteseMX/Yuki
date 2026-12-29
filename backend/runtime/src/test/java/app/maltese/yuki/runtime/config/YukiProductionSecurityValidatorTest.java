package app.maltese.yuki.runtime.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class YukiProductionSecurityValidatorTest {

    private final YukiProductionSecurityValidator validator = new YukiProductionSecurityValidator();

    @Test
    void allowsDefaultDevSecretsInDevelopmentAndTestEnvironments() {
        MockEnvironment dev = new MockEnvironment()
                .withProperty("yuki.env", "development")
                .withProperty("yuki.security.credential-key", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
                .withProperty("yuki.auth.jwt-secret", "replace-with-at-least-64-hex-characters-for-local-dev-only-00000000")
                .withProperty("spring.datasource.password", "yukipassword");

        assertThatCode(() -> validator.validate(dev)).doesNotThrowAnyException();

        MockEnvironment test = new MockEnvironment()
                .withProperty("yuki.env", "test")
                .withProperty("spring.datasource.password", "yukipassword");
        assertThatCode(() -> validator.validate(test)).doesNotThrowAnyException();
    }

    @Test
    void rejectsWeakDefaultSecretsInProduction() {
        MockEnvironment prod = new MockEnvironment()
                .withProperty("yuki.env", "production")
                .withProperty("yuki.security.credential-key", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
                .withProperty("yuki.auth.jwt-secret", "replace-with-at-least-64-hex-characters-for-local-dev-only-00000000")
                .withProperty("spring.datasource.password", "yukipassword")
                .withProperty("spring.data.redis.password", "")
                .withProperty("YUKI_BOOTSTRAP_ADMIN_PASSWORD", "change-me-on-first-login")
                .withProperty("yuki.clickhouse.enabled", "true")
                .withProperty("yuki.clickhouse.password", "yukipassword")
                .withProperty("yuki.neo4j.enabled", "true")
                .withProperty("yuki.neo4j.password", "yukineo4jpassword")
                .withProperty("yuki.workspace.storage", "s3")
                .withProperty("yuki.s3.access-key", "rustfsadmin")
                .withProperty("yuki.s3.secret-key", "rustfsadmin")
                .withProperty("yuki.browser.enabled", "true")
                .withProperty("yuki.browser.mode", "local")
                .withProperty("yuki.browser.local.vnc-password", "yukivnc8")
                .withProperty("yuki.browser.local.traffic-token", "");

        assertThatThrownBy(() -> validator.validate(prod))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("YUKI_CREDENTIAL_KEY")
                .hasMessageContaining("YUKI_JWT_SECRET")
                .hasMessageContaining("POSTGRES_PASSWORD")
                .hasMessageContaining("REDIS_PASSWORD")
                .hasMessageContaining("YUKI_BOOTSTRAP_ADMIN_PASSWORD")
                .hasMessageContaining("CLICKHOUSE_PASSWORD")
                .hasMessageContaining("NEO4J_PASSWORD")
                .hasMessageContaining("RUSTFS_ACCESS_KEY")
                .hasMessageContaining("RUSTFS_SECRET_KEY")
                .hasMessageContaining("YUKI_BROWSER_LOCAL_VNC_PASSWORD")
                .hasMessageContaining("YUKI_BROWSER_LOCAL_TRAFFIC_TOKEN");
    }

    @Test
    void acceptsStrongSecretsInProduction() {
        MockEnvironment prod = new MockEnvironment()
                .withProperty("yuki.env", "production")
                .withProperty("yuki.security.credential-key", "b2c3d4e5f6g7h8i9j0k1l2m3n4o5p6q7r8s9t0u1v2w=")
                .withProperty("yuki.auth.jwt-secret", "9f4c2a1e8b7d6f5a4c3b2e1d0f9e8d7c6b5a4f3e2d1c0b9a8f7e6d5c4b3a2f1e")
                .withProperty("spring.datasource.password", "prod-pg-secret-99")
                .withProperty("spring.data.redis.password", "prod-redis-secret-99")
                .withProperty("YUKI_BOOTSTRAP_ADMIN_PASSWORD", "prod-admin-strong-password-99")
                .withProperty("yuki.workspace.storage", "s3")
                .withProperty("yuki.s3.access-key", "prod-s3-key")
                .withProperty("yuki.s3.secret-key", "prod-s3-secret");

        assertThatCode(() -> validator.validate(prod)).doesNotThrowAnyException();
    }
}
