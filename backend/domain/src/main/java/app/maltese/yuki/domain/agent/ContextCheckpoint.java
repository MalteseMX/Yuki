package app.maltese.yuki.domain.agent;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

public record ContextCheckpoint(
        long id,
        UUID userId,
        UUID conversationId,
        int epoch,
        String summaryText,
        String coreBaselineSnapshot,
        long baselineCoreRev,
        long coversUntilItemId,
        long coversUntilSeq,
        int tokenCount,
        Instant createdAt
) {

    public ContextCheckpoint {
        DomainPreconditions.requirePositive(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(conversationId, "conversationId");
        DomainPreconditions.requirePositive(epoch, "epoch");
        summaryText = summaryText == null ? "" : summaryText;
        coreBaselineSnapshot = coreBaselineSnapshot == null ? "" : coreBaselineSnapshot;
        DomainPreconditions.requireNonNegative(baselineCoreRev, "baselineCoreRev");
        DomainPreconditions.requireNonNegative(coversUntilItemId, "coversUntilItemId");
        DomainPreconditions.requireNonNegative(coversUntilSeq, "coversUntilSeq");
        DomainPreconditions.requireNonNegative(tokenCount, "tokenCount");
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
    }
}
