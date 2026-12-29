package app.maltese.yuki.api.workspace;

import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.domain.workspace.WorkspaceFileSystem;
import app.maltese.yuki.domain.workspace.WorkspaceNode;
import app.maltese.yuki.domain.workspace.WorkspaceNodeType;
import app.maltese.yuki.domain.workspace.WorkspaceOperationException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorkspaceControllerTest {

    @Test
    void writesFilesWithQuotedEtagAndTranslatesConflictAndNotFoundExceptions() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        AuthPrincipal principal = new AuthPrincipal(userId, UUID.randomUUID(), "u@yuki.dev", false, "user");

        WorkspaceFileSystem fileSystem = mock(WorkspaceFileSystem.class);
        WorkspaceController controller = new WorkspaceController(fileSystem);

        WorkspaceNode node = new WorkspaceNode(
                UUID.randomUUID(), userId, assistantId, "weekly-plan.md", "", "weekly-plan.md",
                WorkspaceNodeType.FILE, "text/markdown", 12, "etag-2", 2, "k", "# Plan", Instant.now(), Instant.now());
        when(fileSystem.writeTextFile(eq(userId), eq(assistantId), eq("weekly-plan.md"), eq("# Plan"), eq("etag-1")))
                .thenReturn(node);

        WorkspaceNode saved = controller.writeFile(principal, "\"etag-1\"", assistantId,
                new WorkspaceController.WriteFileRequest("weekly-plan.md", "# Plan"));
        assertThat(saved.etag()).isEqualTo("etag-2");
        assertThat(saved.assistantId()).isEqualTo(assistantId);

        when(fileSystem.writeTextFile(eq(userId), eq(assistantId), eq("weekly-plan.md"), eq("stale"), eq("bad-etag")))
                .thenThrow(WorkspaceOperationException.conflict("etag mismatch"));
        assertThatThrownBy(() -> controller.writeFile(principal, "bad-etag", assistantId,
                new WorkspaceController.WriteFileRequest("weekly-plan.md", "stale")))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).code())
                .isEqualTo(ErrorCode.CONFLICT);

        when(fileSystem.delete(eq(userId), eq(assistantId), eq("missing.md"), eq(false)))
                .thenThrow(WorkspaceOperationException.notFound("path not found: missing.md"));
        assertThatThrownBy(() -> controller.deleteNode(principal, assistantId, "missing.md", false))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).code())
                .isEqualTo(ErrorCode.NOT_FOUND);
    }
}
