package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.NewAssistant;
import app.maltese.yuki.domain.shared.RawJson;
import app.maltese.yuki.domain.workspace.WorkspaceNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkspaceNodePersistenceTest {

    private static PostgresTestContainerSupport.IsolatedDatabase db;

    @BeforeAll
    static void setUp() {
        db = PostgresTestContainerSupport.openIsolatedDatabase("workspace_nodes");
    }

    @AfterAll
    static void tearDown() {
        if (db != null) {
            db.close();
        }
    }

    @Test
    void isolatesPerAssistantEnforcesEtagLockAndSupportsSearchMoveAndSubtreeDelete() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(db.dsl());
        JooqAssistantRepository assistants = new JooqAssistantRepository(db.dsl());
        JooqWorkspaceNodeRepository nodes = new JooqWorkspaceNodeRepository(db.dsl());

        UserAccount user = users.create(new NewUserAccount(
                "workspace@example.com", "workspace_user", "hash", "Workspace User", "", RawJson.EMPTY_OBJECT));
        Assistant coder = assistants.create(new NewAssistant(
                user.id(), "Coder", null, "", "", "gpt-5.2", RawJson.EMPTY_OBJECT, RawJson.EMPTY_OBJECT));
        Assistant planner = assistants.create(new NewAssistant(
                user.id(), "Planner", null, "", "", "gpt-5.2", RawJson.EMPTY_OBJECT, RawJson.EMPTY_OBJECT));

        nodes.upsertDirectory(user.id(), coder.id(), "research-notes");
        WorkspaceNode firstVersion = nodes.upsertFile(
                user.id(), coder.id(), "research-notes/plan.md", "text/markdown", 12,
                "etag-1", null, "ws/a1/plan-v1.md", "Deep work mornings");
        assertThat(firstVersion.version()).isEqualTo(1L);
        assertThat(nodes.findActiveByPath(user.id(), planner.id(), "research-notes/plan.md")).isEmpty();

        assertThatThrownBy(() -> nodes.upsertFile(
                user.id(), coder.id(), "research-notes/plan.md", "text/markdown", 20,
                "etag-2", "wrong-etag", "ws/a1/plan-v2.md", "Updated"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("etag mismatch");

        WorkspaceNode secondVersion = nodes.upsertFile(
                user.id(), coder.id(), "research-notes/plan.md", "text/markdown", 20,
                "etag-2", "etag-1", "ws/a1/plan-v2.md", "Deep work schedule");
        assertThat(secondVersion.version()).isEqualTo(2L);
        assertThat(nodes.listChildren(user.id(), coder.id(), "research-notes")).hasSize(1);

        assertThat(nodes.searchByPathOrPreview(user.id(), coder.id(), "deep work", 10))
                .extracting(WorkspaceNode::path)
                .containsExactly("research-notes/plan.md");

        WorkspaceNode moved = nodes.moveSubtree(user.id(), coder.id(), "research-notes", "daily-planner");
        assertThat(moved.path()).isEqualTo("daily-planner");
        assertThat(nodes.findActiveByPath(user.id(), coder.id(), "daily-planner/plan.md")).isPresent();
        assertThat(nodes.findActiveByPath(user.id(), coder.id(), "research-notes/plan.md")).isEmpty();
        assertThat(nodes.listSubtree(user.id(), coder.id(), "daily-planner")).hasSize(2);

        int deleted = nodes.softDeleteSubtree(user.id(), coder.id(), "daily-planner");
        assertThat(deleted).isEqualTo(2);
        assertThat(nodes.findActiveByPath(user.id(), coder.id(), "daily-planner/plan.md")).isEmpty();
    }
}
