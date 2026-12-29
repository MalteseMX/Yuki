package app.maltese.yuki.domain.agent;

import app.maltese.yuki.domain.shared.DomainPreconditions;

/**
 * Delta or baseline rendering of per-assistant L1 Core Memory for dynamic reminder injection.
 */
public record CoreMemoryDelta(
        long fromRev,
        long toRev,
        boolean baseline,
        String renderedText
) {

    public CoreMemoryDelta {
        DomainPreconditions.requireNonNegative(fromRev, "fromRev");
        DomainPreconditions.requireNonNegative(toRev, "toRev");
        if (toRev < fromRev) {
            throw new IllegalArgumentException("toRev must be >= fromRev");
        }
        renderedText = renderedText == null ? "" : renderedText;
    }

    public boolean hasContent() {
        return !renderedText.isBlank();
    }
}
