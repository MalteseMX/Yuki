package app.maltese.yuki.domain.memory;

import app.maltese.yuki.domain.shared.DomainPreconditions;

public record NewEpochSummaryChunk(
        int chunkIndex,
        String headingPath,
        String contentMd,
        String contentText,
        int tokenCount,
        String lang
) {
    public NewEpochSummaryChunk {
        DomainPreconditions.requireNonNegative(chunkIndex, "chunkIndex");
        headingPath = headingPath == null ? "" : headingPath;
        DomainPreconditions.requireNonBlank(contentMd, "contentMd");
        contentText = contentText == null ? "" : contentText;
        DomainPreconditions.requireNonNegative(tokenCount, "tokenCount");
        lang = (lang == null || lang.isBlank()) ? "zh" : lang;
    }
}
