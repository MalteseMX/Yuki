package app.maltese.yuki.domain.memory;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

public record EpochSummaryChunk(
        UUID id,
        UUID summaryId,
        UUID userId,
        UUID assistantId,
        int epoch,
        int chunkIndex,
        String headingPath,
        String contentMd,
        String contentText,
        int tokenCount,
        String lang,
        Instant createdAt
) {
    public EpochSummaryChunk {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(summaryId, "summaryId");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requirePositive(epoch, "epoch");
        DomainPreconditions.requireNonNegative(chunkIndex, "chunkIndex");
        headingPath = headingPath == null ? "" : headingPath;
        DomainPreconditions.requireNonBlank(contentMd, "contentMd");
        contentText = contentText == null ? "" : contentText;
        DomainPreconditions.requireNonNegative(tokenCount, "tokenCount");
        lang = (lang == null || lang.isBlank()) ? "zh" : lang;
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
    }
}
