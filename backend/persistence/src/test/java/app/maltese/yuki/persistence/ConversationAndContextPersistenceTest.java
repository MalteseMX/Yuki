package app.maltese.yuki.persistence;

import app.maltese.yuki.common.pagination.PageRequest;
import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.agent.AgentRun;
import app.maltese.yuki.domain.agent.AgentRunStatus;
import app.maltese.yuki.domain.agent.ContextCheckpoint;
import app.maltese.yuki.domain.agent.ContextItem;
import app.maltese.yuki.domain.agent.ContextItemType;
import app.maltese.yuki.domain.agent.NewAgentRun;
import app.maltese.yuki.domain.agent.NewContextCheckpoint;
import app.maltese.yuki.domain.agent.NewContextItem;
import app.maltese.yuki.domain.agent.TriggerType;
import app.maltese.yuki.domain.conversation.Conversation;
import app.maltese.yuki.domain.conversation.ConversationUpdate;
import app.maltese.yuki.domain.conversation.Folder;
import app.maltese.yuki.domain.conversation.Message;
import app.maltese.yuki.domain.conversation.MessageRole;
import app.maltese.yuki.domain.conversation.NewConversation;
import app.maltese.yuki.domain.conversation.NewFolder;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.shared.ReasoningEffort;
import app.maltese.yuki.domain.shared.TokenUsage;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class ConversationAndContextPersistenceTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17")
            .withDatabaseName("yuki")
            .withUsername("yuki")
            .withPassword("yukipassword");

    private static HikariDataSource dataSource;
    private static DSLContext dsl;

    @BeforeAll
    static void initDb() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(POSTGRES.getJdbcUrl());
        config.setUsername(POSTGRES.getUsername());
        config.setPassword(POSTGRES.getPassword());
        dataSource = new HikariDataSource(config);

        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .load()
                .migrate();
        dsl = DSL.using(dataSource, SQLDialect.POSTGRES);
    }

    @AfterAll
    static void closeDb() {
        if (dataSource != null) {
            dataSource.close();
        }
    }

    @Test
    void folderConversationUpdateEpochAndBeforeSeqPaginationWork() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(dsl);
        JooqFolderRepository folders = new JooqFolderRepository(dsl);
        JooqConversationRepository conversations = new JooqConversationRepository(dsl);

        UserAccount user = users.create(new NewUserAccount("phase3-a@yuki.dev", "hash", "Phase3", "Asia/Shanghai"));
        Folder f1 = folders.create(new NewFolder(user.id(), "Daily Planner", "calendar", 1));
        Folder f2 = folders.create(new NewFolder(user.id(), "Research Notes", "book", 2));
        assertThat(folders.listByUser(user.id())).extracting(Folder::name)
                .containsExactly("Daily Planner", "Research Notes");

        Folder renamed = folders.update(user.id(), f1.id(), "Weekly Planner", null, 5).orElseThrow();
        assertThat(renamed.name()).isEqualTo("Weekly Planner");
        assertThat(renamed.sortOrder()).isEqualTo(5);

        Conversation conv = conversations.create(new NewConversation(
                user.id(), f1.id(), "Plan a productive week", null,
                "gpt-5.2", ReasoningEffort.MEDIUM, JsonObject.EMPTY_OBJECT));
        Conversation updated = conversations.update(user.id(), conv.id(), new ConversationUpdate(
                f2.id(), false, "Weekly Deep Work", "gpt-5.2", ReasoningEffort.HIGH, true, false)).orElseThrow();
        assertThat(updated.folderId()).isEqualTo(f2.id());
        assertThat(updated.title()).isEqualTo("Weekly Deep Work");
        assertThat(updated.pinned()).isTrue();
        assertThat(updated.reasoningEffort()).isEqualTo(ReasoningEffort.HIGH);

        assertThat(conversations.listRecent(user.id(), f2.id(), "deep", false, PageRequest.of(10, 0)))
                .extracting(Conversation::id)
                .containsExactly(conv.id());

        for (int i = 1; i <= 5; i++) {
            conversations.appendMessage(user.id(), conv.id(), null, MessageRole.USER, "msg-" + i, "[]");
        }
        List<Message> before4 = conversations.listMessagesBefore(user.id(), conv.id(), 4, 2);
        assertThat(before4).extracting(Message::seq).containsExactly(2L, 3L);

        assertThat(conversations.advanceEpoch(user.id(), conv.id(), 1, 2)).isTrue();
        assertThat(conversations.advanceEpoch(user.id(), conv.id(), 1, 3)).isFalse();
        conversations.updateLastInjectedCoreRev(user.id(), conv.id(), 12L);
        conversations.updateLastInjectedCoreRev(user.id(), conv.id(), 8L);

        Conversation reloaded = conversations.findById(user.id(), conv.id()).orElseThrow();
        assertThat(reloaded.currentEpoch()).isEqualTo(2);
        assertThat(reloaded.lastInjectedCoreRev()).isEqualTo(12L);

        assertThat(folders.softDelete(user.id(), f1.id())).isTrue();
        assertThat(conversations.softDelete(user.id(), conv.id())).isTrue();
        assertThat(conversations.findById(user.id(), conv.id())).isEmpty();
    }

    @Test
    void agentRunsAndContextItemsCheckpointsPersistAtomically() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(dsl);
        JooqConversationRepository conversations = new JooqConversationRepository(dsl);
        JooqAgentRunRepository runs = new JooqAgentRunRepository(dsl);
        JooqContextRepository contexts = new JooqContextRepository(dsl);

        UserAccount user = users.create(new NewUserAccount("phase3-b@yuki.dev", "hash", "Phase3B", "Asia/Shanghai"));
        Conversation conv = conversations.create(new NewConversation(
                user.id(), null, "Loop Test", null,
                "gpt-5.2", ReasoningEffort.MEDIUM, JsonObject.EMPTY_OBJECT));

        UUID runId = UUID.randomUUID();
        AgentRun run = runs.create(new NewAgentRun(
                runId, user.id(), conv.id(), runId, null, 0, "main",
                "conversation-loop:" + user.id() + ":" + conv.id(), TriggerType.USER_MESSAGE));
        assertThat(runs.findActiveRootRun(user.id(), conv.id())).map(AgentRun::id).contains(runId);

        runs.recordStepProgress(runId, 1, new TokenUsage(1_000, 400, 250, 100));
        runs.recordStepProgress(runId, 2, new TokenUsage(1_200, 800, 300, 50));

        List<ContextItem> saved = contexts.appendItems(List.of(
                new NewContextItem(user.id(), conv.id(), runId, 1, 1, ContextItemType.USER_MESSAGE,
                        null, null, "{\"type\":\"message\",\"role\":\"user\"}", "hello", 120),
                new NewContextItem(user.id(), conv.id(), runId, 1, 1, ContextItemType.REASONING,
                        null, null, "{\"type\":\"reasoning\",\"encrypted_content\":\"enc-xyz\"}", "", 300)));
        assertThat(saved).hasSize(2);
        assertThat(contexts.listEpochItems(conv.id(), 1)).hasSize(2);
        assertThat(contexts.sumEpochTokens(conv.id(), 1)).isEqualTo(420);

        ContextCheckpoint cp = contexts.saveCheckpoint(new NewContextCheckpoint(
                user.id(), conv.id(), 2, "Compacted summary", "Core baseline", 5L, saved.get(1).id(), 2L, 80));
        assertThat(cp.epoch()).isEqualTo(2);
        assertThat(contexts.findCheckpoint(conv.id(), 2)).map(ContextCheckpoint::summaryText)
                .contains("Compacted summary");

        AgentRun finished = runs.finish(runId, AgentRunStatus.COMPLETED, null).orElseThrow();
        assertThat(finished.status()).isEqualTo(AgentRunStatus.COMPLETED);
        assertThat(finished.stepCount()).isEqualTo(2);
        assertThat(finished.usage().inputTokens()).isEqualTo(2_200);
        assertThat(finished.usage().cachedTokens()).isEqualTo(1_200);
        assertThat(finished.usage().outputTokens()).isEqualTo(550);
        assertThat(runs.findActiveRootRun(user.id(), conv.id())).isEmpty();
        assertThat(runs.finish(runId, AgentRunStatus.FAILED, "{}")).isEmpty();
    }
}
