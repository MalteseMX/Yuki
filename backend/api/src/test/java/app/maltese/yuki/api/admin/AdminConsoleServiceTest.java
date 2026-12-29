package app.maltese.yuki.api.admin;

import app.maltese.yuki.api.analytics.AdminOverviewService;
import app.maltese.yuki.runtime.cache.CacheInvalidationPublisher;
import app.maltese.yuki.runtime.cache.CachedAssistantTemplateRepository;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.domain.admin.AdminConsoleRepository;
import app.maltese.yuki.domain.admin.AdminOperationalStats;
import app.maltese.yuki.domain.admin.AdminUserSummary;
import app.maltese.yuki.domain.assistant.AssistantTemplate;
import app.maltese.yuki.domain.assistant.AssistantTemplateRepository;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.shared.JsonObject;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminConsoleServiceTest {

    @Test
    void validatesUserStatusRecordsAuditAndInvalidatesTemplateCache() {
        AdminConsoleRepository adminRepo = mock(AdminConsoleRepository.class);
        AuditEventRepository auditRepo = mock(AuditEventRepository.class);
        AssistantTemplateRepository tplDelegate = mock(AssistantTemplateRepository.class);
        CachedAssistantTemplateRepository cachedTemplates =
                new CachedAssistantTemplateRepository(tplDelegate, Duration.ofMinutes(5));
        CacheInvalidationPublisher publisher = mock(CacheInvalidationPublisher.class);
        ObjectMapper mapper = new ObjectMapper();

        AdminConsoleService svc = new AdminConsoleService(
                adminRepo, null, auditRepo, cachedTemplates, null, publisher, null, mapper);

        UUID adminId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        assertThatThrownBy(() -> svc.updateUser(adminId, userId, "invalid_status", null))
                .isInstanceOf(ApiException.class);

        when(adminRepo.updateUser(userId, "suspended", null)).thenReturn(Optional.of(new AdminUserSummary(
                userId, "a@b.com", "alice", "Alice", "suspended", false, 2L,
                100_000L, 0L, 100_000L, "active", Instant.now(), Instant.now())));

        AdminUserSummary updated = svc.updateUser(adminId, userId, "suspended", null);
        assertThat(updated.status()).isEqualTo("suspended");
        verify(auditRepo).record(any());

        UUID tplId = UUID.randomUUID();
        when(adminRepo.createTemplate(any(), any(), any(), any(), any(), any(), any(), anyInt(), anyBoolean()))
                .thenReturn(new AssistantTemplate(
                        tplId, "Analyst", "", "Bio", "Prompt", "gpt-5",
                        JsonObject.EMPTY_OBJECT, JsonObject.EMPTY_OBJECT, 1, true, Instant.now(), Instant.now()));
        when(tplDelegate.listEnabled()).thenReturn(List.of());

        cachedTemplates.listEnabled();
        svc.createTemplate(adminId, "Analyst", "", "Bio", "Prompt", "gpt-5", null, null, 1, true);
        verify(publisher).publish(eq(CacheInvalidationPublisher.SCOPE_ASSISTANT_TEMPLATES));
    }

    @Test
    void overviewCombinesClickHouseFallbackWithPostgresOperationalStats() {
        AdminConsoleRepository adminRepo = mock(AdminConsoleRepository.class);
        when(adminRepo.loadOperationalStats()).thenReturn(
                new AdminOperationalStats(12, 11, 1, 25, 5_000_000L, 1, 2, 0, 3));

        Clock fixed = Clock.fixed(Instant.parse("2026-12-16T12:00:00Z"), ZoneOffset.UTC);
        AdminOverviewService overviewSvc = new AdminOverviewService(null, adminRepo, fixed);
        AdminOverviewService.AdminOverviewView view = overviewSvc.getFullOverview(null, null, null);

        assertThat(view.analyticsSource()).isEqualTo("disabled");
        assertThat(view.operational().totalUsers()).isEqualTo(12);
        assertThat(view.operational().pendingApprovals()).isEqualTo(3);
    }
}
