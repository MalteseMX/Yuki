package app.maltese.yuki.domain.shared;

/**
 * Six-level reasoning effort enum aligned with OpenAI Responses API.
 */
public enum ReasoningEffort implements WireEnum {
    NONE("none"),
    LOW("low"),
    MEDIUM("medium"),
    HIGH("high"),
    XHIGH("xhigh"),
    MAX("max");

    private final String wireValue;

    ReasoningEffort(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public static ReasoningEffort fromWire(String raw) {
        return WireEnums.fromWire(ReasoningEffort.class, raw);
    }

    public static ReasoningEffort parseOrDefault(String raw, ReasoningEffort fallback) {
        ReasoningEffort effectiveFallback = fallback == null ? NONE : fallback;
        if (raw == null || raw.isBlank()) {
            return effectiveFallback;
        }
        String normalized = raw.trim().toLowerCase(java.util.Locale.ROOT);
        if ("off".equals(normalized) || "none".equals(normalized)) {
            return NONE;
        }
        try {
            return fromWire(normalized);
        } catch (IllegalArgumentException ex) {
            return effectiveFallback;
        }
    }
}
