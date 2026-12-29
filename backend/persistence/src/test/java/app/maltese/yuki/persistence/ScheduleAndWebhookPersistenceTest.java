package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantSchedule;
import app.maltese.yuki.domain.assistant.AssistantScheduleUpdate;
import app.maltese.yuki.domain.assistant.AssistantWebhook;
import app.maltese.yuki.domain.assistant.AssistantWebhookUpdate;
import app.maltese.yuki.domain.assistant.NewAssistant;
import app.maltese.yuki.domain.assistant.NewAssistantSchedule;
import app.maltese.yuki.domain.assistant.NewAssistantWebhook;
import app.maltese.yuki.domain.assistant.ScheduleType;
import app.maltese.yuki.domain.shared.RawJson;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class ScheduleAndWebhookPersistenceTest {

    private static PostgresTestContainerSupport.IsolatedDatabase db;

    @BeforeAll
    static void setUp() {
        db = PostgresTestContainerSupport.openIsolatedDatabase("schedule_webhook");
    }

    @AfterAll
    static void tearDown() {
        if (db != null) {
            db.close();
        }
    }

    @Test
    void persistsSchedulesAndWebhookTokenRotationLifecycle() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(db.dsl());
        JooqAssistantRepository assistants = new JooqAssistantRepository(db.dsl());
        JooqAssistantScheduleRepository schedules = new JooqAssistantScheduleRepository(db.dsl());
        JooqAssistantWebhookRepository webhooks = new JooqAssistantWebhookRepository(db.dsl());

        UserAccount user = users.create(new NewUserAccount(
                "sched@example.com", "sched_user", "hash", "Schedule User", "", RawJson.EMPTY_OBJECT));
        Assistant assistant = assistants.create(new NewAssistant(
                user.id(), "Researcher", null, "Bio", "Prompt", "gpt-5.2",
                RawJson.EMPTY_OBJECT, RawJson.EMPTY_OBJECT));

        AssistantSchedule schedule = schedules.create(new NewAssistantSchedule(
                user.id(), assistant.id(), "Morning Brief", ScheduleType.CRON, "0 9 * * *",
                null, null, "Asia/Shanghai", "Summarize inbox", true));
        assertThat(schedules.updateTemporalScheduleId(user.id(), schedule.id(), "sched-" + schedule.id())).isTrue();
        AssistantSchedule updatedSchedule = schedules.update(
                user.id(), schedule.id(),
                new AssistantScheduleUpdate("Daily Brief", "0 8 * * *", null, null, null, null, true)).orElseThrow();
        assertThat(updatedSchedule.name()).isEqualTo("Daily Brief");
        assertThat(schedules.markTriggered(user.id(), schedule.id(), Instant.now(), false)).isTrue();

        AssistantWebhook webhook = webhooks.create(new NewAssistantWebhook(
                user.id(), assistant.id(), "GitHub Alerts", "CI failures", "hash-1", "ywh_abcd"));
        AssistantWebhook rotated = webhooks.rotateToken(user.id(), webhook.id(), "hash-2", "ywh_efgh").orElseThrow();
        assertThat(rotated.tokenPrefix()).isEqualTo("ywh_efgh");
        assertThat(webhooks.findActiveByTokenHash("hash-1")).isEmpty();
        assertThat(webhooks.findActiveByTokenHash("hash-2")).isPresent();

        webhooks.recordTrigger(webhook.id(), Instant.now(), "ok", "");
        AssistantWebhook updatedWebhook = webhooks.update(
                user.id(), webhook.id(), new AssistantWebhookUpdate("GH CI", "Updated", false)).orElseThrow();
        assertThat(updatedWebhook.enabled()).isFalse();
        assertThat(updatedWebhook.triggerCount()).isEqualTo(1L);
    }
}
