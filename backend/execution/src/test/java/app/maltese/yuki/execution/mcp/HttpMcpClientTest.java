package app.maltese.yuki.execution.mcp;

import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.domain.mcp.McpServer;
import app.maltese.yuki.domain.mcp.McpServerRepository;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.tool.ToolSpec;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HttpMcpClientTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void discoversToolsListsSpecsAndInvokesQualifiedJsonRpcTool() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", exchange -> {
            String requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String responseBody = requestBody.contains("tools/list")
                    ? "{\"jsonrpc\":\"2.0\",\"id\":\"1\",\"result\":{\"tools\":[{\"name\":\"ping\",\"description\":\"Ping MCP\",\"inputSchema\":{\"type\":\"object\"}}]}}"
                    : "{\"jsonrpc\":\"2.0\",\"id\":\"1\",\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"pong-from-mcp\"}]}}";
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            UUID userId = UUID.randomUUID();
            CredentialCipher cipher = CredentialCipher.fromBase64(
                    Base64.getEncoder().encodeToString(new byte[32]), "v1");
            McpServerRepository repository = mock(McpServerRepository.class);
            McpServer serverRecord = new McpServer(
                    UUID.randomUUID(), userId, "Demo MCP", "http",
                    "http://127.0.0.1:" + port + "/mcp", "[]",
                    cipher.encrypt("{\"X-Test\":\"1\"}").ciphertext(), "v1", true, true,
                    "[{\"name\":\"ping\",\"description\":\"Ping MCP\",\"inputSchema\":{\"type\":\"object\"}}]",
                    Instant.now(), Instant.now());
            when(repository.listByUser(userId, true)).thenReturn(List.of(serverRecord));

            HttpMcpClient client = new HttpMcpClient(repository, cipher, null, MAPPER, true);

            assertThat(client.discoverToolsJson(serverRecord)).contains("ping");
            List<ToolSpec> specs = client.listUserToolSpecs(userId);
            assertThat(specs).hasSize(1);

            ToolResult result = client.invokeQualifiedTool(userId, specs.get(0).name(), "{}");
            assertThat(result.error()).isFalse();
            assertThat(result.output()).isEqualTo("pong-from-mcp");
        } finally {
            server.stop(0);
        }
    }
}
