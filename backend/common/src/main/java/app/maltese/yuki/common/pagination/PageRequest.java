package app.maltese.yuki.common.pagination;

/**
 * Offset pagination request for list endpoints.
 */
public record PageRequest(int limit, int offset) {

    public static final int DEFAULT_LIMIT = 50;
    public static final int MAX_LIMIT = 200;

    public PageRequest {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_LIMIT);
        }
        if (offset < 0) {
            throw new IllegalArgumentException("offset must not be negative");
        }
    }

    public static PageRequest firstPage() {
        return new PageRequest(DEFAULT_LIMIT, 0);
    }

    public static PageRequest of(Integer limit, Integer offset) {
        return new PageRequest(
                limit == null ? DEFAULT_LIMIT : limit,
                offset == null ? 0 : offset);
    }
}
