package app.maltese.yuki.common.pagination;

import java.util.List;

/**
 * Paginated query response wrapper.
 */
public record PageResult<T>(List<T> items, long total, int limit, int offset) {

    public PageResult {
        if (items == null) {
            throw new IllegalArgumentException("items must not be null");
        }
        if (total < 0) {
            throw new IllegalArgumentException("total must not be negative");
        }
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive");
        }
        if (offset < 0) {
            throw new IllegalArgumentException("offset must not be negative");
        }
        items = List.copyOf(items);
    }

    public boolean hasMore() {
        return offset + items.size() < total;
    }
}
