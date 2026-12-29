package app.maltese.yuki.domain.telemetry;

/**
 * Aggregated failed LLM invocation slice grouped by HTTP status code and normalized error type.
 */
public record ErrorBreakdown(
        int statusCode,
        String errorType,
        long count
) {
    public ErrorBreakdown {
        statusCode = Math.max(0, statusCode);
        errorType = (errorType == null || errorType.isBlank()) ? "unknown_error" : errorType;
        count = Math.max(0L, count);
    }
}
