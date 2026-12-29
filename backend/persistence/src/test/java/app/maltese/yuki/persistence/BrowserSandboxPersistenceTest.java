package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.NewAssistant;
import app.maltese.yuki.domain.browser.BrowserSandbox;
import app.maltese.yuki.domain.browser.BrowserStatus;
import app.maltese.yuki.domain.shared.RawJson;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class BrowserSandboxPersistenceTest {

    private static PostgresTestContainerSupport.IsolatedDatabase db;
    private static DSLContext dsl;

    @BeforeAll
    static void initDatabase() {
        db = PostgresTestContainerSupport.openIsolatedDatabase("browser_sandbox");
        dsl = db.dsl();
    }

    @AfterAll
    static void closeDatabase() {
        if (db != null) {
            db.close();
        }
    }

    @Test
    void upsertLifecycleTransitionsAndIdleQueryWorkOnPostgres17() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(dsl);
        JooqAssistantRepository assistants = new JooqAssistantRepository(dsl);
        JooqBrowserSandboxRepository browsers = new JooqBrowserSandboxRepository(dsl);

        UserAccount user = users.create(new NewUserAccount(
                "browser-owner@example.com", "browser_owner", "bcrypt-hash", "Browser Owner", "", RawJson.EMPTY_OBJECT));
        Assistant assistant = assistants.create(new NewAssistant(
                user.id(), "Yuki Browser", null, "", "", "", RawJson.EMPTY_OBJECT, RawJson.EMPTY_OBJECT));

        Instant started = Instant.now().minusSeconds(1200);
        BrowserSandbox initial = new BrowserSandbox(
                UUID.randomUUID(),
                user.id(),
                assistant.id(),
                "sbx-e2b-001",
                "yuki-browser-v1",
                BrowserStatus.RUNNING,
                "",
                "wrapped-dek-v1",
                "enc-envd-token",
                "enc-traffic-token",
                started,
                null,
                null,
                started,
                started);

        BrowserSandbox saved = browsers.upsert(initial);
        assertThat(saved.externalId()).isEqualTo("sbx-e2b-001");
        assertThat(saved.status()).isEqualTo(BrowserStatus.RUNNING);
        assertThat(browsers.findByAssistantId(user.id(), assistant.id())).isPresent();

        List<BrowserSandbox> idle = browsers.listRunningStartedBefore(Instant.now().minusSeconds(900), 10);
        assertThat(idle).extracting(BrowserSandbox::assistantId).contains(assistant.id());

        // Touching last_active_at extends the idle lease so active sessions are not reaped.
        browsers.touchLastActive(assistant.id(), Instant.now());
        assertThat(browsers.listRunningStartedBefore(Instant.now().minusSeconds(900), 10))
                .extracting(BrowserSandbox::assistantId)
                .doesNotContain(assistant.id());

        // Verify V2 browser_takeovers table round-trip.
        JooqBrowserTakeoverRepository takeovers = new JooqBrowserTakeoverRepository(dsl);
        UUID takeoverId = UUID.randomUUID();
        var createdTakeover = takeovers.create(new app.maltese.yuki.domain.browser.NewBrowserTakeover(
                takeoverId, user.id(), assistant.id(), UUID.randomUUID(), UUID.randomUUID(),
                "Complete site verification", "Verify in live browser", Instant.now().plusSeconds(600)));
        assertThat(takeovers.findLatestPending(user.id(), assistant.id())).isPresent();
        var resolvedTakeover = takeovers.resolve(
                user.id(), createdTakeover.id(),
                app.maltese.yuki.domain.browser.BrowserTakeoverStatus.COMPLETED,
                "Done", Instant.now()).orElseThrow();
        assertThat(resolvedTakeover.status()).isEqualTo(app.maltese.yuki.domain.browser.BrowserTakeoverStatus.COMPLETED);
        assertThat(takeovers.findLatestPending(user.id(), assistant.id())).isEmpty();

        Instant backupAt = Instant.now();
        BrowserSandbox paused = browsers.updateLifecycle(
                assistant.id(), BrowserStatus.PAUSED, "", null, backupAt, backupAt).orElseThrow();
        assertThat(paused.status()).isEqualTo(BrowserStatus.PAUSED);
        assertThat(paused.pausedAt()).isNotNull();
        assertThat(paused.lastBackupAt()).isNotNull();

        assertThat(browsers.listRunningStartedBefore(Instant.now(), 10))
                .extracting(BrowserSandbox::assistantId)
                .doesNotContain(assistant.id());
    }
}
