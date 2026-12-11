package app.maltese.yuki.domain.mcp;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface McpServerRepository {

    McpServer create(NewMcpServer server);

    Optional<McpServer> findById(UUID userId, UUID serverId);

    List<McpServer> listByUser(UUID userId, boolean onlyEnabled);

    Optional<McpServer> update(UUID userId, UUID serverId, McpServerUpdate update);

    boolean delete(UUID userId, UUID serverId);
}
