package app.maltese.yuki.execution.tool;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

/**
 * Lightweight JSON Schema validator for tool call arguments (object root, required properties,
 * and primitive/composite property type checks).
 */
public final class JsonSchemaValidator {

    private final ObjectMapper mapper;

    public JsonSchemaValidator(ObjectMapper mapper) {
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    public List<String> validate(String schemaJson, String argumentsJson) {
        List<String> errors = new ArrayList<>();
        JsonNode args;
        try {
            String raw = (argumentsJson == null || argumentsJson.isBlank()) ? "{}" : argumentsJson;
            args = mapper.readTree(raw);
        } catch (RuntimeException ex) {
            return List.of("arguments is not valid JSON: " + ex.getMessage());
        }
        if (!args.isObject()) {
            return List.of("arguments must be a JSON object");
        }
        if (schemaJson == null || schemaJson.isBlank()) {
            return List.of();
        }

        JsonNode schema;
        try {
            schema = mapper.readTree(schemaJson);
        } catch (RuntimeException ex) {
            return List.of();
        }

        JsonNode required = schema.get("required");
        if (required != null && required.isArray()) {
            for (JsonNode req : required) {
                String field = req.asString();
                if (!args.has(field) || args.get(field).isNull()) {
                    errors.add("missing required parameter: " + field);
                }
            }
        }

        JsonNode properties = schema.get("properties");
        if (properties != null && properties.isObject()) {
            properties.properties().forEach(entry -> {
                String field = entry.getKey();
                JsonNode propSchema = entry.getValue();
                if (!args.has(field) || args.get(field).isNull()) {
                    return;
                }
                JsonNode typeNode = propSchema.get("type");
                if (typeNode == null || !typeNode.isString()) {
                    return;
                }
                String expectedType = typeNode.asString();
                JsonNode val = args.get(field);
                if (!matchesType(expectedType, val)) {
                    errors.add("parameter '" + field + "' must be of type " + expectedType);
                }
            });
        }
        return errors;
    }

    private static boolean matchesType(String expected, JsonNode val) {
        return switch (expected) {
            case "string" -> val.isString();
            case "integer" -> val.isIntegralNumber();
            case "number" -> val.isNumber();
            case "boolean" -> val.isBoolean();
            case "array" -> val.isArray();
            case "object" -> val.isObject();
            default -> true;
        };
    }
}
