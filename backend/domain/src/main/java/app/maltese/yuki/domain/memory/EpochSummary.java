package app.maltese.yuki.domain.memory;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

public record EpochSummary(
        UUID id,
        UUID userId,
        UUID assistantId,
        int epoch,
        EpochSummaryStatus status,
        String summaryMd,
        String summaryText,
        String lang,
        int sourceTokens,
        int summaryTokens,
        String model,
        int attempts,
        String errorMessage,
        Instant timeFrom,
        Instant timeTo,
        Instant finishedAt,
        Instant indexedAt,
        Instant createdAt,
        Instant updatedAt
) {
    public EpochSummary {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requirePositive(epoch, "epoch");
        DomainPreconditions.requireNonNull(status, "status");
        summaryMd = summaryMd == null ? "" : summaryMd;
        summaryText = summaryText == null ? "" : summaryText;
        lang = (lang == null || lang.isBlank()) ? "zh" : lang;
        model = model == null ? "" : model;
        errorMessage = errorMessage == null ? "" : errorMessage;
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
        DomainPreconditions.requireNonNull(updatedAt, "updatedAt");
    }
}
