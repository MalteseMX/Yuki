package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.mcp.McpServer;
import app.maltese.yuki.domain.mcp.McpServerUpdate;
import app.maltese.yuki.domain.mcp.NewMcpServer;
import app.maltese.yuki.domain.shared.JsonObject;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class McpServerPersistenceTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = PostgresTestContainerSupport.newContainer()
            .withDatabaseName("yuki_test")
            .withUsername("yuki")
            .withPassword("yuki");

    private static HikariDataSource dataSource;
    private static DSLContext dsl;

    @BeforeAll
    static void setUp() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(POSTGRES.getJdbcUrl());
        config.setUsername(POSTGRES.getUsername());
        config.setPassword(POSTGRES.getPassword());
        dataSource = new HikariDataSource(config);
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        dsl = DSL.using(dataSource, SQLDialect.POSTGRES);
    }

    @AfterAll
    static void tearDown() {
        if (dataSource != null) {
            dataSource.close();
        }
    }

    @Test
    void supportsCreateListUpdateAndDeleteLifecyclePerUser() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(dsl);
        JooqMcpServerRepository mcpServers = new JooqMcpServerRepository(dsl);

        UserAccount user = users.create(new NewUserAccount(
                "mcp@example.com", "mcp_user", "MCP User", "hash", "c".repeat(64), new JsonObject("{}")));

        McpServer created = mcpServers.create(new NewMcpServer(
                null, user.id(), "GitHub MCP", "https://mcp.example.com/rpc", "enc-headers", "v1", true, true));
        assertThat(mcpServers.listByUser(user.id(), true)).hasSize(1);

        McpServer updated = mcpServers.update(user.id(), created.id(), new McpServerUpdate(
                "GitHub MCP Updated", null, null, null, null, true, "[{\"name\":\"list_issues\"}]")).orElseThrow();
        assertThat(updated.name()).isEqualTo("GitHub MCP Updated");
        assertThat(updated.cachedToolsJson()).contains("list_issues");

        assertThat(mcpServers.delete(user.id(), created.id())).isTrue();
        assertThat(mcpServers.listByUser(user.id(), false)).isEmpty();
    }
}
