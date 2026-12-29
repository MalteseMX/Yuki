package app.maltese.yuki.runtime.config;

import app.maltese.yuki.audit.clickhouse.ClickHouseConfig;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "yuki.clickhouse")
public class YukiClickHouseProperties {

    private boolean enabled = false;
    private String endpoint = "http://localhost:8123";
    private String database = "yuki";
    private String username = "yuki";
    private String password = "yukipassword";
    private long connectTimeoutSeconds = 5;
    private long socketTimeoutSeconds = 15;

    public ClickHouseConfig toClickHouseConfig() {
        return new ClickHouseConfig(
                endpoint,
                database,
                username,
                password,
                Duration.ofSeconds(connectTimeoutSeconds),
                Duration.ofSeconds(socketTimeoutSeconds));
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public String getDatabase() {
        return database;
    }

    public void setDatabase(String database) {
        this.database = database;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public long getConnectTimeoutSeconds() {
        return connectTimeoutSeconds;
    }

    public void setConnectTimeoutSeconds(long connectTimeoutSeconds) {
        this.connectTimeoutSeconds = connectTimeoutSeconds;
    }

    public long getSocketTimeoutSeconds() {
        return socketTimeoutSeconds;
    }

    public void setSocketTimeoutSeconds(long socketTimeoutSeconds) {
        this.socketTimeoutSeconds = socketTimeoutSeconds;
    }
}
