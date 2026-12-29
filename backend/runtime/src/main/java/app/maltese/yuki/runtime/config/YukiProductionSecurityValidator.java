package app.maltese.yuki.runtime.config;

import org.springframework.core.env.Environment;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Prevents non-development deployments from starting with built-in local-dev fallback secrets.
 */
public final class YukiProductionSecurityValidator {

    private static final Set<String> RELAXED_ENVS = Set.of("development", "dev", "local", "test");
    private static final String DEFAULT_CREDENTIAL_KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";
    private static final String DEFAULT_JWT_PREFIX = "replace-with-at-least";
    private static final String DEFAULT_DB_PASSWORD = "yukipassword";
    private static final String DEFAULT_NEO4J_PASSWORD = "yukineo4jpassword";
    private static final String DEFAULT_S3_KEY = "rustfsadmin";
    private static final String DEFAULT_VNC_PASSWORD = "yukivnc8";
    private static final String DEFAULT_BOOTSTRAP_ADMIN_PASSWORD = "change-me-on-first-login";

    public void validate(Environment env) {
        String appEnv = env.getProperty("yuki.env", "development").trim().toLowerCase(Locale.ROOT);
        if (RELAXED_ENVS.contains(appEnv)) {
            return;
        }

        List<String> violations = new ArrayList<>();

        String credentialKey = env.getProperty("yuki.security.credential-key", "");
        if (credentialKey.isBlank() || DEFAULT_CREDENTIAL_KEY.equals(credentialKey.trim())) {
            violations.add("yuki.security.credential-key (YUKI_CREDENTIAL_KEY)");
        }

        String jwtSecret = env.getProperty("yuki.auth.jwt-secret");
        if (jwtSecret != null) {
            String trimmedJwt = jwtSecret.trim();
            if (trimmedJwt.length() < 32 || trimmedJwt.startsWith(DEFAULT_JWT_PREFIX)) {
                violations.add("yuki.auth.jwt-secret (YUKI_JWT_SECRET)");
            }
        }

        String datasourcePassword = env.getProperty("spring.datasource.password", "");
        if (DEFAULT_DB_PASSWORD.equals(datasourcePassword.trim())) {
            violations.add("spring.datasource.password (POSTGRES_PASSWORD)");
        }

        String redisPassword = env.getProperty("spring.data.redis.password", "");
        if (redisPassword.isBlank()) {
            violations.add("spring.data.redis.password (REDIS_PASSWORD)");
        }

        String bootstrapAdminPassword = env.getProperty("YUKI_BOOTSTRAP_ADMIN_PASSWORD", "");
        if (DEFAULT_BOOTSTRAP_ADMIN_PASSWORD.equals(bootstrapAdminPassword.trim())) {
            violations.add("YUKI_BOOTSTRAP_ADMIN_PASSWORD");
        }

        boolean clickHouseEnabled = Boolean.parseBoolean(env.getProperty("yuki.clickhouse.enabled", "false"));
        if (clickHouseEnabled && DEFAULT_DB_PASSWORD.equals(env.getProperty("yuki.clickhouse.password", "").trim())) {
            violations.add("yuki.clickhouse.password (CLICKHOUSE_PASSWORD)");
        }

        boolean neo4jEnabled = Boolean.parseBoolean(env.getProperty("yuki.neo4j.enabled", "false"));
        if (neo4jEnabled && DEFAULT_NEO4J_PASSWORD.equals(env.getProperty("yuki.neo4j.password", "").trim())) {
            violations.add("yuki.neo4j.password (NEO4J_PASSWORD)");
        }

        String workspaceStorage = env.getProperty("yuki.workspace.storage", "s3").trim().toLowerCase(Locale.ROOT);
        if ("s3".equals(workspaceStorage)) {
            if (DEFAULT_S3_KEY.equals(env.getProperty("yuki.s3.access-key", "").trim())) {
                violations.add("yuki.s3.access-key (RUSTFS_ACCESS_KEY)");
            }
            if (DEFAULT_S3_KEY.equals(env.getProperty("yuki.s3.secret-key", "").trim())) {
                violations.add("yuki.s3.secret-key (RUSTFS_SECRET_KEY)");
            }
        }

        boolean browserEnabled = Boolean.parseBoolean(env.getProperty("yuki.browser.enabled", "false"));
        String browserMode = env.getProperty("yuki.browser.mode", "e2b").trim().toLowerCase(Locale.ROOT);
        if (browserEnabled && "local".equals(browserMode)) {
            if (DEFAULT_VNC_PASSWORD.equals(env.getProperty("yuki.browser.local.vnc-password", "").trim())) {
                violations.add("yuki.browser.local.vnc-password (YUKI_BROWSER_LOCAL_VNC_PASSWORD)");
            }
            if (env.getProperty("yuki.browser.local.traffic-token", "").isBlank()) {
                violations.add("yuki.browser.local.traffic-token (YUKI_BROWSER_LOCAL_TRAFFIC_TOKEN)");
            }
        }

        if (!violations.isEmpty()) {
            throw new IllegalStateException(
                    "Refusing to start in yuki.env='" + appEnv
                            + "' with insecure default credentials: " + String.join(", ", violations));
        }
    }
}
