package app.maltese.yuki.agent.context;

import app.maltese.yuki.domain.llm.LlmContentPart;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Lossless JSON codec between {@link LlmInputItem} and {@code context_items.payload} JSONB.
 * Preserves {@code reasoning.encrypted_content} verbatim and strips raw Base64 image blobs
 * when persisting (persisting {@code asset_id} references instead).
 */
public final class ContextItemCodec {

    private final ObjectMapper mapper;

    public ContextItemCodec(ObjectMapper mapper) {
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    public String encode(LlmInputItem item) {
        DomainPreconditions.requireNonNull(item, "item");
        ObjectNode node = mapper.createObjectNode();
        node.put("type", item.type());
        if (item.id() != null && !item.id().isBlank()) {
            node.put("id", item.id());
        }
        if (item.role() != null && !item.role().isBlank()) {
            node.put("role", item.role());
        }
        if (!item.content().isEmpty()) {
            ArrayNode parts = node.putArray("content");
            for (LlmContentPart part : item.content()) {
                ObjectNode p = parts.addObject();
                p.put("type", part.type());
                if (part.text() != null) {
                    p.put("text", part.text());
                }
                if (part.assetId() != null) {
                    p.put("asset_id", part.assetId().toString());
                } else if (part.imageUrl() != null && part.imageUrl().startsWith("data:image/")) {
                    // Only keep inline data URI when no asset_id reference exists.
                    p.put("image_url", part.imageUrl());
                }
                if (part.detail() != null) {
                    p.put("detail", part.detail());
                }
                if (part.filename() != null) {
                    p.put("filename", part.filename());
                }
                if (part.mimeType() != null) {
                    p.put("mime_type", part.mimeType());
                }
            }
        }
        if (item.callId() != null) {
            node.put("call_id", item.callId());
        }
        if (item.name() != null) {
            node.put("name", item.name());
        }
        if (item.arguments() != null) {
            node.put("arguments", item.arguments());
        }
        if (item.output() != null) {
            node.put("output", item.output());
        }
        if (item.encryptedContent() != null) {
            node.put("encrypted_content", item.encryptedContent());
        }
        if (!item.reasoningSummary().isEmpty()) {
            ArrayNode summary = node.putArray("summary");
            for (String line : item.reasoningSummary()) {
                summary.add(line);
            }
        }
        return mapper.writeValueAsString(node);
    }

    public LlmInputItem decode(String payloadJson) {
        DomainPreconditions.requireNonBlank(payloadJson, "payloadJson");
        JsonNode root = mapper.readTree(payloadJson);
        String type = textOrNull(root, "type");
        if (type == null || type.isBlank()) {
            throw new IllegalArgumentException("context item payload missing 'type'");
        }
        List<LlmContentPart> parts = new ArrayList<>();
        JsonNode contentNode = root.get("content");
        if (contentNode != null && contentNode.isArray()) {
            for (JsonNode p : contentNode) {
                String pType = textOrNull(p, "type");
                if (pType == null || pType.isBlank()) {
                    continue;
                }
                String assetRaw = textOrNull(p, "asset_id");
                UUID assetId = (assetRaw == null || assetRaw.isBlank()) ? null : UUID.fromString(assetRaw);
                parts.add(new LlmContentPart(
                        pType,
                        textOrNull(p, "text"),
                        textOrNull(p, "image_url"),
                        textOrNull(p, "detail"),
                        assetId,
                        textOrNull(p, "filename"),
                        textOrNull(p, "mime_type")));
            }
        }
        List<String> summary = new ArrayList<>();
        JsonNode summaryNode = root.get("summary");
        if (summaryNode != null && summaryNode.isArray()) {
            for (JsonNode s : summaryNode) {
                if (s.isString()) {
                    summary.add(s.asString());
                } else if (s.hasNonNull("text")) {
                    summary.add(s.get("text").asString());
                }
            }
        }
        return new LlmInputItem(
                type,
                textOrNull(root, "id"),
                textOrNull(root, "role"),
                parts,
                textOrNull(root, "call_id"),
                textOrNull(root, "name"),
                textOrNull(root, "arguments"),
                textOrNull(root, "output"),
                textOrNull(root, "encrypted_content"),
                summary);
    }

    public static String extractSearchText(LlmInputItem item) {
        if (item == null) {
            return "";
        }
        return switch (item.type()) {
            case "message" -> {
                StringBuilder sb = new StringBuilder();
                for (LlmContentPart part : item.content()) {
                    if (part.text() != null && !part.text().isBlank()) {
                        if (!sb.isEmpty()) {
                            sb.append('\n');
                        }
                        sb.append(part.text());
                    }
                }
                yield sb.toString();
            }
            case "function_call" -> (item.name() == null ? "" : item.name())
                    + " " + (item.arguments() == null ? "" : item.arguments());
            case "function_call_output" -> item.output() == null ? "" : item.output();
            case "reasoning" -> String.join("\n", item.reasoningSummary());
            default -> "";
        };
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode child = node.get(field);
        if (child == null || child.isNull()) {
            return null;
        }
        return child.asString();
    }
}
