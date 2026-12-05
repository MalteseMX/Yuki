package app.maltese.yuki.domain.shared;

/**
 * Raw JSON payload wrapper stored in JSONB or passed through wire contracts without pulling Jackson into domain.
 */
public record JsonObject(String raw) {

    public static final JsonObject EMPTY_OBJECT = new JsonObject("{}");
    public static final JsonObject EMPTY_ARRAY = new JsonObject("[]");

    public JsonObject {
        DomainPreconditions.requireNonBlank(raw, "raw");
    }
}
