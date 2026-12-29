package app.maltese.yuki.api.mcp;

import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.domain.mcp.McpServer;
import app.maltese.yuki.domain.mcp.McpServerRepository;
import app.maltese.yuki.domain.mcp.NewMcpServer;
import app.maltese.yuki.execution.mcp.HttpMcpClient;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class McpServerServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void encryptsAuthHeadersOnCreateAndDeletesServer() {
        McpServerRepository repository = mock(McpServerRepository.class);
        CredentialCipher cipher = CredentialCipher.fromBase64(
                Base64.getEncoder().encodeToString(new byte[32]), "v1");
        HttpMcpClient mcpClient = new HttpMcpClient(repository, cipher, null, MAPPER, true);
        McpServerService service = new McpServerService(repository, mcpClient, cipher, MAPPER);

        UUID userId = UUID.randomUUID();
        when(repository.create(any(NewMcpServer.class))).thenAnswer(invocation -> {
            NewMcpServer request = invocation.getArgument(0);
            assertThat(request.hasAuth()).isTrue();
            assertThat(cipher.decrypt(new EncryptedSecret(request.headersEnc(), request.keyVersion())))
                    .contains("Bearer secret");
            return new McpServer(
                    request.id(), request.userId(), request.name(), "http", request.endpoint(), "[]",
                    request.headersEnc(), request.keyVersion(), request.hasAuth(), request.enabled(), "[]",
                    Instant.now(), Instant.now());
        });

        McpServerService.McpServerView created = service.create(
                userId, "My MCP", "http://127.0.0.1:9999/mcp",
                Map.of("Authorization", "Bearer secret"), true, false);
        assertThat(created.name()).isEqualTo("My MCP");
        assertThat(created.hasAuth()).isTrue();

        when(repository.delete(userId, created.id())).thenReturn(true);
        service.delete(userId, created.id());
        verify(repository).delete(userId, created.id());
    }
}
