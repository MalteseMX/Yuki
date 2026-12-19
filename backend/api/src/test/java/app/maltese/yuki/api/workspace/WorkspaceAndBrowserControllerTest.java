package app.maltese.yuki.api.workspace;

import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.api.browser.BrowserControlService;
import app.maltese.yuki.api.browser.BrowserController;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.browser.BrowserProvider;
import app.maltese.yuki.domain.browser.BrowserSandbox;
import app.maltese.yuki.domain.browser.BrowserStatus;
import app.maltese.yuki.domain.browser.ViewerProtocol;
import app.maltese.yuki.domain.workspace.WorkspaceFileSystem;
import app.maltese.yuki.domain.workspace.WorkspaceNode;
import app.maltese.yuki.domain.workspace.WorkspaceNodeType;
import app.maltese.yuki.execution.browser.DisabledBrowserProvider;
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

class WorkspaceAndBrowserControllerTest {

    @Test
    void workspaceControllerTranslatesEtagConflictAndBrowserReturns501() {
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

        BrowserController browser = new BrowserController(
                auth, new BrowserControlService(null, new DisabledBrowserProvider()));
        assertThatThrownBy(() -> browser.getBrowser("Bearer tok", assistantId))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code())
                .isEqualTo(ErrorCode.BROWSER_DISABLED);
        assertThatThrownBy(() -> browser.startBrowser("Bearer tok", assistantId))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code())
                .isEqualTo(ErrorCode.BROWSER_DISABLED);
        assertThatThrownBy(() -> browser.pauseBrowser("Bearer tok", assistantId))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code())
                .isEqualTo(ErrorCode.BROWSER_DISABLED);
    }

    @Test
    void enabledBrowserControllerReturnsAppContractAndNeverLeaksSecrets() throws Exception {
        AuthService auth = mock(AuthService.class);
        AssistantRepository assistants = mock(AssistantRepository.class);
        BrowserProvider provider = mock(BrowserProvider.class);

        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID sandboxId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-23T08:00:00Z");

        when(auth.authenticateBearer("Bearer tok"))
                .thenReturn(new AuthPrincipal(userId, UUID.randomUUID(), "u@yuki.dev", false, "user"));
        when(assistants.findById(userId, assistantId)).thenReturn(Optional.of(mock(Assistant.class)));
        when(provider.isEnabled()).thenReturn(true);

        BrowserSandbox running = new BrowserSandbox(
                sandboxId, userId, assistantId, "e2b-sbx-42", "yuki-browser-v1",
                BrowserStatus.RUNNING, "", "SECRET_DEK_CIPHER", "SECRET_ENVD_CIPHER", "SECRET_TRAFFIC_CIPHER",
                now, null, null, now, now);
        BrowserProvider.ViewerTicket viewer = new BrowserProvider.ViewerTicket(
                ViewerProtocol.RFB_WS,
                now.plusSeconds(600),
                "ws://127.0.0.1:8085/ws/rfb?ticket=t1",
                "ws://127.0.0.1:8085/ws/control?ticket=t1",
                "AbCd1234",
                900L);
        when(provider.startOrResume(userId, assistantId))
                .thenReturn(new BrowserProvider.StartResult(running, viewer));

        BrowserSandbox paused = new BrowserSandbox(
                sandboxId, userId, assistantId, "e2b-sbx-42", "yuki-browser-v1",
                BrowserStatus.PAUSED, "", "SECRET_DEK_CIPHER", "SECRET_ENVD_CIPHER", "SECRET_TRAFFIC_CIPHER",
                now, now.plusSeconds(60), now.plusSeconds(55), now, now.plusSeconds(60));
        when(provider.pauseAndBackup(userId, assistantId)).thenReturn(paused);

        BrowserController controller = new BrowserController(auth, new BrowserControlService(assistants, provider));
        BrowserControlService.BrowserStartResultView started = controller.startBrowser("Bearer tok", assistantId);
        assertThat(started.browser().status()).isEqualTo("running");
        assertThat(started.browser().externalId()).isEqualTo("e2b-sbx-42");
        assertThat(started.viewer().rfbWsUrl()).isEqualTo("ws://127.0.0.1:8085/ws/rfb?ticket=t1");
        assertThat(started.viewer().controlWsUrl()).isEqualTo("ws://127.0.0.1:8085/ws/control?ticket=t1");
        assertThat(started.viewer().vncPassword()).isEqualTo("AbCd1234");
        assertThat(started.viewer().runtimeRemainingSec()).isEqualTo(900L);

        String json = new ObjectMapper().writeValueAsString(started);
        assertThat(json).doesNotContain("SECRET_DEK_CIPHER");
        assertThat(json).doesNotContain("SECRET_ENVD_CIPHER");
        assertThat(json).doesNotContain("SECRET_TRAFFIC_CIPHER");

        BrowserControlService.BrowserSandboxView pausedView = controller.pauseBrowser("Bearer tok", assistantId);
        assertThat(pausedView.status()).isEqualTo("paused");
        assertThat(pausedView.lastBackupAt()).isEqualTo(now.plusSeconds(55));
    }
}
