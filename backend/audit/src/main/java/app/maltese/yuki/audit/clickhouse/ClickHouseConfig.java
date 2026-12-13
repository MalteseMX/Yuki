package app.maltese.yuki.audit.clickhouse;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import com.clickhouse.client.api.Client;

import java.time.Duration;

/**
 * Immutable ClickHouse connection configuration and official v2 {@link Client} factory.
 */
public record ClickHouseConfig(
        String endpoint,
        String database,
        String username,
        String password,
        Duration connectTimeout,
        Duration socketTimeout
) {

    public ClickHouseConfig {
        DomainPreconditions.requireNonBlank(endpoint, "endpoint");
        database = (database == null || database.isBlank()) ? "yuki" : database.trim();
        username = (username == null || username.isBlank()) ? "yuki" : username.trim();
        password = password == null ? "" : password;
        connectTimeout = connectTimeout == null ? Duration.ofSeconds(5) : connectTimeout;
        socketTimeout = socketTimeout == null ? Duration.ofSeconds(15) : socketTimeout;
    }

    public Client buildClient() {
        return new Client.Builder()
                .addEndpoint(endpoint)
                .setUsername(username)
                .setPassword(password)
                .setDefaultDatabase(database)
                .setConnectTimeout(connectTimeout.toMillis(), java.time.temporal.ChronoUnit.MILLIS)
                .setSocketTimeout(socketTimeout.toMillis(), java.time.temporal.ChronoUnit.MILLIS)
                .build();
    }
}
