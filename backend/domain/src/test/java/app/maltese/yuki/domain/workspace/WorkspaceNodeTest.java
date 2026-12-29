package app.maltese.yuki.domain.workspace;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkspaceNodeTest {

    @Test
    void normalizesRelativePathAndRejectsTraversal() {
        Instant now = Instant.now();
        WorkspaceNode node = new WorkspaceNode(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "/research-notes/plan.md",
                "/research-notes/",
                "plan.md",
                WorkspaceNodeType.FILE,
                "text/markdown",
                128,
                "etag-1",
                1,
                "assistants/1/plan.md",
                "# Plan",
                now,
                now);
        assertThat(node.path()).isEqualTo("research-notes/plan.md");
        assertThat(node.parentPath()).isEqualTo("research-notes");

        assertThatThrownBy(() -> new WorkspaceNode(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "../escape.txt",
                "",
                "escape.txt",
                WorkspaceNodeType.FILE,
                "text/plain",
                1,
                "",
                1,
                "",
                "",
                now,
                now)).isInstanceOf(IllegalArgumentException.class);
    }
}
