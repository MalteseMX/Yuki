package app.maltese.yuki.execution.browser;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Separates the in-sandbox daemon token ({@code X-Yuki-Sandbox-Token}, injected via
 * {@code YUKI_TRAFFIC_TOKEN}) from the optional E2B edge-proxy access token
 * ({@code e2b-traffic-access-token}) so E2B proxy credentials never overwrite daemon auth.
 */
public record SandboxAuthTokens(String daemonToken, String e2bTrafficToken) {

    public static final SandboxAuthTokens EMPTY = new SandboxAuthTokens("", "");

    public SandboxAuthTokens {
        daemonToken = daemonToken == null ? "" : daemonToken.trim();
        e2bTrafficToken = e2bTrafficToken == null ? "" : e2bTrafficToken.trim();
    }

    public static SandboxAuthTokens daemonOnly(String daemonToken) {
        return new SandboxAuthTokens(daemonToken, "");
    }

    public String encode(ObjectMapper mapper) {
        if (e2bTrafficToken.isBlank()) {
            return daemonToken;
        }
        ObjectMapper effective = mapper == null ? new ObjectMapper() : mapper;
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("daemonToken", daemonToken);
        payload.put("e2bTrafficToken", e2bTrafficToken);
        return effective.writeValueAsString(payload);
    }

    public static SandboxAuthTokens decode(String raw, ObjectMapper mapper) {
        if (raw == null || raw.isBlank()) {
            return EMPTY;
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("{")) {
            try {
                ObjectMapper effective = mapper == null ? new ObjectMapper() : mapper;
                JsonNode node = effective.readTree(trimmed);
                if (node.isObject() && (node.has("daemonToken") || node.has("e2bTrafficToken"))) {
                    return new SandboxAuthTokens(
                            node.path("daemonToken").asString(""),
                            node.path("e2bTrafficToken").asString(""));
                }
            } catch (RuntimeException ignored) {
                // Fall back to treating raw string as a legacy single daemon token.
            }
        }
        return daemonOnly(trimmed);
    }
}
