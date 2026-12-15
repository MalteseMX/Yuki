package app.maltese.yuki.api.workspace;

import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.api.desktop.DesktopControlService;
import app.maltese.yuki.api.desktop.DesktopController;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.desktop.DesktopProvider;
import app.maltese.yuki.domain.desktop.DesktopSandbox;
import app.maltese.yuki.domain.desktop.DesktopStatus;
import app.maltese.yuki.domain.desktop.ViewerProtocol;
import app.maltese.yuki.domain.workspace.WorkspaceFileSystem;
import app.maltese.yuki.domain.workspace.WorkspaceNode;
import app.maltese.yuki.domain.workspace.WorkspaceNodeType;
import app.maltese.yuki.execution.desktop.DisabledDesktopProvider;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorkspaceAndDesktopControllerTest {

    @Test
    void workspaceControllerTranslatesEtagConflictAndDesktopReturns501() {
        AuthService auth = mock(AuthService.class);
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        when(auth.authenticateBearer("Bearer tok"))
                .thenReturn(new AuthPrincipal(userId, UUID.randomUUID(), "u@yuki.dev", false, "user"));

        WorkspaceFileSystem fs = mock(WorkspaceFileSystem.class);
        WorkspaceController ws = new WorkspaceController(auth, fs);

        WorkspaceNode node = new WorkspaceNode(
                UUID.randomUUID(), userId, assistantId, "weekly-plan.md", "", "weekly-plan.md",
                WorkspaceNodeType.FILE, "text/markdown", 12, "etag-2", 2, "k", "# Plan", Instant.now(), Instant.now());
        when(fs.writeTextFile(eq(userId), eq(assistantId), eq("weekly-plan.md"), eq("# Plan"), eq("etag-1")))
                .thenReturn(node);

        WorkspaceNode saved = ws.writeFile("Bearer tok", "\"etag-1\"", assistantId,
                new WorkspaceController.WriteFileRequest("weekly-plan.md", "# Plan"));
        assertThat(saved.etag()).isEqualTo("etag-2");
        assertThat(saved.assistantId()).isEqualTo(assistantId);

        when(fs.writeTextFile(eq(userId), eq(assistantId), eq("weekly-plan.md"), eq("stale"), eq("bad-etag")))
                .thenThrow(new IllegalStateException("etag mismatch"));
        assertThatThrownBy(() -> ws.writeFile("Bearer tok", "bad-etag", assistantId,
                new WorkspaceController.WriteFileRequest("weekly-plan.md", "stale")))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code())
                .isEqualTo(ErrorCode.CONFLICT);

        DesktopController desktop = new DesktopController(
                auth, new DesktopControlService(null, new DisabledDesktopProvider()));
        assertThatThrownBy(() -> desktop.getDesktop("Bearer tok", assistantId))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code())
                .isEqualTo(ErrorCode.DESKTOP_DISABLED);
        assertThatThrownBy(() -> desktop.startDesktop("Bearer tok", assistantId))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code())
                .isEqualTo(ErrorCode.DESKTOP_DISABLED);
        assertThatThrownBy(() -> desktop.pauseDesktop("Bearer tok", assistantId))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code())
                .isEqualTo(ErrorCode.DESKTOP_DISABLED);
    }

    @Test
    void enabledDesktopControllerReturnsAppContractAndNeverLeaksSecrets() throws Exception {
        AuthService auth = mock(AuthService.class);
        AssistantRepository assistants = mock(AssistantRepository.class);
        DesktopProvider provider = mock(DesktopProvider.class);

        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID sandboxId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-17T08:00:00Z");

        when(auth.authenticateBearer("Bearer tok"))
                .thenReturn(new AuthPrincipal(userId, UUID.randomUUID(), "u@yuki.dev", false, "user"));
        when(assistants.findById(userId, assistantId)).thenReturn(Optional.of(mock(Assistant.class)));
        when(provider.isEnabled()).thenReturn(true);

        DesktopSandbox running = new DesktopSandbox(
                sandboxId, userId, assistantId, "e2b-sbx-42", "yuki-desktop-v1",
                DesktopStatus.RUNNING, "", "SECRET_DEK_CIPHER", "SECRET_ENVD_CIPHER", "SECRET_TRAFFIC_CIPHER",
                now, null, null, now, now);
        DesktopProvider.ViewerTicket viewer = new DesktopProvider.ViewerTicket(
                ViewerProtocol.RFB_WS,
                now.plusSeconds(600),
                "ws://127.0.0.1:8085/ws/rfb?ticket=t1",
                "ws://127.0.0.1:8085/ws/control?ticket=t1",
                "AbCd1234",
                900L);
        when(provider.startOrResume(userId, assistantId))
                .thenReturn(new DesktopProvider.StartResult(running, viewer));

        DesktopSandbox paused = new DesktopSandbox(
                sandboxId, userId, assistantId, "e2b-sbx-42", "yuki-desktop-v1",
                DesktopStatus.PAUSED, "", "SECRET_DEK_CIPHER", "SECRET_ENVD_CIPHER", "SECRET_TRAFFIC_CIPHER",
                now, now.plusSeconds(60), now.plusSeconds(55), now, now.plusSeconds(60));
        when(provider.pauseAndBackup(userId, assistantId)).thenReturn(paused);

        DesktopController controller = new DesktopController(auth, new DesktopControlService(assistants, provider));
        DesktopControlService.DesktopStartResultView started = controller.startDesktop("Bearer tok", assistantId);
        assertThat(started.desktop().status()).isEqualTo("running");
        assertThat(started.desktop().externalId()).isEqualTo("e2b-sbx-42");
        assertThat(started.viewer().rfbWsUrl()).isEqualTo("ws://127.0.0.1:8085/ws/rfb?ticket=t1");
        assertThat(started.viewer().controlWsUrl()).isEqualTo("ws://127.0.0.1:8085/ws/control?ticket=t1");
        assertThat(started.viewer().vncPassword()).isEqualTo("AbCd1234");
        assertThat(started.viewer().runtimeRemainingSec()).isEqualTo(900L);

        String json = new ObjectMapper().writeValueAsString(started);
        assertThat(json).doesNotContain("SECRET_DEK_CIPHER");
        assertThat(json).doesNotContain("SECRET_ENVD_CIPHER");
        assertThat(json).doesNotContain("SECRET_TRAFFIC_CIPHER");

        DesktopControlService.DesktopSandboxView pausedView = controller.pauseDesktop("Bearer tok", assistantId);
        assertThat(pausedView.status()).isEqualTo("paused");
        assertThat(pausedView.lastBackupAt()).isEqualTo(now.plusSeconds(55));
    }
}
