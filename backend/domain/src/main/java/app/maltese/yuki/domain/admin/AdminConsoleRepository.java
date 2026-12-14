package app.maltese.yuki.domain.admin;

import app.maltese.yuki.domain.assistant.AssistantTemplate;
import app.maltese.yuki.domain.audit.RiskPolicy;
import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.shared.JsonObject;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Operational queries and administrative mutations backing the admin console.
 */
public interface AdminConsoleRepository {

    AdminOperationalStats loadOperationalStats();

    List<AdminUserSummary> listUsers(String q, String status, int limit, int offset);

    Optional<AdminUserSummary> updateUser(UUID userId, String status, String displayName);

    List<AdminCreditAccountSummary> listCreditAccounts(String q, String status, int limit, int offset);

    Optional<AdminCreditAccountSummary> updateCreditAccountStatus(UUID userId, String status, String frozenReason);

    List<AssistantTemplate> listAllTemplates();

    AssistantTemplate createTemplate(
            String name,
            String avatarUrl,
            String bio,
            String systemPrompt,
            String defaultModelName,
            JsonObject defaultModelConfig,
            JsonObject defaultToolConfig,
            int sortOrder,
            boolean enabled);

    Optional<AssistantTemplate> updateTemplate(
            UUID templateId,
            String name,
            String avatarUrl,
            String bio,
            String systemPrompt,
            String defaultModelName,
            JsonObject defaultModelConfig,
            JsonObject defaultToolConfig,
            Integer sortOrder,
            Boolean enabled);

    boolean deleteTemplate(UUID templateId);

    List<AdminRunSummary> listRuns(String status, Integer minSteps, int limit, int offset);

    Optional<AdminRunTrace> getRunTrace(UUID runId);

    List<AdminToolCallSummary> listToolCalls(
            String status,
            String reviewDecision,
            String toolName,
            int limit,
            int offset);

    List<AdminApprovalSummary> listApprovals(String status, int limit, int offset);

    List<AdminWebhookSummary> listWebhooks(String q, int limit, int offset);

    Optional<AdminWebhookSummary> updateWebhookAdminDisabled(UUID webhookId, boolean disabledByAdmin);

    List<ModelPrice> listModelPrices(String modelName, int limit);

    Optional<ModelProvider> updateProvider(
            UUID providerId,
            String name,
            String baseUrl,
            String apiKeyEnc,
            String apiKeyHint,
            String keyVersion,
            boolean clearApiKey,
            Integer weight,
            Integer priority,
            Boolean enabled,
            Integer rpmLimit,
            Long tpmLimit,
            JsonObject extraConfig,
            Boolean isDefault);

    default Optional<ModelProvider> updateProvider(
            UUID providerId,
            String name,
            String baseUrl,
            String apiKeyEnc,
            String keyVersion,
            Integer weight,
            Integer priority,
            Boolean enabled,
            Integer rpmLimit,
            Long tpmLimit) {
        return updateProvider(
                providerId, name, baseUrl, apiKeyEnc, null, keyVersion, false,
                weight, priority, enabled, rpmLimit, tpmLimit, null, null);
    }

    boolean deleteProvider(UUID providerId);

    List<RiskPolicy> listRiskPolicyHistory(int limit);
}
