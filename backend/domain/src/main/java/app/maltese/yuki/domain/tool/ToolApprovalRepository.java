package app.maltese.yuki.domain.tool;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ToolApprovalRepository {

    ToolApproval create(NewToolApproval approval);

    Optional<ToolApproval> findById(UUID userId, UUID approvalId);

    List<ToolApproval> listByAssistant(UUID userId, UUID assistantId, ToolApprovalStatus statusFilter, int limit);

    /**
     * Atomically transitions a {@code pending} non-expired approval to {@code approved} or {@code rejected}.
     */
    Optional<ToolApproval> decide(
            UUID userId,
            UUID approvalId,
            ToolApprovalStatus decision,
            String note,
            Instant now);

    int expirePending(Instant now, int batchLimit);
}
