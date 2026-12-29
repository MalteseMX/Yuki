package app.maltese.yuki.api.assistant;

import app.maltese.yuki.domain.llm.LlmContentPart;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.shared.RawJson;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Pure parsing and serialization helpers for assistant cursors, multimodal user messages,
 * and JSON fields in {@link AssistantService}.
 */
final class AssistantMessageSupport {

    private static final Logger log = LoggerFactory.getLogger(AssistantMessageSupport.class);

    private AssistantMessageSupport() {
    }

    static Map<UUID, Long> parseCursors(String raw) {
        Map<UUID, Long> map = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) {
            return map;
        }
        for (String token : raw.split(",")) {
            String trimmed = token.trim();
            int sep = trimmed.indexOf(':');
            if (sep <= 0 || sep >= trimmed.length() - 1) {
                continue;
            }
            try {
                UUID aid = UUID.fromString(trimmed.substring(0, sep).trim());
                long seq = Long.parseLong(trimmed.substring(sep + 1).trim());
                map.put(aid, Math.max(0L, seq));
            } catch (IllegalArgumentException ex) {
                log.debug("Ignoring malformed cursor token '{}': {}", trimmed, ex.getMessage());
            }
        }
        return map;
    }

    static LlmInputItem buildUserContextItem(String text, JsonNode partsNode) {
        List<LlmContentPart> contentParts = new ArrayList<>();
        boolean hasText = false;
        if (text != null && !text.isBlank()) {
            contentParts.add(LlmContentPart.inputText(text));
            hasText = true;
        }
        if (partsNode != null && partsNode.isArray()) {
            for (JsonNode part : partsNode) {
                if (part == null || !part.isObject()) {
                    continue;
                }
                String type = part.path("type").asString("").trim();
                if ("image".equals(type) || "input_image".equals(type)) {
                    String assetIdRaw = part.path("assetId").asString("").trim();
                    if (!assetIdRaw.isEmpty()) {
                        try {
                            UUID assetId = UUID.fromString(assetIdRaw);
                            String filename = part.path("filename").asString(null);
                            String mimeType = part.path("mimeType").asString(null);
                            String detail = part.path("detail").asString("auto");
                            contentParts.add(LlmContentPart.inputImageAsset(assetId, detail, filename, mimeType));
                        } catch (IllegalArgumentException ex) {
                            log.debug("Ignoring malformed image assetId '{}': {}", assetIdRaw, ex.getMessage());
                        }
                    }
                } else if ("file".equals(type)) {
                    String filename = part.path("filename").asString("attachment");
                    String assetIdRaw = part.path("assetId").asString("");
                    String label = assetIdRaw.isBlank()
                            ? "[attached file: " + filename + "]"
                            : "[attached file: " + filename + " (assetId=" + assetIdRaw + ")]";
                    contentParts.add(LlmContentPart.inputText(label));
                } else if ("text".equals(type) && !hasText) {
                    String partText = part.path("text").asString("").trim();
                    if (!partText.isEmpty()) {
                        contentParts.add(LlmContentPart.inputText(partText));
                        hasText = true;
                    }
                }
            }
        }
        return contentParts.isEmpty() ? LlmInputItem.userText(text == null ? "" : text) : LlmInputItem.userMessage(contentParts);
    }

    static RawJson defaultToolConfig() {
        return new RawJson("""
                {"tavilyEnabled":false,"mcpIds":[],"reviewPolicy":"default"}
                """);
    }

    static JsonNode parseRawJson(RawJson json, ObjectMapper mapper) {
        try {
            return mapper.readTree(json.raw());
        } catch (Exception ex) {
            return mapper.createObjectNode();
        }
    }

    static JsonNode parseJsonArray(RawJson obj, ObjectMapper mapper) {
        try {
            return mapper.readTree(obj.raw());
        } catch (Exception ex) {
            return mapper.createArrayNode();
        }
    }

    static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return "";
    }

    static String firstNonNull(String a, String b) {
        return a != null ? a : b;
    }
}
