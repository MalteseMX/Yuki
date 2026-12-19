package app.maltese.yuki.persistence;

import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.utility.DockerImageName;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Shared PostgreSQL 17 + {@code pg_bigm} Testcontainers image builder.
 * Builds {@code infra/postgres/Dockerfile} once per Docker daemon (cached by layer)
 * so all persistence integration tests validate real {@code pg_bigm} indexes.
 */
final class PostgresTestContainerSupport {

    private static volatile DockerImageName cachedImage;

    private PostgresTestContainerSupport() {
    }

    static PostgreSQLContainer<?> newContainer() {
        return new PostgreSQLContainer<>(resolveImage())
                .withCommand("postgres", "-c", "shared_preload_libraries=pg_bigm");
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
}
