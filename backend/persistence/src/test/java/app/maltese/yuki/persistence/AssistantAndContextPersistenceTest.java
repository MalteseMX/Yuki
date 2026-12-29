package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.agent.AgentRun;
import app.maltese.yuki.domain.agent.AgentRunStatus;
import app.maltese.yuki.domain.agent.ContextCheckpoint;
import app.maltese.yuki.domain.agent.ContextGrepRequest;
import app.maltese.yuki.domain.agent.ContextHistoryPage;
import app.maltese.yuki.domain.agent.ContextItem;
import app.maltese.yuki.domain.agent.ContextItemType;
import app.maltese.yuki.domain.agent.ContextRangeBounds;
import app.maltese.yuki.domain.agent.NewAgentRun;
import app.maltese.yuki.domain.agent.NewContextCheckpoint;
import app.maltese.yuki.domain.agent.NewContextItem;
import app.maltese.yuki.domain.agent.TriggerType;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantSchedule;
import app.maltese.yuki.domain.assistant.AssistantUpdate;
import app.maltese.yuki.domain.assistant.AssistantWebhook;
import app.maltese.yuki.domain.assistant.NewAssistant;
import app.maltese.yuki.domain.assistant.NewAssistantSchedule;
import app.maltese.yuki.domain.assistant.NewAssistantWebhook;
import app.maltese.yuki.domain.assistant.ScheduleType;
import app.maltese.yuki.domain.shared.RawJson;
import app.maltese.yuki.domain.shared.TokenUsage;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AssistantAndContextPersistenceTest {

    private static PostgresTestContainerSupport.IsolatedDatabase db;
    private static DSLContext dsl;

    @BeforeAll
    static void initDb() {
        db = PostgresTestContainerSupport.openIsolatedDatabase("assistant_context");
        dsl = db.dsl();
    }

    @AfterAll
    static void closeDb() {
        if (db != null) {
            db.close();
        }
    }

    @Test
    void schedulesWebhooksRunsAndEpochContextWorkPerAssistant() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(dsl);
        JooqAssistantRepository assistants = new JooqAssistantRepository(dsl);
        JooqAssistantScheduleRepository schedules = new JooqAssistantScheduleRepository(dsl);
        JooqAssistantWebhookRepository webhooks = new JooqAssistantWebhookRepository(dsl);
        JooqAgentRunRepository runs = new JooqAgentRunRepository(dsl);
        JooqContextRepository contexts = new JooqContextRepository(dsl);

        UserAccount user = users.create(new NewUserAccount(
                "ctx@yuki.dev", "ctxuser", "hash", "Ctx", "", RawJson.EMPTY_OBJECT));
        Assistant assistant = assistants.create(new NewAssistant(
                user.id(), "Daily Coach", null, "Helps with habits", "Be concise.",
                "gpt-5.2", RawJson.EMPTY_OBJECT, RawJson.EMPTY_OBJECT));

        Assistant patched = assistants.update(user.id(), assistant.id(), new AssistantUpdate(
                "Morning Coach", null, false, null, null, null, null, null, true, false)).orElseThrow();
        assertThat(patched.name()).isEqualTo("Morning Coach");
        assertThat(patched.pinned()).isTrue();
        assertThat(assistants.advanceEpoch(user.id(), assistant.id(), 1, 2)).isTrue();
        assertThat(assistants.advanceEpoch(user.id(), assistant.id(), 1, 2)).isFalse();

        AssistantSchedule schedule = schedules.create(new NewAssistantSchedule(
                user.id(), assistant.id(), "Morning briefing", ScheduleType.CRON,
                "0 9 * * *", null, null, "Asia/Shanghai", "Summarize today's tasks", true));
        assertThat(schedules.listByUser(user.id())).hasSize(1);
        assertThat(schedules.listByAssistant(user.id(), assistant.id())).extracting(AssistantSchedule::id)
                .containsExactly(schedule.id());

        AssistantWebhook webhook = webhooks.create(new NewAssistantWebhook(
                user.id(), assistant.id(), "GitHub Alerts", "Repo notifications",
                "sha256-token-hash-1", "yk_wh_ab12"));
        assertThat(webhooks.findActiveByTokenHash("sha256-token-hash-1")).isPresent();
        assertThat(webhooks.listByAssistant(user.id(), assistant.id())).extracting(AssistantWebhook::id)
                .containsExactly(webhook.id());

        UUID rootRunId = UUID.randomUUID();
        AgentRun rootRun = runs.create(new NewAgentRun(
                rootRunId, user.id(), assistant.id(), rootRunId, null, 0, "main",
                "assistant-loop:" + user.id() + ":" + assistant.id(), TriggerType.USER_MESSAGE));
        UUID subRunId = UUID.randomUUID();
        runs.create(new NewAgentRun(
                subRunId, user.id(), assistant.id(), rootRunId, rootRunId, 1, "researcher",
                "subagent-run:" + user.id() + ":" + subRunId, TriggerType.SUBAGENT));

        assertThat(runs.findActiveRootRun(user.id(), assistant.id())).map(AgentRun::id).contains(rootRunId);
        assertThat(runs.listByRootRunId(user.id(), rootRunId)).hasSize(2);
        runs.recordStepProgress(rootRun.id(), 2, new TokenUsage(1000, 200, 300, 50));
        AgentRun finished = runs.finish(rootRun.id(), AgentRunStatus.COMPLETED, null).orElseThrow();
        assertThat(finished.status()).isEqualTo(AgentRunStatus.COMPLETED);
        assertThat(finished.usage().inputTokens()).isEqualTo(1000L);

        ContextCheckpoint cp = contexts.saveCheckpoint(new NewContextCheckpoint(
                user.id(), assistant.id(), 2, "Compacted summary", "Core baseline", 1L, 0L, 0L, 42));
        assertThat(contexts.findCheckpoint(assistant.id(), 2)).isPresent();
        assertThat(cp.tokenCount()).isEqualTo(42);

        List<ContextItem> appended = contexts.appendItems(List.of(
                new NewContextItem(user.id(), assistant.id(), rootRunId, 2, 1,
                        ContextItemType.USER_MESSAGE, null, 1L, "{\"text\":\"hi\"}", "hi", 15),
                new NewContextItem(user.id(), assistant.id(), rootRunId, 2, 1,
                        ContextItemType.ASSISTANT_MESSAGE, null, null, "{\"text\":\"hello\"}", "hello", 25)));
        assertThat(appended).hasSize(2);
        assertThat(contexts.listEpochItems(assistant.id(), 2)).hasSize(2);
        assertThat(contexts.sumEpochTokens(assistant.id(), 2)).isEqualTo(40);
    }

    @Test
    void contextHistoryFetchItemReadAndMultiPatternGrepExcludeReasoningAndReminders() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(dsl);
        JooqAssistantRepository assistants = new JooqAssistantRepository(dsl);
        JooqAgentRunRepository runs = new JooqAgentRunRepository(dsl);
        JooqContextRepository contexts = new JooqContextRepository(dsl);

        UserAccount user = users.create(new NewUserAccount(
                "recall@yuki.dev", "recalluser", "hash", "Recall", "", RawJson.EMPTY_OBJECT));
        Assistant a1 = assistants.create(new NewAssistant(
                user.id(), "Primary", null, "", "", "gpt-5.4",
                RawJson.EMPTY_OBJECT, RawJson.EMPTY_OBJECT));
        Assistant a2 = assistants.create(new NewAssistant(
                user.id(), "Other", null, "", "", "gpt-5.4",
                RawJson.EMPTY_OBJECT, RawJson.EMPTY_OBJECT));

        UUID runId = UUID.randomUUID();
        runs.create(new NewAgentRun(
                runId, user.id(), a1.id(), runId, null, 0, "main",
                "wf-" + runId, TriggerType.USER_MESSAGE));

        List<ContextItem> inserted = contexts.appendItems(List.of(
                new NewContextItem(user.id(), a1.id(), runId, 1, 1, ContextItemType.USER_MESSAGE,
                        null, null, "{\"type\":\"message\",\"role\":\"user\",\"content\":[{\"type\":\"input_text\",\"text\":\"检查上海节点\"}]}",
                        "检查上海节点", 10),
                new NewContextItem(user.id(), a1.id(), runId, 1, 1, ContextItemType.SYSTEM_REMINDER,
                        null, 1L, "{\"type\":\"message\",\"role\":\"user\",\"content\":[{\"type\":\"input_text\",\"text\":\"<system_reminder>上海</system_reminder>\"}]}",
                        "<system_reminder>上海</system_reminder>", 10),
                new NewContextItem(user.id(), a1.id(), runId, 1, 1, ContextItemType.REASONING,
                        null, null, "{\"type\":\"reasoning\",\"summary\":[\"上海 secret draft\"]}",
                        "上海 secret draft", 10),
                new NewContextItem(user.id(), a1.id(), runId, 1, 1, ContextItemType.FUNCTION_CALL,
                        null, null, "{\"type\":\"function_call\",\"call_id\":\"c1\",\"name\":\"run_code\",\"arguments\":\"{\\\"region\\\":\\\"cn-east\\\"}\"}",
                        "run_code {\"region\":\"cn-east\"}", 10),
                new NewContextItem(user.id(), a1.id(), runId, 1, 1, ContextItemType.FUNCTION_CALL_OUTPUT,
                        null, null, "{\"type\":\"function_call_output\",\"call_id\":\"c1\",\"output\":\"host=Asia/Shanghai status=502\"}",
                        "host=Asia/Shanghai status=502", 15),
                new NewContextItem(user.id(), a2.id(), null, 1, 1, ContextItemType.USER_MESSAGE,
                        null, null, "{\"type\":\"message\",\"role\":\"user\",\"content\":[{\"type\":\"input_text\",\"text\":\"上海 isolated\"}]}",
                        "上海 isolated", 10)));

        ContextItem userItem = inserted.get(0);
        ContextItem reminderItem = inserted.get(1);
        ContextItem reasoningItem = inserted.get(2);
        ContextItem callItem = inserted.get(3);
        ContextItem outputItem = inserted.get(4);

        // 0. Verify pg_bigm + btree_gin composite partial GIN index are installed
        String extName = dsl.fetchOne("SELECT extname FROM pg_extension WHERE extname = 'pg_bigm'")
                .get(0, String.class);
        assertThat(extName).isEqualTo("pg_bigm");
        String indexDef = dsl.fetchOne(
                "SELECT indexdef FROM pg_indexes WHERE tablename = 'context_items' AND indexname = 'idx_context_items_search_bigm'")
                .get(0, String.class);
        assertThat(indexDef).contains("gin_bigm_ops").contains("assistant_id");

        // 1. fetchHistory excludes reasoning & system_reminder and paginates with cursor
        ContextHistoryPage page1 = contexts.fetchHistory(
                user.id(), a1.id(), 1, userItem.id(), outputItem.id(), null, null, 2);
        assertThat(page1.items()).extracting(ContextItem::id).containsExactly(userItem.id(), callItem.id());
        assertThat(page1.hasMore()).isTrue();
        assertThat(page1.nextCursorId()).isEqualTo(callItem.id());

        ContextHistoryPage page2 = contexts.fetchHistory(
                user.id(), a1.id(), 1, userItem.id(), outputItem.id(), page1.nextCursorId(), null, 2);
        assertThat(page2.items()).extracting(ContextItem::id).containsExactly(outputItem.id());
        assertThat(page2.hasMore()).isFalse();

        // 2. findById returns whitelisted items O(1) and hides reasoning/system_reminder & cross-assistant items
        assertThat(contexts.findById(user.id(), a1.id(), outputItem.id())).isPresent();
        assertThat(contexts.findById(user.id(), a1.id(), reasoningItem.id())).isEmpty();
        assertThat(contexts.findById(user.id(), a1.id(), reminderItem.id())).isEmpty();
        assertThat(contexts.findById(user.id(), a2.id(), outputItem.id())).isEmpty();

        // 3. Multi-pattern OR grep matches both Chinese "上海" and English "shanghai" across user + tool output
        List<ContextItem> multiHits = contexts.grepItems(user.id(), a1.id(),
                new ContextGrepRequest(List.of("上海", "shanghai"), false, null, 1, null, null, 10));
        assertThat(multiHits).extracting(ContextItem::id).containsExactly(outputItem.id(), userItem.id());

        // 4. toolName filter matches function_call_output linked via call_id to run_code
        List<ContextItem> toolHits = contexts.grepItems(user.id(), a1.id(),
                new ContextGrepRequest(List.of("status=502"), false, "run_code", 1, null, null, 10));
        assertThat(toolHits).extracting(ContextItem::id).containsExactly(outputItem.id());

        // 5. Regex grep works
        List<ContextItem> regexHits = contexts.grepItems(user.id(), a1.id(),
                new ContextGrepRequest(List.of("status=[0-9]{3}"), true, null, 1, null, null, 10));
        assertThat(regexHits).extracting(ContextItem::id).containsExactly(outputItem.id());

        // 6. Anchor helpers, cross-page toolName lookup, multi-pattern score ranking & atomic compaction
        assertThat(contexts.findLatestItemId(user.id(), a1.id(), 1)).contains(outputItem.id());
        ContextRangeBounds bounds = contexts.findRunItemRange(user.id(), a1.id(), runId).orElseThrow();
        assertThat(bounds.epoch()).isEqualTo(1);
        assertThat(bounds.startItemId()).isEqualTo(userItem.id());
        assertThat(bounds.endItemId()).isEqualTo(outputItem.id());

        assertThat(contexts.findToolNamesByCallIds(user.id(), a1.id(), List.of("c1")))
                .containsEntry("c1", "run_code");

        // Multi-pattern hit-count ranking: an older item matching BOTH patterns outranks a newer item matching only 1
        List<ContextItem> extra = contexts.appendItems(List.of(
                new NewContextItem(user.id(), a1.id(), runId, 1, 2, ContextItemType.USER_MESSAGE,
                        null, null, "{\"type\":\"message\",\"role\":\"user\",\"content\":[{\"type\":\"input_text\",\"text\":\"上海超时nginx故障\"}]}",
                        "上海超时nginx故障", 10),
                new NewContextItem(user.id(), a1.id(), runId, 1, 3, ContextItemType.USER_MESSAGE,
                        null, null, "{\"type\":\"message\",\"role\":\"user\",\"content\":[{\"type\":\"input_text\",\"text\":\"今天只是有点超时\"}]}",
                        "今天只是有点超时", 10)));
        List<ContextItem> rankedGrep = contexts.grepItems(user.id(), a1.id(),
                new ContextGrepRequest(List.of("上海", "超时", "nginx"), false, null, 1, null, null, 10));
        assertThat(rankedGrep.get(0).id()).isEqualTo(extra.get(0).id());

        // Atomic compaction rejects stale oldEpoch without leaving dirty epoch-2 rows
        boolean staleCommit = contexts.commitCompaction(
                user.id(), a1.id(), 99,
                new NewContextCheckpoint(user.id(), a1.id(), 100, "summary", "", 0L, outputItem.id(), 0L, 10),
                List.of());
        assertThat(staleCommit).isFalse();
        assertThat(contexts.findCheckpoint(a1.id(), 100)).isEmpty();

        // Episode range spans all items after a previous episode endItemId
        ContextRangeBounds epBounds = contexts.findEpisodeRangeSince(user.id(), a1.id(), 1, outputItem.id()).orElseThrow();
        assertThat(epBounds.startItemId()).isEqualTo(extra.get(0).id());
        assertThat(epBounds.endItemId()).isEqualTo(extra.get(1).id());
    }
}
