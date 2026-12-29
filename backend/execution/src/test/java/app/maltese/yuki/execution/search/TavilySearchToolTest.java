package app.maltese.yuki.execution.search;

import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolResult;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TavilySearchToolTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void queriesTavilyEndpointAndFormatsAnswerPayload() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/tavily", exchange -> {
            String responseBody = "{\"answer\":\"Yuki is awesome\",\"results\":[{\"title\":\"Doc\",\"url\":\"https://example.com\",\"content\":\"Details\"}]}";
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
            UUID runId = UUID.randomUUID();
            ToolExecContext context = new ToolExecContext(
                    UUID.randomUUID(), UUID.randomUUID(), runId, runId,
                    0, 1, 1, UUID.randomUUID(), "main", "search");

            TavilySearchTool tool = new TavilySearchTool(
                    "tvly-test", "http://127.0.0.1:" + port + "/tavily", null, MAPPER);

            ToolResult result = tool.execute(context, "{\"query\":\"Yuki\"}");
            assertThat(result.error()).isFalse();
            assertThat(result.output()).contains("Yuki is awesome");
        } finally {
            server.stop(0);
        }
    }
}
