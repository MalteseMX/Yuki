package app.maltese.yuki.domain.admin;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Cross-table operational queries and administrative state toggles backing the admin console.
 * Domain-specific CRUD (model catalog, assistant templates, risk policies) lives on the
 * respective domain repositories.
 */
public interface AdminConsoleRepository {

    AdminOperationalStats loadOperationalStats();

    default Map<UUID, AssistantIdentity> resolveAssistantIdentities(Collection<UUID> assistantIds) {
        return Map.of();
    }

    List<AdminUserSummary> listUsers(String query, String status, int limit, int offset);

    Optional<AdminUserSummary> updateUser(UUID userId, String status, String displayName);

    List<AdminCreditAccountSummary> listCreditAccounts(String query, String status, int limit, int offset);

    Optional<AdminCreditAccountSummary> updateCreditAccountStatus(UUID userId, String status, String frozenReason);

    List<AdminRunSummary> listRuns(String status, Integer minSteps, int limit, int offset);

    Optional<AdminRunTrace> getRunTrace(UUID runId);

    List<AdminToolCallSummary> listToolCalls(
            String status,
            String reviewDecision,
            String toolName,
            int limit,
            int offset);

    List<AdminApprovalSummary> listApprovals(String status, int limit, int offset);

    List<AdminWebhookSummary> listWebhooks(String query, int limit, int offset);

    Optional<AdminWebhookSummary> updateWebhookAdminDisabled(UUID webhookId, boolean disabledByAdmin);
}
