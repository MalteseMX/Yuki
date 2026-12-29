package app.maltese.yuki.api.browser;

import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.browser.BrowserProvider;
import app.maltese.yuki.domain.browser.BrowserSandbox;
import app.maltese.yuki.domain.browser.BrowserStatus;
import app.maltese.yuki.domain.browser.ViewerProtocol;
import app.maltese.yuki.execution.browser.DisabledBrowserProvider;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BrowserControllerTest {

    @Test
    void returnsBrowserDisabledWhenProviderIsDisabled() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        AuthPrincipal principal = new AuthPrincipal(userId, UUID.randomUUID(), "u@yuki.dev", false, "user");

        BrowserController controller = new BrowserController(
                new BrowserControlService(null, new DisabledBrowserProvider()));

        assertThatThrownBy(() -> controller.getBrowser(principal, assistantId))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).code())
                .isEqualTo(ErrorCode.BROWSER_DISABLED);
        assertThatThrownBy(() -> controller.startBrowser(principal, assistantId))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).code())
                .isEqualTo(ErrorCode.BROWSER_DISABLED);
        assertThatThrownBy(() -> controller.pauseBrowser(principal, assistantId))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).code())
                .isEqualTo(ErrorCode.BROWSER_DISABLED);
    }

    @Test
    void returnsViewerContractWithoutLeakingEncryptedSandboxSecrets() throws Exception {
        AssistantRepository assistants = mock(AssistantRepository.class);
        BrowserProvider provider = mock(BrowserProvider.class);

        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID sandboxId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-23T08:00:00Z");
        AuthPrincipal principal = new AuthPrincipal(userId, UUID.randomUUID(), "u@yuki.dev", false, "user");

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

        BrowserController controller = new BrowserController(new BrowserControlService(assistants, provider));
        BrowserControlService.BrowserStartResultView started = controller.startBrowser(principal, assistantId);
        assertThat(started.browser().status()).isEqualTo("running");
        assertThat(started.browser().externalId()).isEqualTo("e2b-sbx-42");
        assertThat(started.viewer().rfbWsUrl()).isEqualTo("ws://127.0.0.1:8085/ws/rfb?ticket=t1");
        assertThat(started.viewer().controlWsUrl()).isEqualTo("ws://127.0.0.1:8085/ws/control?ticket=t1");
        assertThat(started.viewer().vncPassword()).isEqualTo("AbCd1234");
        assertThat(started.viewer().runtimeRemainingSec()).isEqualTo(900L);

        String serialized = new ObjectMapper().writeValueAsString(started);
        assertThat(serialized).doesNotContain("SECRET_DEK_CIPHER");
        assertThat(serialized).doesNotContain("SECRET_ENVD_CIPHER");
        assertThat(serialized).doesNotContain("SECRET_TRAFFIC_CIPHER");

        BrowserControlService.BrowserSandboxView pausedView = controller.pauseBrowser(principal, assistantId);
        assertThat(pausedView.status()).isEqualTo("paused");
        assertThat(pausedView.lastBackupAt()).isEqualTo(now.plusSeconds(55));
    }

    @Test
    void resolvesPendingTakeoverClearsLockAndDispatchesOutboxEvent() {
        AssistantRepository assistants = mock(AssistantRepository.class);
        BrowserProvider provider = mock(BrowserProvider.class);
        var takeoverRepo = mock(app.maltese.yuki.domain.browser.BrowserTakeoverRepository.class);
        var lockPort = app.maltese.yuki.domain.browser.BrowserLockPort.inMemory();
        var outbox = mock(app.maltese.yuki.domain.outbox.OutboxRepository.class);
        var wsPub = mock(app.maltese.yuki.domain.agent.WsEventPublisher.class);

        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID takeoverId = UUID.randomUUID();
        Instant now = Instant.now();
        AuthPrincipal principal = new AuthPrincipal(userId, UUID.randomUUID(), "u@yuki.dev", false, "user");

        when(assistants.findById(userId, assistantId)).thenReturn(Optional.of(mock(Assistant.class)));
        when(provider.isEnabled()).thenReturn(true);
        lockPort.setTakeoverLock(assistantId, takeoverId, java.time.Duration.ofMinutes(10));

        var resolved = new app.maltese.yuki.domain.browser.BrowserTakeover(
                takeoverId, userId, assistantId, UUID.randomUUID(), UUID.randomUUID(),
                "Complete verification", "Click done",
                app.maltese.yuki.domain.browser.BrowserTakeoverStatus.COMPLETED,
                "All set", now.plusSeconds(600), now, now.minusSeconds(10));
        when(takeoverRepo.resolve(
                org.mockito.ArgumentMatchers.eq(userId),
                org.mockito.ArgumentMatchers.eq(takeoverId),
                org.mockito.ArgumentMatchers.eq(app.maltese.yuki.domain.browser.BrowserTakeoverStatus.COMPLETED),
                org.mockito.ArgumentMatchers.eq("All set"),
                org.mockito.ArgumentMatchers.any()))
                .thenReturn(Optional.of(resolved));

        BrowserController controller = new BrowserController(new BrowserControlService(
                assistants, provider, takeoverRepo, lockPort, outbox, wsPub, new ObjectMapper()));

        var view = controller.resolveTakeover(
                principal, assistantId, takeoverId,
                new BrowserController.ResolveTakeoverRequest("completed", "All set"));

        assertThat(view.status()).isEqualTo("completed");
        assertThat(lockPort.isTakeoverLocked(assistantId)).isFalse();
        org.mockito.Mockito.verify(outbox).publish(org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.verify(wsPub).publishToUser(
                org.mockito.ArgumentMatchers.eq(userId),
                org.mockito.ArgumentMatchers.eq(assistantId),
                org.mockito.ArgumentMatchers.eq(app.maltese.yuki.domain.agent.WsEventType.APPROVAL_RESOLVED),
                org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void claimTakeoverInterruptsActiveRunWithLockContextAndSteeringAndHandbackResumes() {
        AssistantRepository assistants = mock(AssistantRepository.class);
        BrowserProvider provider = mock(BrowserProvider.class);
        var takeoverRepo = mock(app.maltese.yuki.domain.browser.BrowserTakeoverRepository.class);
        var lockPort = app.maltese.yuki.domain.browser.BrowserLockPort.inMemory();
        var outbox = mock(app.maltese.yuki.domain.outbox.OutboxRepository.class);
        var wsPub = mock(app.maltese.yuki.domain.agent.WsEventPublisher.class);
        var runRepo = mock(app.maltese.yuki.domain.agent.AgentRunRepository.class);
        var ctxRepo = mock(app.maltese.yuki.domain.agent.ContextRepository.class);
        var mapper = new ObjectMapper();
        var codec = new app.maltese.yuki.agent.context.ContextItemCodec(mapper);

        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID activeRunId = UUID.randomUUID();
        Instant now = Instant.now();
        AuthPrincipal principal = new AuthPrincipal(userId, UUID.randomUUID(), "u@yuki.dev", false, "user");

        Assistant assistant = mock(Assistant.class);
        when(assistant.currentEpoch()).thenReturn(2);
        when(assistants.findById(userId, assistantId)).thenReturn(Optional.of(assistant));
        when(provider.isEnabled()).thenReturn(true);
        when(takeoverRepo.findLatestPending(userId, assistantId)).thenReturn(Optional.empty());

        var activeRun = mock(app.maltese.yuki.domain.agent.AgentRun.class);
        when(activeRun.id()).thenReturn(activeRunId);
        when(runRepo.findActiveRootRun(userId, assistantId)).thenReturn(Optional.of(activeRun));
        when(takeoverRepo.create(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> {
            var cmd = (app.maltese.yuki.domain.browser.NewBrowserTakeover) inv.getArgument(0);
            return new app.maltese.yuki.domain.browser.BrowserTakeover(
                    cmd.id(), cmd.userId(), cmd.assistantId(), cmd.runId(), cmd.toolCallId(),
                    cmd.reason(), cmd.instructions(),
                    app.maltese.yuki.domain.browser.BrowserTakeoverStatus.PENDING,
                    "", cmd.expiresAt(), null, now);
        });

        BrowserController controller = new BrowserController(new BrowserControlService(
                assistants, provider, takeoverRepo, lockPort, outbox, wsPub,
                runRepo, ctxRepo, codec, mapper));

        var claimed = controller.claimTakeover(
                principal, assistantId, new BrowserController.ClaimTakeoverRequest("I will solve login"));

        assertThat(claimed.initiatedBy()).isEqualTo("user");
        assertThat(claimed.status()).isEqualTo("pending");
        assertThat(lockPort.isTakeoverLocked(assistantId)).isTrue();
        org.mockito.Mockito.verify(ctxRepo).appendItems(org.mockito.ArgumentMatchers.anyList());
        var outboxCap = org.mockito.ArgumentCaptor.forClass(app.maltese.yuki.domain.outbox.OutboxEvent.class);
        org.mockito.Mockito.verify(outbox).publish(outboxCap.capture());
        assertThat(outboxCap.getValue().eventType())
                .isEqualTo(app.maltese.yuki.common.event.EventType.ASSISTANT_STEERING_INJECTED);

        var resolvedTakeover = new app.maltese.yuki.domain.browser.BrowserTakeover(
                claimed.id(), userId, assistantId, activeRunId,
                app.maltese.yuki.domain.browser.BrowserTakeover.USER_INTERRUPT_TOOL_CALL_ID,
                app.maltese.yuki.domain.browser.BrowserTakeover.USER_INTERRUPT_REASON,
                "I will solve login",
                app.maltese.yuki.domain.browser.BrowserTakeoverStatus.COMPLETED,
                "Logged in", now.plusSeconds(900), now, now);
        when(takeoverRepo.resolve(
                org.mockito.ArgumentMatchers.eq(userId),
                org.mockito.ArgumentMatchers.eq(claimed.id()),
                org.mockito.ArgumentMatchers.eq(app.maltese.yuki.domain.browser.BrowserTakeoverStatus.COMPLETED),
                org.mockito.ArgumentMatchers.eq("Logged in"),
                org.mockito.ArgumentMatchers.any()))
                .thenReturn(Optional.of(resolvedTakeover));

        var resolved = controller.resolveTakeover(
                principal, assistantId, claimed.id(),
                new BrowserController.ResolveTakeoverRequest("completed", "Logged in", true));
        assertThat(resolved.status()).isEqualTo("completed");
        assertThat(lockPort.isTakeoverLocked(assistantId)).isFalse();
    }
}
