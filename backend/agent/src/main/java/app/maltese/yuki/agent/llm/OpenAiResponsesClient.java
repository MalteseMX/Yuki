package app.maltese.yuki.agent.llm;

import app.maltese.yuki.common.crypto.Hashing;
import app.maltese.yuki.domain.llm.LlmClient;
import app.maltese.yuki.domain.llm.LlmContentPart;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.llm.LlmRequest;
import app.maltese.yuki.domain.llm.LlmResponse;
import app.maltese.yuki.domain.llm.LlmStreamListener;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.PlatformLimits;
import app.maltese.yuki.domain.shared.ReasoningEffort;
import app.maltese.yuki.domain.shared.TokenUsage;
import app.maltese.yuki.domain.tool.ToolSpec;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Stateless OpenAI Responses API HTTP POST SSE client enforcing Yuki platform invariants:
 * <ul>
 *   <li>Always sends {@code stream=true} and {@code store=false} (never {@code previous_response_id}).</li>
 *   <li>Always requests {@code include=["reasoning.encrypted_content"]} and replays reasoning verbatim.</li>
 *   <li>Rejects non-Base64 image URLs before contacting upstream.</li>
 * </ul>
 */
public final class OpenAiResponsesClient implements LlmClient {

    private static final int MAX_PROMPT_CACHE_KEY_LEN = 64;
    private static final long HEARTBEAT_INTERVAL_NANOS = Duration.ofSeconds(2).toNanos();
    private static final Set<String> PROTECTED_REQUEST_KEYS = Set.of(
            "model",
            "stream",
            "store",
            "input",
            "instructions",
            "tools",
            "include",
            "reasoning",
            "max_output_tokens",
            "prompt_cache_key",
            "parallel_tool_calls",
            "previous_response_id");

    private final URI responsesUri;
    private final String apiKey;
    private final HttpClient httpClient;
    private final ObjectMapper mapper;
    private final Duration requestTimeout;

    public OpenAiResponsesClient(
            String baseUrl,
            String apiKey,
            HttpClient httpClient,
            ObjectMapper mapper,
            Duration requestTimeout) {
        String normalizedBase = DomainPreconditions.requireNonBlank(baseUrl, "baseUrl").trim();
        while (normalizedBase.endsWith("/")) {
            normalizedBase = normalizedBase.substring(0, normalizedBase.length() - 1);
        }
        this.responsesUri = URI.create(normalizedBase + "/responses");
        this.apiKey = DomainPreconditions.requireNonBlank(apiKey, "apiKey").trim();
        this.httpClient = httpClient == null
                ? HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build()
                : httpClient;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.requestTimeout = requestTimeout == null ? Duration.ofMinutes(10) : requestTimeout;
    }

    @Override
    public LlmResponse streamResponse(LlmRequest request, LlmStreamListener listener) {
        DomainPreconditions.requireNonNull(request, "request");
        if (request.maxOutputTokens() > PlatformLimits.DEFAULT_MAX_OUTPUT_TOKENS) {
            throw new LlmGatewayException(
                    "max_output_tokens exceeds platform ceiling " + PlatformLimits.DEFAULT_MAX_OUTPUT_TOKENS,
                    400,
                    false);
        }
        LlmStreamListener safeListener = listener == null ? LlmStreamListener.NOOP : listener;

        String payload = encodeRequest(request);
        HttpRequest httpRequest = HttpRequest.newBuilder(responsesUri)
                .timeout(requestTimeout)
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                .build();

        long startedNanos = System.nanoTime();
        HttpResponse<InputStream> response;
        try {
            response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofInputStream());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmGatewayException("interrupted while contacting upstream LLM", 0, false, e);
        } catch (IOException e) {
            throw new LlmGatewayException("upstream LLM connection failed: " + e.getMessage(), 503, true, e);
        }

        int status = response.statusCode();
        if (status < 200 || status >= 300) {
            String errBody = readSmallBody(response.body());
            boolean retryable = status == 429 || status == 408 || status >= 500;
            throw new LlmGatewayException(
                    "upstream LLM returned HTTP " + status + ": " + errBody,
                    status,
                    retryable);
        }

        return parseSseStream(response.body(), startedNanos, safeListener);
    }

    String encodeRequest(LlmRequest req) {
        ObjectNode root = mapper.createObjectNode();
        root.put("model", req.model());
        root.put("stream", true);
        root.put("store", false); // Platform Invariant #1: stateless, no previous_response_id
        root.put("parallel_tool_calls", req.parallelToolCalls());

        ArrayNode include = root.putArray("include");
        include.add("reasoning.encrypted_content"); // Platform Invariant #2

        if (!req.instructions().isBlank()) {
            root.put("instructions", req.instructions());
        }
        if (req.maxOutputTokens() > 0) {
            root.put("max_output_tokens", req.maxOutputTokens());
        }
        root.put("prompt_cache_key", normalizePromptCacheKey(req.promptCacheKey(), req.model(), req.instructions()));

        ObjectNode reasoning = root.putObject("reasoning");
        reasoning.put("effort", req.reasoningEffort().wireValue());
        if (req.reasoningEffort() != ReasoningEffort.NONE) {
            reasoning.put("summary", "auto");
        }

        ArrayNode inputArr = root.putArray("input");
        for (LlmInputItem item : req.input()) {
            inputArr.add(encodeInputItem(item));
        }

        if (!req.tools().isEmpty()) {
            ArrayNode toolsArr = root.putArray("tools");
            for (ToolSpec spec : req.tools()) {
                ObjectNode fn = mapper.createObjectNode();
                fn.put("type", "function");
                fn.put("name", spec.name());
                if (!spec.description().isBlank()) {
                    fn.put("description", spec.description());
                }
                fn.set("parameters", mapper.readTree(spec.parametersSchema().raw()));
                fn.put("strict", false);
                toolsArr.add(fn);
            }
        }

        applyModelMetadata(root, req);
        return mapper.writeValueAsString(root);
    }

    private void applyModelMetadata(ObjectNode root, LlmRequest req) {
        if (req.modelMetadata() == null) {
            return;
        }
        String raw = req.modelMetadata().raw();
        if (raw == null || raw.isBlank() || "{}".equals(raw.trim())) {
            return;
        }
        JsonNode meta;
        try {
            meta = mapper.readTree(raw);
        } catch (Exception ignored) {
            return;
        }
        if (meta == null || !meta.isObject()) {
            return;
        }
        JsonNode extraBody = meta.get("extraBody");
        if (extraBody != null && extraBody.isObject()) {
            for (Map.Entry<String, JsonNode> entry : extraBody.properties()) {
                String key = entry.getKey();
                if (key != null && !key.isBlank() && !PROTECTED_REQUEST_KEYS.contains(key)) {
                    root.set(key, entry.getValue());
                }
            }
        }
        JsonNode providerRouting = meta.get("provider");
        if (providerRouting != null && providerRouting.isObject() && !providerRouting.isEmpty()) {
            root.set("provider", providerRouting);
        }
    }

    private ObjectNode encodeInputItem(LlmInputItem item) {
        ObjectNode node = mapper.createObjectNode();
        switch (item.type()) {
            case "message" -> {
                node.put("type", "message");
                node.put("role", item.role() == null ? "user" : item.role());
                ArrayNode content = node.putArray("content");
                for (LlmContentPart part : item.content()) {
                    content.add(encodeContentPart(part));
                }
            }
            case "reasoning" -> {
                node.put("type", "reasoning");
                if (item.id() != null && !item.id().isBlank()) {
                    node.put("id", item.id());
                }
                if (item.encryptedContent() != null && !item.encryptedContent().isBlank()) {
                    node.put("encrypted_content", item.encryptedContent());
                }
                ArrayNode summary = node.putArray("summary");
                for (String s : item.reasoningSummary()) {
                    ObjectNode sn = mapper.createObjectNode();
                    sn.put("type", "summary_text");
                    sn.put("text", s);
                    summary.add(sn);
                }
            }
            case "function_call" -> {
                node.put("type", "function_call");
                if (item.id() != null && !item.id().isBlank()) {
                    node.put("id", item.id());
                }
                node.put("call_id", item.callId());
                node.put("name", item.name());
                node.put("arguments", item.arguments() == null ? "{}" : item.arguments());
            }
            case "function_call_output" -> {
                node.put("type", "function_call_output");
                node.put("call_id", item.callId());
                if (item.content().isEmpty()) {
                    node.put("output", item.output() == null ? "" : item.output());
                } else {
                    ArrayNode outArr = node.putArray("output");
                    if (item.output() != null && !item.output().isBlank()) {
                        ObjectNode textPart = mapper.createObjectNode();
                        textPart.put("type", "input_text");
                        textPart.put("text", item.output());
                        outArr.add(textPart);
                    }
                    for (LlmContentPart part : item.content()) {
                        outArr.add(encodeContentPart(part));
                    }
                }
            }
            default -> throw new LlmGatewayException("unsupported input item type: " + item.type(), 400, false);
        }
        return node;
    }

    private ObjectNode encodeContentPart(LlmContentPart part) {
        ObjectNode p = mapper.createObjectNode();
        p.put("type", part.type());
        switch (part.type()) {
            case "input_image" -> {
                if (part.imageUrl() == null || !part.imageUrl().startsWith("data:image/")) {
                    throw new LlmGatewayException(
                            "multimodal invariant violation: input_image must be a Base64 data:image/ URI",
                            400,
                            false);
                }
                p.put("image_url", part.imageUrl());
                if (part.detail() != null && !part.detail().isBlank()) {
                    p.put("detail", part.detail());
                }
            }
            case "input_file" -> {
                if (part.imageUrl() == null || !part.imageUrl().startsWith("data:")) {
                    throw new LlmGatewayException(
                            "multimodal invariant violation: input_file must use a Base64 data: URI",
                            400,
                            false);
                }
                p.put("file_data", part.imageUrl());
                if (part.filename() != null && !part.filename().isBlank()) {
                    p.put("filename", part.filename());
                }
            }
            case "input_audio" -> {
                if (part.imageUrl() == null || !part.imageUrl().startsWith("data:audio/")) {
                    throw new LlmGatewayException(
                            "multimodal invariant violation: input_audio must use a Base64 data:audio/ URI",
                            400,
                            false);
                }
                p.put("audio_url", part.imageUrl());
            }
            default -> {
                if (part.text() != null) {
                    p.put("text", part.text());
                }
            }
        }
        return p;
    }

    private LlmResponse parseSseStream(InputStream body, long startedNanos, LlmStreamListener listener) {
        String responseId = "";
        List<LlmInputItem> outputItems = new ArrayList<>();
        Set<String> seenKeys = new LinkedHashSet<>();
        TokenUsage usage = TokenUsage.ZERO;
        long ttftMs = -1L;
        long lastHeartbeatNanos = startedNanos;

        String currentEvent = null;
        StringBuilder dataBuf = new StringBuilder();

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                long now = System.nanoTime();
                if (now - lastHeartbeatNanos >= HEARTBEAT_INTERVAL_NANOS) {
                    listener.onHeartbeat();
                    lastHeartbeatNanos = now;
                }

                if (line.isEmpty()) {
                    if (!dataBuf.isEmpty()) {
                        String payload = dataBuf.toString().trim();
                        dataBuf.setLength(0);
                        if (!"[DONE]".equals(payload)) {
                            JsonNode evt = mapper.readTree(payload);
                            String type = evt.path("type").asString(currentEvent == null ? "" : currentEvent);
                            switch (type) {
                                case "response.created" -> {
                                    String id = evt.path("response").path("id").asString("");
                                    if (!id.isEmpty()) {
                                        responseId = id;
                                    }
                                }
                                case "response.output_text.delta" -> {
                                    String delta = evt.path("delta").asString("");
                                    if (!delta.isEmpty()) {
                                        if (ttftMs < 0) {
                                            ttftMs = Duration.ofNanos(System.nanoTime() - startedNanos).toMillis();
                                        }
                                        listener.onTextDelta(delta);
                                    }
                                }
                                case "response.reasoning_summary_text.delta" -> {
                                    String delta = evt.path("delta").asString("");
                                    if (!delta.isEmpty()) {
                                        if (ttftMs < 0) {
                                            ttftMs = Duration.ofNanos(System.nanoTime() - startedNanos).toMillis();
                                        }
                                        listener.onReasoningDelta(delta);
                                    }
                                }
                                case "response.output_item.done" -> {
                                    LlmInputItem decoded = decodeOutputItem(evt.path("item"));
                                    if (decoded != null) {
                                        if (ttftMs < 0) {
                                            ttftMs = Duration.ofNanos(System.nanoTime() - startedNanos).toMillis();
                                        }
                                        String key = itemDedupKey(decoded, outputItems.size());
                                        if (seenKeys.add(key)) {
                                            outputItems.add(decoded);
                                            listener.onItemDone(decoded);
                                        }
                                    }
                                }
                                case "response.completed" -> {
                                    JsonNode resp = evt.path("response");
                                    String id = resp.path("id").asString("");
                                    if (!id.isEmpty()) {
                                        responseId = id;
                                    }
                                    usage = parseUsage(resp.path("usage"));
                                }
                                case "response.failed", "error" -> {
                                    String msg = evt.path("error").path("message").asString(
                                            evt.path("response").path("error").path("message").asString(payload));
                                    throw new LlmGatewayException("upstream SSE error: " + msg, 502, true);
                                }
                                default -> {
                                    // Ignore informational SSE event types.
                                }
                            }
                        }
                    }
                    currentEvent = null;
                    continue;
                }

                if (line.startsWith("event:")) {
                    currentEvent = line.substring(6).trim();
                } else if (line.startsWith("data:")) {
                    if (!dataBuf.isEmpty()) {
                        dataBuf.append('\n');
                    }
                    dataBuf.append(line.substring(5).trim());
                }
            }
        } catch (IOException e) {
            throw new LlmGatewayException("upstream SSE stream interrupted: " + e.getMessage(), 502, true, e);
        }

        long durationMs = Duration.ofNanos(System.nanoTime() - startedNanos).toMillis();
        return new LlmResponse(responseId, outputItems, usage, Math.max(0L, ttftMs), durationMs);
    }

    private LlmInputItem decodeOutputItem(JsonNode item) {
        if (item == null || item.isMissingNode() || item.isNull()) {
            return null;
        }
        String type = item.path("type").asString("");
        String id = item.path("id").asString(null);
        return switch (type) {
            case "message" -> {
                String role = item.path("role").asString("assistant");
                List<LlmContentPart> parts = new ArrayList<>();
                for (JsonNode p : item.path("content")) {
                    String pType = p.path("type").asString("output_text");
                    parts.add(new LlmContentPart(pType, p.path("text").asString(""), null, null, null, null, null));
                }
                yield new LlmInputItem("message", id, role, parts, null, null, null, null, null, List.of());
            }
            case "reasoning" -> {
                String enc = item.path("encrypted_content").asString(null);
                List<String> summary = new ArrayList<>();
                for (JsonNode s : item.path("summary")) {
                    String text = s.path("text").asString("");
                    if (!text.isEmpty()) {
                        summary.add(text);
                    }
                }
                yield LlmInputItem.reasoning(id, enc, summary);
            }
            case "function_call" -> LlmInputItem.functionCall(
                    id,
                    item.path("call_id").asString(id == null ? "" : id),
                    item.path("name").asString(""),
                    item.path("arguments").asString("{}"));
            default -> null;
        };
    }

    private static TokenUsage parseUsage(JsonNode u) {
        if (u == null || u.isMissingNode() || u.isNull()) {
            return TokenUsage.ZERO;
        }
        long input = u.path("input_tokens").asLong(0L);
        long cached = u.path("input_tokens_details").path("cached_tokens").asLong(0L);
        long output = u.path("output_tokens").asLong(0L);
        long reasoning = u.path("output_tokens_details").path("reasoning_tokens").asLong(0L);
        return new TokenUsage(input, cached, output, reasoning);
    }

    private static String itemDedupKey(LlmInputItem item, int fallbackIdx) {
        if ("function_call".equals(item.type()) && item.callId() != null && !item.callId().isBlank()) {
            return "fc:" + item.callId();
        }
        if (item.id() != null && !item.id().isBlank()) {
            return item.type() + ":" + item.id();
        }
        return item.type() + "#" + fallbackIdx;
    }

    static String normalizePromptCacheKey(String rawKey, String model, String instructions) {
        String candidate = (rawKey == null || rawKey.isBlank())
                ? "yuki:" + model + ":" + sha256Short(instructions)
                : rawKey.trim();
        if (candidate.length() <= MAX_PROMPT_CACHE_KEY_LEN) {
            return candidate;
        }
        return candidate.substring(0, 47) + ":" + sha256Short(candidate);
    }

    private static String sha256Short(String text) {
        return Hashing.sha256Hex(text).substring(0, 16);
    }

    private static String readSmallBody(InputStream in) {
        if (in == null) {
            return "";
        }
        try (InputStream stream = in) {
            byte[] bytes = stream.readNBytes(2048);
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }
}
