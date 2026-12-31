package app.maltese.yuki.agent.llm;

import app.maltese.yuki.domain.llm.LlmContentPart;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.llm.LlmRequest;
import app.maltese.yuki.domain.llm.LlmResponse;
import app.maltese.yuki.domain.llm.LlmStreamListener;
import app.maltese.yuki.domain.shared.RawJson;
import app.maltese.yuki.domain.shared.ReasoningEffort;
import app.maltese.yuki.domain.tool.ProgramAccess;
import app.maltese.yuki.domain.tool.ToolRisk;
import app.maltese.yuki.domain.tool.ToolSpec;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpenAiResponsesClientTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void streamsSseEnforcesInvariantsAndReplaysEncryptedReasoning() throws Exception {
        AtomicReference<String> capturedBody = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/responses", exchange -> {
            capturedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String sse = """
                    event: response.created
                    data: {"type":"response.created","response":{"id":"resp_123"}}

                    event: response.reasoning_summary_text.delta
                    data: {"type":"response.reasoning_summary_text.delta","delta":"thinking..."}

                    event: response.output_item.done
                    data: {"type":"response.output_item.done","item":{"id":"rs_1","type":"reasoning","encrypted_content":"enc_blob_xyz","summary":[{"type":"summary_text","text":"thinking..."}]}}

                    event: response.output_text.delta
                    data: {"type":"response.output_text.delta","delta":"Hello "}

                    event: response.output_text.delta
                    data: {"type":"response.output_text.delta","delta":"world!"}

                    event: response.output_item.done
                    data: {"type":"response.output_item.done","item":{"id":"msg_1","type":"message","role":"assistant","content":[{"type":"output_text","text":"Hello world!"}]}}

                    event: response.output_item.done
                    data: {"type":"response.output_item.done","item":{"id":"fc_1","type":"function_call","call_id":"call_abc","name":"memory_graph_search","arguments":"{\\"q\\":\\"plan\\"}"}}

                    event: response.completed
                    data: {"type":"response.completed","response":{"id":"resp_123","usage":{"input_tokens":1000,"input_tokens_details":{"cached_tokens":400},"output_tokens":200,"output_tokens_details":{"reasoning_tokens":50}}}}

                    """;
            byte[] bytes = sse.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
            OpenAiResponsesClient client = new OpenAiResponsesClient(
                    baseUrl, "sk-test", null, mapper, Duration.ofSeconds(10));

            LlmRequest req = new LlmRequest(
                    "gpt-5.2",
                    "You are Yuki.",
                    List.of(
                            LlmInputItem.reasoning("rs_prev", "prev_enc_blob", List.of("prior")),
                            LlmInputItem.userText("Plan my week")),
                    List.of(new ToolSpec("memory_graph_search", "Search memory", RawJson.EMPTY_OBJECT, ToolRisk.SAFE, ProgramAccess.READ)),
                    2048,
                    ReasoningEffort.HIGH,
                    "yuki:conv:1:e1",
                    true,
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    1,
                    "chat",
                    true,
                    "idem-1");

            StringBuilder textOut = new StringBuilder();
            StringBuilder reasoningOut = new StringBuilder();
            List<LlmInputItem> doneItems = new ArrayList<>();

            LlmResponse resp = client.streamResponse(req, new LlmStreamListener() {
                @Override
                public void onTextDelta(String delta) {
                    textOut.append(delta);
                }

                @Override
                public void onReasoningDelta(String delta) {
                    reasoningOut.append(delta);
                }

                @Override
                public void onItemDone(LlmInputItem item) {
                    doneItems.add(item);
                }
            });

            JsonNode sent = mapper.readTree(capturedBody.get());
            assertThat(sent.path("store").asBoolean()).isFalse();
            assertThat(sent.path("stream").asBoolean()).isTrue();
            assertThat(sent.path("include").get(0).asString()).isEqualTo("reasoning.encrypted_content");
            assertThat(sent.path("input").get(0).path("encrypted_content").asString()).isEqualTo("prev_enc_blob");

            assertThat(resp.responseId()).isEqualTo("resp_123");
            assertThat(textOut.toString()).isEqualTo("Hello world!");
            assertThat(reasoningOut.toString()).isEqualTo("thinking...");
            assertThat(doneItems).hasSize(3);
            assertThat(doneItems.get(0).encryptedContent()).isEqualTo("enc_blob_xyz");
            assertThat(doneItems.get(2).callId()).isEqualTo("call_abc");
            assertThat(resp.usage().inputTokens()).isEqualTo(1000L);
            assertThat(resp.usage().cachedTokens()).isEqualTo(400L);
            assertThat(resp.usage().outputTokens()).isEqualTo(200L);
            assertThat(resp.usage().reasoningTokens()).isEqualTo(50L);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void classifiesUpstreamStatusAndRejectsHttpImageUrl() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/responses", exchange -> {
            byte[] body = "{\"error\":\"rate limited\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(429, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
            OpenAiResponsesClient client = new OpenAiResponsesClient(
                    baseUrl, "sk-test", null, mapper, Duration.ofSeconds(5));

            LlmRequest badImgReq = new LlmRequest(
                    "gpt-5.2", "",
                    List.of(new LlmInputItem("message", null, "user",
                            List.of(new LlmContentPart("input_image", null, "https://evil.example/a.png", "auto", null, null, null)),
                            null, null, null, null, null, List.of())),
                    List.of(), 512, ReasoningEffort.LOW, "", true,
                    null, null, null, 1, "chat", false, "idem-img");
            assertThatThrownBy(() -> client.streamResponse(badImgReq, LlmStreamListener.NOOP))
                    .isInstanceOf(LlmGatewayException.class)
                    .matches(e -> !((LlmGatewayException) e).retryable() && ((LlmGatewayException) e).statusCode() == 400);

            LlmRequest validReq = new LlmRequest(
                    "gpt-5.2", "", List.of(LlmInputItem.userText("hi")),
                    List.of(), 512, ReasoningEffort.LOW, "", true,
                    null, null, null, 1, "chat", false, "idem-429");
            assertThatThrownBy(() -> client.streamResponse(validReq, LlmStreamListener.NOOP))
                    .isInstanceOf(LlmGatewayException.class)
                    .matches(e -> ((LlmGatewayException) e).retryable() && ((LlmGatewayException) e).statusCode() == 429);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void encodesMultimodalFunctionCallOutputWithImageAndFileParts() throws Exception {
        AtomicReference<String> capturedBody = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/responses", exchange -> {
            capturedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String sse = """
                    event: response.completed
                    data: {"type":"response.completed","response":{"id":"resp_mm","usage":{"input_tokens":10,"output_tokens":5}}}

                    """;
            byte[] bytes = sse.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
            OpenAiResponsesClient client = new OpenAiResponsesClient(
                    baseUrl, "sk-test", null, mapper, Duration.ofSeconds(5));
            LlmInputItem toolOut = LlmInputItem.functionCallOutput(
                    "call_mm_1",
                    "{\"ok\":true}",
                    List.of(
                            LlmContentPart.inputImageDataUri("data:image/jpeg;base64,/9j/4AA=", "auto"),
                            LlmContentPart.inputFileDataUri("data:application/pdf;base64,JVBERi0=", "doc.pdf", "application/pdf")));

            LlmRequest req = new LlmRequest(
                    "gpt-6.3-astra", "", List.of(toolOut),
                    List.of(), 512, ReasoningEffort.NONE, "", false,
                    null, null, null, 1, "chat", false, "idem-mm");
            client.streamResponse(req, LlmStreamListener.NOOP);

            JsonNode sent = mapper.readTree(capturedBody.get());
            JsonNode outArr = sent.path("input").get(0).path("output");
            assertThat(outArr.isArray()).isTrue();
            assertThat(outArr.size()).isEqualTo(3);
            assertThat(outArr.get(0).path("type").asString()).isEqualTo("input_text");
            assertThat(outArr.get(1).path("type").asString()).isEqualTo("input_image");
            assertThat(outArr.get(1).path("image_url").asString()).startsWith("data:image/jpeg;base64,");
            assertThat(outArr.get(2).path("type").asString()).isEqualTo("input_file");
            assertThat(outArr.get(2).path("filename").asString()).isEqualTo("doc.pdf");
            assertThat(outArr.get(2).path("file_data").asString()).startsWith("data:application/pdf;base64,");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void injectsOpenRouterProviderRoutingFromModelMetadataWithoutOverridingInvariants() {
        OpenAiResponsesClient client = new OpenAiResponsesClient(
                "https://openrouter.ai/api/v1", "sk-or-test", null, mapper, Duration.ofSeconds(5));
        RawJson metadata = new RawJson("""
                {
                  "provider": {
                    "only": ["anthropic", "google-vertex"],
                    "order": ["anthropic"],
                    "sort": "throughput",
                    "allow_fallbacks": false,
                    "data_collection": "deny"
                  },
                  "extraBody": {
                    "model": "hijack-attempt",
                    "store": true,
                    "transforms": ["middle-out"]
                  }
                }
                """);
        LlmRequest req = new LlmRequest(
                "anthropic/claude-sonnet-4", "sys", List.of(LlmInputItem.userText("hi")),
                List.of(), 512, ReasoningEffort.LOW, "", true,
                null, null, null, 1, "chat", false, "idem-or")
                .withModelMetadata(metadata);

        JsonNode sent = mapper.readTree(client.encodeRequest(req));
        assertThat(sent.path("model").asString()).isEqualTo("anthropic/claude-sonnet-4");
        assertThat(sent.path("store").asBoolean()).isFalse();
        assertThat(sent.path("provider").path("only").get(0).asString()).isEqualTo("anthropic");
        assertThat(sent.path("provider").path("only").get(1).asString()).isEqualTo("google-vertex");
        assertThat(sent.path("provider").path("sort").asString()).isEqualTo("throughput");
        assertThat(sent.path("provider").path("allow_fallbacks").asBoolean()).isFalse();
        assertThat(sent.path("provider").path("data_collection").asString()).isEqualTo("deny");
        assertThat(sent.path("transforms").get(0).asString()).isEqualTo("middle-out");
    }
}
