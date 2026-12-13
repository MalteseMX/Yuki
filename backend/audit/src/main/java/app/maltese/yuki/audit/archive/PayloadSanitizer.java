package app.maltese.yuki.audit.archive;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Redacts raw base64 media payloads and secret credentials from LLM request/response snapshots
 * prior to cold archival in RustFS.
 */
public final class PayloadSanitizer {

    private static final Pattern DATA_URI_PATTERN = Pattern.compile(
            "data:([a-zA-Z0-9.+\\-]+/[a-zA-Z0-9.+\\-]+);base64,([A-Za-z0-9+/=\\r\\n]+)");
    private static final Pattern BEARER_PATTERN = Pattern.compile(
            "(?i)Bearer\\s+[A-Za-z0-9._\\-]{8,}");
    private static final Pattern OPENAI_KEY_PATTERN = Pattern.compile(
            "sk-[A-Za-z0-9._\\-]{12,}");

    private static final Set<String> SAFE_TOKEN_COUNTER_KEYS = Set.of(
            "input_tokens", "inputtokens",
            "output_tokens", "outputtokens",
            "cached_tokens", "cachedtokens",
            "cached_input_tokens", "cachedinputtokens",
            "reasoning_tokens", "reasoningtokens",
            "total_tokens", "totaltokens",
            "max_output_tokens", "maxoutputtokens",
            "max_input_tokens", "maxinputtokens",
            "token_count", "tokencount",
            "source_tokens", "summary_tokens"
    );

    private final ObjectMapper mapper;

    public PayloadSanitizer(ObjectMapper mapper) {
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    public String sanitize(String rawPayload) {
        if (rawPayload == null || rawPayload.isBlank()) {
            return "{}";
        }
        try {
            JsonNode tree = mapper.readTree(rawPayload);
            JsonNode cleaned = sanitizeNode(tree);
            return mapper.writeValueAsString(cleaned);
        } catch (RuntimeException ex) {
            return sanitizeString(rawPayload);
        }
    }

    private JsonNode sanitizeNode(JsonNode node) {
        if (node == null || node.isNull()) {
            return node;
        }
        if (node.isString()) {
            return StringNode.valueOf(sanitizeString(node.asString()));
        }
        if (node.isArray()) {
            ArrayNode arr = mapper.createArrayNode();
            for (JsonNode child : node) {
                arr.add(sanitizeNode(child));
            }
            return arr;
        }
        if (node.isObject()) {
            ObjectNode out = mapper.createObjectNode();
            for (var entry : node.properties()) {
                String key = entry.getKey();
                JsonNode val = entry.getValue();
                if (isSensitiveKey(key)) {
                    out.put(key, "[REDACTED]");
                } else {
                    out.set(key, sanitizeNode(val));
                }
            }
            return out;
        }
        return node;
    }

    private static boolean isSensitiveKey(String key) {
        if (key == null) {
            return false;
        }
        String lower = key.toLowerCase(Locale.ROOT);
        if (SAFE_TOKEN_COUNTER_KEYS.contains(lower)) {
            return false;
        }
        return lower.contains("authorization")
                || lower.contains("api_key")
                || lower.contains("apikey")
                || lower.contains("secret")
                || lower.contains("password")
                || lower.contains("cookie")
                || lower.contains("credential")
                || lower.endsWith("_token")
                || lower.endsWith("token")
                || lower.equals("token");
    }

    private static String sanitizeString(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        Matcher m = DATA_URI_PATTERN.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String mime = m.group(1);
            String payload = m.group(2);
            String replacement = "[REDACTED_MEDIA mime=" + mime
                    + " sha256=" + shortSha256(payload)
                    + " bytes=" + payload.length() + "]";
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        String afterMedia = sb.toString();
        String afterBearer = BEARER_PATTERN.matcher(afterMedia).replaceAll("Bearer [REDACTED]");
        return OPENAI_KEY_PATTERN.matcher(afterBearer).replaceAll("sk-[REDACTED]");
    }

    private static String shortSha256(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 16);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
