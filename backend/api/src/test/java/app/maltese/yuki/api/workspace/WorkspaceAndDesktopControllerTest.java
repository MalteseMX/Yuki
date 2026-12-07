package app.maltese.yuki.api.workspace;

import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.api.desktop.DesktopController;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.domain.workspace.WorkspaceFileSystem;
import app.maltese.yuki.domain.workspace.WorkspaceNode;
import app.maltese.yuki.domain.workspace.WorkspaceNodeType;
import app.maltese.yuki.execution.desktop.DisabledDesktopProvider;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

import java.time.Instant;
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
        when(auth.authenticateBearer("Bearer tok"))
                .thenReturn(new AuthPrincipal(userId, UUID.randomUUID(), "u@yuki.dev", false, "user"));

        WorkspaceFileSystem fs = mock(WorkspaceFileSystem.class);
        HttpServletRequest req = mock(HttpServletRequest.class);
        WorkspaceController ws = new WorkspaceController(auth, fs);

        WorkspaceNode node = new WorkspaceNode(
                UUID.randomUUID(), userId, "weekly-plan.md", "", "weekly-plan.md",
                WorkspaceNodeType.FILE, "text/markdown", 12, "etag-2", 2, "k", "# Plan", Instant.now(), Instant.now());
        when(fs.writeTextFile(eq(userId), eq("weekly-plan.md"), eq("# Plan"), eq("etag-1")))
                .thenReturn(node);

        var res = ws.writeFile("Bearer tok", "\"etag-1\"",
                new WorkspaceController.WriteFileRequest("weekly-plan.md", "# Plan"), req);
        assertThat(res.data().etag()).isEqualTo("etag-2");

        when(fs.writeTextFile(eq(userId), eq("weekly-plan.md"), eq("stale"), eq("bad-etag")))
                .thenThrow(new IllegalStateException("etag mismatch"));
        assertThatThrownBy(() -> ws.writeFile("Bearer tok", "bad-etag",
                new WorkspaceController.WriteFileRequest("weekly-plan.md", "stale"), req))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code())
                .isEqualTo(ErrorCode.CONFLICT);

        DesktopController desktop = new DesktopController(auth, new DisabledDesktopProvider());
        assertThatThrownBy(() -> desktop.status("Bearer tok", req))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code())
                .isEqualTo(ErrorCode.DESKTOP_DISABLED);
    }
}
