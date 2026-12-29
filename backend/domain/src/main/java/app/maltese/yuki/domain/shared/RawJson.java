package app.maltese.yuki.domain.shared;

/**
 * Raw JSON payload wrapper stored in JSONB or passed through wire contracts without pulling Jackson into domain.
 */
public record RawJson(String raw) {

    public static final RawJson EMPTY_OBJECT = new RawJson("{}");
    public static final RawJson EMPTY_ARRAY = new RawJson("[]");

    public RawJson {
        DomainPreconditions.requireNonBlank(raw, "raw");
    }
}
