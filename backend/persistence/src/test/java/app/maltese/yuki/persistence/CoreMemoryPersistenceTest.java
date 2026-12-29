package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.NewAssistant;
import app.maltese.yuki.domain.memory.CoreMemoryAuthor;
import app.maltese.yuki.domain.memory.CoreMemoryEntry;
import app.maltese.yuki.domain.memory.CoreMemoryRevision;
import app.maltese.yuki.domain.memory.CoreMemoryTree;
import app.maltese.yuki.domain.shared.RawJson;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CoreMemoryPersistenceTest {

    private static PostgresTestContainerSupport.IsolatedDatabase db;

    @BeforeAll
    static void setUp() {
        db = PostgresTestContainerSupport.openIsolatedDatabase("core_memory");
    }

    @AfterAll
    static void tearDown() {
        if (db != null) {
            db.close();
        }
    }

    @Test
    void upsertsTracksRevisionsIsolatesByAssistantAndSoftDeletesEntries() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(db.dsl());
        JooqAssistantRepository assistants = new JooqAssistantRepository(db.dsl());
        JooqCoreMemoryRepository coreMemory = new JooqCoreMemoryRepository(db.dsl());

        UserAccount user = users.create(new NewUserAccount(
                "mem@example.com", "memuser", "hash", "Mem User", "", RawJson.EMPTY_OBJECT));
        Assistant researcher = assistants.create(new NewAssistant(
                user.id(), "Researcher", null, "Bio", "Prompt", "gpt-5.2",
                RawJson.EMPTY_OBJECT, RawJson.EMPTY_OBJECT));
        Assistant planner = assistants.create(new NewAssistant(
                user.id(), "Planner", null, "Bio", "Prompt", "gpt-5.2",
                RawJson.EMPTY_OBJECT, RawJson.EMPTY_OBJECT));

        CoreMemoryEntry first = coreMemory.upsertEntry(
                user.id(), researcher.id(), "preferences", "Preferences", "coffee",
                "Prefers pour-over light roast", CoreMemoryAuthor.MAIN_AGENT, null, 1);
        CoreMemoryEntry updated = coreMemory.upsertEntry(
                user.id(), researcher.id(), "preferences", "Preferences", "coffee",
                "Prefers pour-over Ethiopian light roast", CoreMemoryAuthor.MAIN_AGENT, null, 2);
        assertThat(updated.id()).isEqualTo(first.id());
        assertThat(updated.rev()).isGreaterThan(first.rev());

        CoreMemoryTree researcherTree = coreMemory.loadTree(user.id(), researcher.id());
        assertThat(researcherTree.latestRev()).isEqualTo(updated.rev());
        assertThat(researcherTree.sections()).hasSize(1);
        assertThat(researcherTree.sections().get(0).entries()).hasSize(1);
        assertThat(coreMemory.loadTree(user.id(), planner.id()).sections()).isEmpty();

        List<CoreMemoryRevision> revisions = coreMemory.listRevisionsAfter(user.id(), researcher.id(), first.rev());
        assertThat(revisions).hasSize(1);
        assertThat(revisions.get(0).valueAfter()).contains("Ethiopian");

        CoreMemoryRevision deleteRevision = coreMemory
                .deleteEntryById(user.id(), researcher.id(), updated.id(), CoreMemoryAuthor.USER)
                .orElseThrow();
        assertThat(deleteRevision.op()).isEqualTo("delete");
        assertThat(coreMemory.loadTree(user.id(), researcher.id()).sections().get(0).entries()).isEmpty();
    }
}
