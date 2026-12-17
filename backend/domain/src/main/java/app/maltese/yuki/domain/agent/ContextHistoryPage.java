package app.maltese.yuki.domain.agent;

import java.util.List;

/**
 * Cursor-paginated slice of PostgreSQL {@code context_items} returned by progressive history recall.
 */
public record ContextHistoryPage(
        List<ContextItem> items,
        Long nextCursorId,
        boolean hasMore
) {

    public ContextHistoryPage {
        items = items == null ? List.of() : List.copyOf(items);
    }

    public static ContextHistoryPage empty() {
        return new ContextHistoryPage(List.of(), null, false);
    }
}
