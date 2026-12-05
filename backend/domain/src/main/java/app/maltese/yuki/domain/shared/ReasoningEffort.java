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
}
