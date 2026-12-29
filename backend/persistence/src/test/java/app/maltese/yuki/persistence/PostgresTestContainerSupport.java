package app.maltese.yuki.persistence;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.utility.DockerImageName;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Locale;
import java.util.UUID;

/**
 * Shared PostgreSQL 17 + {@code pg_bigm} Testcontainers support.
 *
 * <p>Provides a singleton container per JVM with per-suite isolated databases migrated via Flyway,
 * eliminating redundant container restarts while preserving full data isolation across suites.
 */
final class PostgresTestContainerSupport {

    private static volatile DockerImageName cachedImage;
    private static volatile PostgreSQLContainer<?> sharedContainer;

    private PostgresTestContainerSupport() {
    }

    static PostgreSQLContainer<?> newContainer() {
        return new PostgreSQLContainer<>(resolveImage())
                .withCommand("postgres", "-c", "shared_preload_libraries=pg_bigm");
    }

    static IsolatedDatabase openIsolatedDatabase(String suitePrefix) {
        return openIsolatedDatabase(suitePrefix, 10);
    }

    static IsolatedDatabase openIsolatedDatabase(String suitePrefix, int maxPoolSize) {
        PostgreSQLContainer<?> container = ensureSharedContainerStarted();
        String sanitized = suitePrefix.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
        if (sanitized.length() > 32) {
            sanitized = sanitized.substring(0, 32);
        }
        String dbName = "yuki_" + sanitized + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);

        try (Connection adminConn = DriverManager.getConnection(
                container.getJdbcUrl(), container.getUsername(), container.getPassword());
             Statement stmt = adminConn.createStatement()) {
            stmt.execute("CREATE DATABASE " + dbName);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to create isolated test database " + dbName, ex);
        }

        String baseUrl = container.getJdbcUrl();
        int queryIdx = baseUrl.indexOf('?');
        String query = queryIdx >= 0 ? baseUrl.substring(queryIdx) : "";
        String withoutQuery = queryIdx >= 0 ? baseUrl.substring(0, queryIdx) : baseUrl;
        String dbJdbcUrl = withoutQuery.substring(0, withoutQuery.lastIndexOf('/') + 1) + dbName + query;

        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(dbJdbcUrl);
        config.setUsername(container.getUsername());
        config.setPassword(container.getPassword());
        config.setMaximumPoolSize(maxPoolSize);
        HikariDataSource dataSource = new HikariDataSource(config);

        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .load()
                .migrate();
        return new IsolatedDatabase(dataSource, DSL.using(dataSource, SQLDialect.POSTGRES));
    }

    private static PostgreSQLContainer<?> ensureSharedContainerStarted() {
        PostgreSQLContainer<?> container = sharedContainer;
        if (container != null && container.isRunning()) {
            return container;
        }
        synchronized (PostgresTestContainerSupport.class) {
            if (sharedContainer == null || !sharedContainer.isRunning()) {
                PostgreSQLContainer<?> created = newContainer()
                        .withDatabaseName("postgres")
                        .withUsername("yuki")
                        .withPassword("yukipassword");
                created.start();
                sharedContainer = created;
            }
            return sharedContainer;
        }
    }

    private static DockerImageName resolveImage() {
        DockerImageName img = cachedImage;
        if (img != null) {
            return img;
        }
        synchronized (PostgresTestContainerSupport.class) {
            if (cachedImage != null) {
                return cachedImage;
            }
            String override = System.getenv("YUKI_TEST_POSTGRES_IMAGE");
            if (override != null && !override.isBlank()) {
                cachedImage = DockerImageName.parse(override.trim()).asCompatibleSubstituteFor("postgres");
                return cachedImage;
            }
            Path dockerfile = locateDockerfile();
            String builtImage = new ImageFromDockerfile("yuki-postgres-17-bigm", false)
                    .withFileFromPath("Dockerfile", dockerfile)
                    .get();
            cachedImage = DockerImageName.parse(builtImage).asCompatibleSubstituteFor("postgres");
            return cachedImage;
        }
    }

    private static Path locateDockerfile() {
        for (String candidate : new String[]{
                "../../infra/postgres/Dockerfile",
                "../infra/postgres/Dockerfile",
                "infra/postgres/Dockerfile"
        }) {
            Path path = Path.of(candidate).toAbsolutePath().normalize();
            if (Files.isRegularFile(path)) {
                return path;
            }
        }
        throw new IllegalStateException("Cannot locate infra/postgres/Dockerfile from " + Path.of("").toAbsolutePath());
    }

    record IsolatedDatabase(HikariDataSource dataSource, DSLContext dsl) implements AutoCloseable {
        @Override
        public void close() {
            dataSource.close();
        }
    }
}
