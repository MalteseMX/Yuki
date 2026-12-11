package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.mcp.McpServer;
import app.maltese.yuki.domain.mcp.McpServerRepository;
import app.maltese.yuki.domain.mcp.McpServerUpdate;
import app.maltese.yuki.domain.mcp.NewMcpServer;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.persistence.jooq.tables.records.McpServersRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.McpServers.MCP_SERVERS;

public final class JooqMcpServerRepository implements McpServerRepository {

    private final DSLContext dsl;

    public JooqMcpServerRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public McpServer create(NewMcpServer server) {
        DomainPreconditions.requireNonNull(server, "server");
        McpServersRecord rec = dsl.insertInto(MCP_SERVERS)
                .set(MCP_SERVERS.ID, server.id())
                .set(MCP_SERVERS.USER_ID, server.userId())
                .set(MCP_SERVERS.NAME, server.name())
                .set(MCP_SERVERS.TRANSPORT, "http")
                .set(MCP_SERVERS.ENDPOINT_OR_CMD, server.endpoint())
                .set(MCP_SERVERS.HEADERS_ENC, server.headersEnc())
                .set(MCP_SERVERS.KEY_VERSION, server.keyVersion())
                .set(MCP_SERVERS.HAS_AUTH, server.hasAuth())
                .set(MCP_SERVERS.ENABLED, server.enabled())
                .returning()
                .fetchSingle();
        return map(rec);
    }

    @Override
    public Optional<McpServer> findById(UUID userId, UUID serverId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(serverId, "serverId");
        return dsl.selectFrom(MCP_SERVERS)
                .where(MCP_SERVERS.USER_ID.eq(userId).and(MCP_SERVERS.ID.eq(serverId)))
                .fetchOptional(JooqMcpServerRepository::map);
    }

    @Override
    public List<McpServer> listByUser(UUID userId, boolean onlyEnabled) {
        DomainPreconditions.requireNonNull(userId, "userId");
        Condition where = MCP_SERVERS.USER_ID.eq(userId);
        if (onlyEnabled) {
            where = where.and(MCP_SERVERS.ENABLED.isTrue());
        }
        return dsl.selectFrom(MCP_SERVERS)
                .where(where)
                .orderBy(MCP_SERVERS.CREATED_AT.asc())
                .fetch(JooqMcpServerRepository::map);
    }

    @Override
    public Optional<McpServer> update(UUID userId, UUID serverId, McpServerUpdate update) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(serverId, "serverId");
        DomainPreconditions.requireNonNull(update, "update");

        var step = dsl.update(MCP_SERVERS)
                .set(MCP_SERVERS.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC));
        if (update.name() != null && !update.name().isBlank()) {
            step = step.set(MCP_SERVERS.NAME, update.name().trim());
        }
        if (update.endpoint() != null && !update.endpoint().isBlank()) {
            step = step.set(MCP_SERVERS.ENDPOINT_OR_CMD, update.endpoint().trim());
        }
        if (update.headersEnc() != null) {
            step = step.set(MCP_SERVERS.HEADERS_ENC, update.headersEnc());
        }
        if (update.keyVersion() != null && !update.keyVersion().isBlank()) {
            step = step.set(MCP_SERVERS.KEY_VERSION, update.keyVersion());
        }
        if (update.hasAuth() != null) {
            step = step.set(MCP_SERVERS.HAS_AUTH, update.hasAuth());
        }
        if (update.enabled() != null) {
            step = step.set(MCP_SERVERS.ENABLED, update.enabled());
        }
        if (update.cachedToolsJson() != null) {
            step = step.set(MCP_SERVERS.CACHED_TOOLS_JSON, JooqSupport.toJsonb(update.cachedToolsJson(), "[]"));
        }
        return step.where(MCP_SERVERS.USER_ID.eq(userId).and(MCP_SERVERS.ID.eq(serverId)))
                .returning()
                .fetchOptional(JooqMcpServerRepository::map);
    }

    @Override
    public boolean delete(UUID userId, UUID serverId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(serverId, "serverId");
        return dsl.deleteFrom(MCP_SERVERS)
                .where(MCP_SERVERS.USER_ID.eq(userId).and(MCP_SERVERS.ID.eq(serverId)))
                .execute() > 0;
    }

    private static McpServer map(McpServersRecord r) {
        return new McpServer(
                r.getId(),
                r.getUserId(),
                r.getName(),
                r.getTransport(),
                r.getEndpointOrCmd(),
                r.getArgsJson() == null ? "[]" : r.getArgsJson().data(),
                r.getHeadersEnc(),
                r.getKeyVersion(),
                Boolean.TRUE.equals(r.getHasAuth()),
                Boolean.TRUE.equals(r.getEnabled()),
                r.getCachedToolsJson() == null ? "[]" : r.getCachedToolsJson().data(),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }
}
