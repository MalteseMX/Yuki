package app.maltese.yuki.execution.browser;

import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.domain.billing.CreditService;
import app.maltese.yuki.domain.browser.BrowserLockPort;
import app.maltese.yuki.domain.browser.BrowserProvider;
import app.maltese.yuki.domain.browser.BrowserSandbox;
import app.maltese.yuki.domain.browser.BrowserSandboxRepository;
import app.maltese.yuki.domain.browser.BrowserStatus;
import app.maltese.yuki.domain.browser.BrowserTicketStore;
import app.maltese.yuki.domain.browser.ViewerProtocol;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Unified browser-only sandbox control-plane provider supporting both E2B and local/Docker modes:
 * <ul>
 *   <li>E2B Sandbox lifecycle ({@code create}, {@code resume}, {@code pause}, {@code destroy}) or local daemon mode</li>
 *   <li>All CDP browser controls, workspace shell execution, and workspace file sync routed through {@link BrowserDaemonClient}</li>
 *   <li>Per-sandbox AES-256 DEK envelope encryption wrapped by platform KEK ({@link CredentialCipher})</li>
 *   <li>Restic encrypted snapshot backup/restore of {@code /workspace} and {@code /home/user/.chrome-profile}</li>
 *   <li>Short-lived Redis viewer ticket issuance &amp; Pub/Sub eviction for stateless {@code browser-gateway}</li>
 * </ul>
 */
public final class E2bBrowserProvider implements BrowserProvider {

    private static final Logger log = LoggerFactory.getLogger(E2bBrowserProvider.class);
    private static final ObjectMapper TOKEN_MAPPER = new ObjectMapper();
    private static final String VNC_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
    private static final int VNC_PASSWORD_LEN = 8;
    private static final SecureRandom RNG = new SecureRandom();
    private static final Duration E2B_EXTEND_MIN_INTERVAL = Duration.ofMinutes(3);

    private final BrowserConfig config;
    private final BrowserSandboxRepository sandboxRepository;
    private final BrowserTicketStore ticketStore;
    private final CredentialCipher cipher;
    private final E2bHttpClient e2bClient;
    private final BrowserDaemonClient daemonClient;
    private final BrowserWorkspaceSyncService syncService;
    private final Function<String, String> daemonBaseUrlResolver;
    private final BrowserLockPort lockPort;
    private final BrowserAuditRecorder auditRecorder;
    private final CreditService creditService;
    private final Clock clock;
    private final ConcurrentHashMap<UUID, Instant> lastE2bExtendAt = new ConcurrentHashMap<>();

    public E2bBrowserProvider(
            BrowserConfig config,
            BrowserSandboxRepository sandboxRepository,
            BrowserTicketStore ticketStore,
            CredentialCipher cipher,
            E2bHttpClient e2bClient,
            BrowserDaemonClient daemonClient,
            BrowserWorkspaceSyncService syncService,
            Clock clock) {
        this(config, sandboxRepository, ticketStore, cipher, e2bClient, daemonClient, syncService,
                config::daemonUpstreamBaseUrl, BrowserLockPort.inMemory(), BrowserAuditRecorder.noop(), null, clock);
    }

    public E2bBrowserProvider(
            BrowserConfig config,
            BrowserSandboxRepository sandboxRepository,
            BrowserTicketStore ticketStore,
            CredentialCipher cipher,
            E2bHttpClient e2bClient,
            BrowserDaemonClient daemonClient,
            BrowserWorkspaceSyncService syncService,
            Function<String, String> daemonBaseUrlResolver,
            Clock clock) {
        this(config, sandboxRepository, ticketStore, cipher, e2bClient, daemonClient, syncService,
                daemonBaseUrlResolver, BrowserLockPort.inMemory(), BrowserAuditRecorder.noop(), null, clock);
    }

    public E2bBrowserProvider(
            BrowserConfig config,
            BrowserSandboxRepository sandboxRepository,
            BrowserTicketStore ticketStore,
            CredentialCipher cipher,
            E2bHttpClient e2bClient,
            BrowserDaemonClient daemonClient,
            BrowserWorkspaceSyncService syncService,
            Function<String, String> daemonBaseUrlResolver,
            BrowserLockPort lockPort,
            BrowserAuditRecorder auditRecorder,
            CreditService creditService,
            Clock clock) {
        this.config = DomainPreconditions.requireNonNull(config, "config");
        this.sandboxRepository = DomainPreconditions.requireNonNull(sandboxRepository, "sandboxRepository");
        this.ticketStore = ticketStore == null ? BrowserTicketStore.noop() : ticketStore;
        this.cipher = DomainPreconditions.requireNonNull(cipher, "cipher");
        this.e2bClient = e2bClient;
        this.daemonClient = DomainPreconditions.requireNonNull(daemonClient, "daemonClient");
        this.syncService = syncService;
        this.daemonBaseUrlResolver = daemonBaseUrlResolver == null
                ? config::daemonUpstreamBaseUrl
                : daemonBaseUrlResolver;
        this.lockPort = lockPort == null ? BrowserLockPort.inMemory() : lockPort;
        this.auditRecorder = auditRecorder == null ? BrowserAuditRecorder.noop() : auditRecorder;
        this.creditService = creditService;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Override
    public boolean isEnabled() {
        return config.enabled();
    }

    @Override
    public BrowserSandbox getStatus(UUID userId, UUID assistantId) {
        ensureEnabled();
        return sandboxRepository.findByAssistantId(userId, assistantId)
                .orElseGet(() -> BrowserSandbox.cold(userId, assistantId, config.e2bTemplateId(), clock.instant()));
    }

    @Override
    public StartResult startOrResume(UUID userId, UUID assistantId) {
        ensureEnabled();
        try (BrowserLockPort.Lease ignored = lockPort.acquireLifecycleLock(
                assistantId, Duration.ofSeconds(15), Duration.ofSeconds(90))) {
            return startOrResumeLocked(userId, assistantId);
        }
    }

    private StartResult startOrResumeLocked(UUID userId, UUID assistantId) {
        Instant now = clock.instant();
        BrowserSandbox current = sandboxRepository.findByAssistantId(userId, assistantId)
                .orElseGet(() -> BrowserSandbox.cold(userId, assistantId, config.e2bTemplateId(), now));

        if (config.isLocalMode()) {
            return startLocalMode(current, now);
        }

        if (e2bClient == null) {
            throw new IllegalStateException("E2B HTTP client is not configured");
        }

        String dekWrapped = current.dekWrapped();
        byte[] dekBytes;
        if (dekWrapped == null || dekWrapped.isBlank()) {
            dekBytes = randomBytes(32);
            dekWrapped = cipher.encrypt(Base64.getEncoder().encodeToString(dekBytes)).ciphertext();
        } else {
            dekBytes = Base64.getDecoder().decode(decryptToken(dekWrapped));
        }

        SandboxAuthTokens existingTokens = resolveAuthTokens(current);
        String daemonToken = !existingTokens.daemonToken().isBlank()
                ? existingTokens.daemonToken()
                : randomToken(32);
        String e2bTrafficToken = existingTokens.e2bTrafficToken();
        SandboxAuthTokens authTokens = new SandboxAuthTokens(daemonToken, e2bTrafficToken);
        String trafficTokenEnc = encryptAuthTokens(authTokens);
        String vncPassword = randomVncPassword();
        int timeoutSec = (int) config.sandboxTimeout().toSeconds();

        try {
            if (current.status() == BrowserStatus.RUNNING && !current.externalId().isBlank()) {
                e2bClient.extendTimeout(current.externalId(), timeoutSec);
                lastE2bExtendAt.put(assistantId, now);
                String envdToken = decryptTokenOrEmpty(current.envdTokenEnc());
                configureVncPassword(current.externalId(), envdToken, vncPassword);
                BrowserSandbox updated = sandboxRepository.upsert(new BrowserSandbox(
                        current.id(), userId, assistantId, current.externalId(), current.templateId(),
                        BrowserStatus.RUNNING, "", dekWrapped, current.envdTokenEnc(), trafficTokenEnc,
                        current.lastStartedAt() != null ? current.lastStartedAt() : now,
                        now, current.pausedAt(), current.lastBackupAt(), current.createdAt(), now));
                ViewerTicket viewer = issueTicketInternal(updated, authTokens, vncPassword, now);
                auditRecorder.record(userId, assistantId, "sandbox.ticket_renewed", "info", "success",
                        updated.externalId(), Map.of("mode", config.mode()));
                return new StartResult(updated, viewer);
            }

            E2bHttpClient.SandboxHandle handle = null;
            boolean restoredFromPause = false;
            if (current.status() == BrowserStatus.PAUSED && !current.externalId().isBlank()) {
                sandboxRepository.upsert(withStatus(current, BrowserStatus.RESUMING, "", now));
                try {
                    handle = e2bClient.resumeSandbox(current.externalId(), timeoutSec);
                    restoredFromPause = true;
                } catch (RuntimeException ex) {
                    log.warn("Failed to resume E2B browser sandbox {} for assistant {}, recreating fresh VM: {}",
                            current.externalId(), assistantId, ex.getMessage());
                }
            }

            if (handle == null) {
                sandboxRepository.upsert(withStatus(current, BrowserStatus.CREATING, "", now));
                Map<String, String> envVars = new LinkedHashMap<>();
                envVars.put("YUKI_TRAFFIC_TOKEN", daemonToken);
                envVars.put("YUKI_VNC_PASSWORD", vncPassword);
                if (config.allowPrivateNav()) {
                    envVars.put("YUKI_ALLOW_PRIVATE_NAV", "true");
                }
                if (!config.proxyUrl().isBlank()) {
                    envVars.put("HTTP_PROXY", config.proxyUrl());
                    envVars.put("HTTPS_PROXY", config.proxyUrl());
                }
                Map<String, String> metadata = Map.of(
                        "userId", userId.toString(),
                        "assistantId", assistantId.toString());
                handle = e2bClient.createSandbox(config.e2bTemplateId(), timeoutSec, envVars, metadata);
            }

            String envdToken = handle.envdAccessToken() != null && !handle.envdAccessToken().isBlank()
                    ? handle.envdAccessToken()
                    : decryptTokenOrEmpty(current.envdTokenEnc());
            String envdTokenEnc = envdToken.isBlank() ? "" : cipher.encrypt(envdToken).ciphertext();
            if (handle.trafficAccessToken() != null && !handle.trafficAccessToken().isBlank()) {
                e2bTrafficToken = handle.trafficAccessToken().trim();
                authTokens = new SandboxAuthTokens(daemonToken, e2bTrafficToken);
                trafficTokenEnc = encryptAuthTokens(authTokens);
            }

            BrowserSandbox initializing = sandboxRepository.upsert(new BrowserSandbox(
                    current.id(), userId, assistantId, handle.sandboxId(),
                    handle.templateId().isBlank() ? config.e2bTemplateId() : handle.templateId(),
                    BrowserStatus.INITIALIZING, "", dekWrapped, envdTokenEnc, trafficTokenEnc,
                    now, now, current.pausedAt(), current.lastBackupAt(), current.createdAt(), now));

            String baseUrl = daemonBaseUrl(handle.sandboxId());
            if (!restoredFromPause && current.lastBackupAt() != null && config.restic().enabled()) {
                stopChromiumBestEffort(baseUrl, authTokens, assistantId);
                restoreResticSnapshot(handle.sandboxId(), envdToken, userId, assistantId, dekBytes);
                startChromiumBestEffort(baseUrl, authTokens, assistantId);
            }
            configureVncPassword(handle.sandboxId(), envdToken, vncPassword);
            if (syncService != null) {
                syncService.syncToSandbox(userId, assistantId, baseUrl, authTokens);
            }

            Instant readyNow = clock.instant();
            lastE2bExtendAt.put(assistantId, readyNow);
            BrowserSandbox running = sandboxRepository.upsert(new BrowserSandbox(
                    initializing.id(), userId, assistantId, handle.sandboxId(), initializing.templateId(),
                    BrowserStatus.RUNNING, "", dekWrapped, envdTokenEnc, trafficTokenEnc,
                    now, readyNow, current.pausedAt(), current.lastBackupAt(), current.createdAt(), readyNow));
            ViewerTicket viewer = issueTicketInternal(running, authTokens, vncPassword, readyNow);
            auditRecorder.record(userId, assistantId,
                    restoredFromPause ? "sandbox.resume" : "sandbox.start",
                    "info", "success", handle.sandboxId(), Map.of("mode", config.mode()));
            return new StartResult(running, viewer);
        } catch (RuntimeException ex) {
            sandboxRepository.upsert(withStatus(current, BrowserStatus.FAILED, truncate(ex.getMessage(), 500), clock.instant()));
            auditRecorder.record(userId, assistantId, "sandbox.start", "warn", "error",
                    current.externalId(), Map.of("error", truncate(ex.getMessage(), 200)));
            throw ex;
        }
    }

    @Override
    public BrowserSandbox pauseAndBackup(UUID userId, UUID assistantId) {
        ensureEnabled();
        try (BrowserLockPort.Lease ignored = lockPort.acquireLifecycleLock(
                assistantId, Duration.ofSeconds(15), Duration.ofSeconds(180))) {
            return pauseAndBackupLocked(userId, assistantId);
        }
    }

    private BrowserSandbox pauseAndBackupLocked(UUID userId, UUID assistantId) {
        Instant now = clock.instant();
        BrowserSandbox current = sandboxRepository.findByAssistantId(userId, assistantId)
                .orElseGet(() -> BrowserSandbox.cold(userId, assistantId, config.e2bTemplateId(), now));

        ticketStore.revokeAndEvict(userId, assistantId, "browser_paused");
        lockPort.clearTakeoverLock(assistantId);
        lastE2bExtendAt.remove(assistantId);

        if (config.isLocalMode() || current.externalId().isBlank()) {
            if (config.isLocalMode() && syncService != null && current.status() == BrowserStatus.RUNNING) {
                try {
                    syncService.syncFromSandbox(
                            userId, assistantId, daemonBaseUrl(current.externalId()),
                            resolveAuthTokens(current), localWorkspaceSubdir(assistantId));
                } catch (RuntimeException ex) {
                    log.warn("Local sandbox sync before pause failed for assistant {}: {}", assistantId, ex.getMessage());
                }
            }
            recordRuntimeBilling(current, now, "browser_paused");
            auditRecorder.record(userId, assistantId, "sandbox.pause", "info", "success",
                    current.externalId(), Map.of("mode", config.mode()));
            return sandboxRepository.upsert(new BrowserSandbox(
                    current.id(), userId, assistantId, current.externalId(), current.templateId(),
                    BrowserStatus.PAUSED, "", current.dekWrapped(), current.envdTokenEnc(), current.trafficTokenEnc(),
                    current.lastStartedAt(), current.lastActiveAt(), now, current.lastBackupAt(), current.createdAt(), now));
        }

        sandboxRepository.updateLifecycle(assistantId, BrowserStatus.PAUSING, "", null, null, null);
        try {
            String envdToken = decryptTokenOrEmpty(current.envdTokenEnc());
            SandboxAuthTokens authTokens = resolveAuthTokens(current);
            String baseUrl = daemonBaseUrl(current.externalId());
            if (syncService != null) {
                syncService.syncFromSandbox(userId, assistantId, baseUrl, authTokens);
            }
            Instant backupTime = current.lastBackupAt();
            if (config.restic().enabled() && !current.dekWrapped().isBlank()) {
                // Gracefully stop Chromium before Restic backup so SQLite Cookies/Profile flush cleanly.
                stopChromiumBestEffort(baseUrl, authTokens, assistantId);
                byte[] dekBytes = Base64.getDecoder().decode(decryptToken(current.dekWrapped()));
                runResticBackup(current.externalId(), envdToken, userId, assistantId, dekBytes);
                backupTime = clock.instant();
            }
            e2bClient.pauseSandbox(current.externalId());
            Instant pausedAt = clock.instant();
            recordRuntimeBilling(current, pausedAt, "browser_paused");
            auditRecorder.record(userId, assistantId, "sandbox.pause", "info", "success",
                    current.externalId(), Map.of("mode", config.mode(), "backedUp", backupTime != null));
            return sandboxRepository.updateLifecycle(
                            assistantId, BrowserStatus.PAUSED, "", null, pausedAt, backupTime)
                    .orElse(current);
        } catch (RuntimeException ex) {
            sandboxRepository.updateLifecycle(
                    assistantId, BrowserStatus.FAILED, truncate(ex.getMessage(), 500), null, null, null);
            auditRecorder.record(userId, assistantId, "sandbox.pause", "warn", "error",
                    current.externalId(), Map.of("error", truncate(ex.getMessage(), 200)));
            throw ex;
        }
    }

    @Override
    public BrowserSandbox destroy(UUID userId, UUID assistantId) {
        ensureEnabled();
        try (BrowserLockPort.Lease ignored = lockPort.acquireLifecycleLock(
                assistantId, Duration.ofSeconds(15), Duration.ofSeconds(60))) {
            Instant now = clock.instant();
            BrowserSandbox current = sandboxRepository.findByAssistantId(userId, assistantId)
                    .orElseGet(() -> BrowserSandbox.cold(userId, assistantId, config.e2bTemplateId(), now));

            ticketStore.revokeAndEvict(userId, assistantId, "browser_destroyed");
            lockPort.clearTakeoverLock(assistantId);
            lastE2bExtendAt.remove(assistantId);
            if (!config.isLocalMode() && !current.externalId().isBlank() && e2bClient != null) {
                sandboxRepository.updateLifecycle(assistantId, BrowserStatus.DESTROYING, "", null, null, null);
                e2bClient.destroySandbox(current.externalId());
            }
            recordRuntimeBilling(current, now, "browser_destroyed");
            auditRecorder.record(userId, assistantId, "sandbox.destroy", "info", "success",
                    current.externalId(), Map.of("mode", config.mode()));
            return sandboxRepository.upsert(new BrowserSandbox(
                    current.id(), userId, assistantId, "", current.templateId(),
                    BrowserStatus.DESTROYED, "", current.dekWrapped(), "", "",
                    current.lastStartedAt(), current.lastActiveAt(), current.pausedAt(),
                    current.lastBackupAt(), current.createdAt(), clock.instant()));
        }
    }

    @Override
    public ViewerTicket issueViewerTicket(UUID userId, UUID assistantId) {
        return startOrResume(userId, assistantId).viewer();
    }

    @Override
    public List<BrowserTab> listTabs(UUID userId, UUID assistantId) {
        ensureEnabled();
        BrowserSandbox running = ensureRunningSandbox(userId, assistantId);
        touchActivity(running);
        return daemonClient.listTabs(daemonBaseUrl(running.externalId()), resolveAuthTokens(running));
    }

    @Override
    public NavigateResult navigate(UUID userId, UUID assistantId, NavigateRequest request) {
        ensureEnabled();
        ensureNotTakeoverLocked(assistantId);
        BrowserSandbox running = ensureRunningSandbox(userId, assistantId);
        touchActivity(running);
        NavigateResult res = daemonClient.navigate(daemonBaseUrl(running.externalId()), resolveAuthTokens(running), request);
        auditRecorder.record(userId, assistantId, "browser.navigate", "info", "success", running.externalId(),
                Map.of("action", request.action(), "url", BrowserAuditRecorder.sanitizeUrl(res.url())));
        return res;
    }

    @Override
    public SnapshotResult snapshot(UUID userId, UUID assistantId, SnapshotOptions options) {
        ensureEnabled();
        BrowserSandbox running = ensureRunningSandbox(userId, assistantId);
        touchActivity(running);
        return daemonClient.snapshot(daemonBaseUrl(running.externalId()), resolveAuthTokens(running), options);
    }

    @Override
    public ActResult act(UUID userId, UUID assistantId, ActRequest request) {
        ensureEnabled();
        ensureNotTakeoverLocked(assistantId);
        BrowserSandbox running = ensureRunningSandbox(userId, assistantId);
        touchActivity(running);
        ActResult res = daemonClient.act(daemonBaseUrl(running.externalId()), resolveAuthTokens(running), request);
        // Never record typed text/passwords in audit logs
        auditRecorder.record(userId, assistantId, "browser.act", "info", "success", running.externalId(),
                Map.of("action", request.action(), "ref", request.ref(), "url", BrowserAuditRecorder.sanitizeUrl(res.url())));
        return res;
    }

    @Override
    public EvalResult evalJs(UUID userId, UUID assistantId, String expression) {
        ensureEnabled();
        ensureNotTakeoverLocked(assistantId);
        BrowserSandbox running = ensureRunningSandbox(userId, assistantId);
        touchActivity(running);
        EvalResult res = daemonClient.evalJs(daemonBaseUrl(running.externalId()), resolveAuthTokens(running), expression);
        auditRecorder.record(userId, assistantId, "browser.eval", "info", res.ok() ? "success" : "error",
                running.externalId(), Map.of("expressionSha256", BrowserAuditRecorder.hashExpression(expression)));
        return res;
    }

    @Override
    public ShellResult execShell(UUID userId, UUID assistantId, String command, String workdir, int timeoutSeconds) {
        ensureEnabled();
        DomainPreconditions.requireNonBlank(command, "command");
        BrowserSandbox running = ensureRunningSandbox(userId, assistantId);
        touchActivity(running);
        String effectiveWorkdir = resolveLocalWorkdir(assistantId, workdir);
        return daemonClient.execShell(
                daemonBaseUrl(running.externalId()),
                resolveAuthTokens(running),
                command,
                effectiveWorkdir,
                timeoutSeconds);
    }

    @Override
    public SyncStats syncWorkspaceToSandbox(UUID userId, UUID assistantId) {
        ensureEnabled();
        if (syncService == null) {
            return new SyncStats(0, 0, 0);
        }
        BrowserSandbox running = ensureRunningSandbox(userId, assistantId);
        touchActivity(running);
        return syncService.syncToSandbox(
                userId, assistantId, daemonBaseUrl(running.externalId()),
                resolveAuthTokens(running), localWorkspaceSubdir(assistantId));
    }

    @Override
    public SyncStats syncSandboxToWorkspace(UUID userId, UUID assistantId) {
        ensureEnabled();
        if (syncService == null) {
            return new SyncStats(0, 0, 0);
        }
        BrowserSandbox running = ensureRunningSandbox(userId, assistantId);
        touchActivity(running);
        return syncService.syncFromSandbox(
                userId, assistantId, daemonBaseUrl(running.externalId()),
                resolveAuthTokens(running), localWorkspaceSubdir(assistantId));
    }

    private StartResult startLocalMode(BrowserSandbox current, Instant now) {
        SandboxAuthTokens existing = resolveAuthTokens(current);
        String daemonToken = !config.localTrafficToken().isBlank()
                ? config.localTrafficToken()
                : (!existing.daemonToken().isBlank() ? existing.daemonToken() : randomToken(24));
        SandboxAuthTokens authTokens = SandboxAuthTokens.daemonOnly(daemonToken);
        String trafficTokenEnc = encryptAuthTokens(authTokens);
        String externalId = current.externalId().isBlank() ? "local-daemon" : current.externalId();
        BrowserSandbox running = sandboxRepository.upsert(new BrowserSandbox(
                current.id(), current.userId(), current.assistantId(), externalId, "local",
                BrowserStatus.RUNNING, "", current.dekWrapped(), "", trafficTokenEnc,
                current.status() == BrowserStatus.RUNNING && current.lastStartedAt() != null ? current.lastStartedAt() : now,
                now, current.pausedAt(), current.lastBackupAt(), current.createdAt(), now));
        if (syncService != null && current.status() != BrowserStatus.RUNNING) {
            try {
                syncService.syncToSandbox(
                        current.userId(), current.assistantId(), daemonBaseUrl(externalId),
                        authTokens, localWorkspaceSubdir(current.assistantId()));
            } catch (RuntimeException ex) {
                log.warn("Local sandbox initial sync skipped for assistant {}: {}",
                        current.assistantId(), ex.getMessage());
            }
        }
        ViewerTicket viewer = issueTicketInternal(running, authTokens, config.localVncPassword(), now);
        auditRecorder.record(current.userId(), current.assistantId(), "sandbox.start", "info", "success",
                externalId, Map.of("mode", "local"));
        return new StartResult(running, viewer);
    }

    private void touchActivity(BrowserSandbox running) {
        Instant now = clock.instant();
        try {
            sandboxRepository.touchLastActive(running.assistantId(), now);
        } catch (RuntimeException ex) {
            log.debug("Failed to touch last_active_at for assistant {}: {}", running.assistantId(), ex.getMessage());
        }
        if (!config.isLocalMode() && e2bClient != null && !running.externalId().isBlank()) {
            Instant prev = lastE2bExtendAt.get(running.assistantId());
            if (prev == null || Duration.between(prev, now).compareTo(E2B_EXTEND_MIN_INTERVAL) >= 0) {
                try {
                    e2bClient.extendTimeout(running.externalId(), (int) config.sandboxTimeout().toSeconds());
                    lastE2bExtendAt.put(running.assistantId(), now);
                } catch (RuntimeException ex) {
                    log.debug("E2B extendTimeout failed for {}: {}", running.externalId(), ex.getMessage());
                }
            }
        }
    }

    private void ensureNotTakeoverLocked(UUID assistantId) {
        if (lockPort.isTakeoverLocked(assistantId)) {
            throw new IllegalStateException(
                    "Human user interrupted and currently holds manual control of the browser. "
                            + "Stop calling browser tools immediately and wait until the user hands control back.");
        }
    }

    private void stopChromiumBestEffort(String baseUrl, SandboxAuthTokens authTokens, UUID assistantId) {
        try {
            daemonClient.stopChromium(baseUrl, authTokens);
        } catch (RuntimeException ex) {
            log.debug("Chromium stop before backup/restore skipped for assistant {}: {}", assistantId, ex.getMessage());
        }
    }

    private void startChromiumBestEffort(String baseUrl, SandboxAuthTokens authTokens, UUID assistantId) {
        try {
            daemonClient.startChromium(baseUrl, authTokens);
        } catch (RuntimeException ex) {
            log.warn("Chromium start after restore failed for assistant {}: {}", assistantId, ex.getMessage());
        }
    }

    private void recordRuntimeBilling(BrowserSandbox sandbox, Instant endedAt, String reason) {
        if (creditService == null || sandbox.status() != BrowserStatus.RUNNING || sandbox.lastStartedAt() == null) {
            return;
        }
        long elapsedSec = Math.max(1L, Duration.between(sandbox.lastStartedAt(), endedAt).toSeconds());
        String idemKey = "browser:" + sandbox.assistantId() + ":" + sandbox.lastStartedAt().toEpochMilli() + ":" + reason;
        try {
            creditService.recordSandboxUsage(sandbox.userId(), sandbox.assistantId(), idemKey, elapsedSec, reason);
        } catch (RuntimeException ex) {
            log.warn("Failed to record sandbox_seconds billing for assistant {}: {}",
                    sandbox.assistantId(), ex.getMessage());
        }
    }

    private String localWorkspaceSubdir(UUID assistantId) {
        return config.isLocalMode() ? "assistants/" + assistantId : "";
    }

    private String resolveLocalWorkdir(UUID assistantId, String requested) {
        String base = localWorkspaceSubdir(assistantId);
        if (base.isEmpty()) {
            return requested;
        }
        if (requested == null || requested.isBlank()) {
            return base;
        }
        return base + "/" + requested.trim();
    }

    private BrowserSandbox ensureRunningSandbox(UUID userId, UUID assistantId) {
        Optional<BrowserSandbox> existing = sandboxRepository.findByAssistantId(userId, assistantId);
        if (existing.isPresent() && existing.get().status() == BrowserStatus.RUNNING && !existing.get().externalId().isBlank()) {
            return existing.get();
        }
        return startOrResume(userId, assistantId).browser();
    }

    private String daemonBaseUrl(String externalId) {
        return daemonBaseUrlResolver.apply(externalId);
    }

    private SandboxAuthTokens resolveAuthTokens(BrowserSandbox sandbox) {
        if (config.isLocalMode() && !config.localTrafficToken().isBlank()) {
            return SandboxAuthTokens.daemonOnly(config.localTrafficToken());
        }
        return SandboxAuthTokens.decode(decryptTokenOrEmpty(sandbox.trafficTokenEnc()), TOKEN_MAPPER);
    }

    private String encryptAuthTokens(SandboxAuthTokens authTokens) {
        return cipher.encrypt(authTokens.encode(TOKEN_MAPPER)).ciphertext();
    }

    private ViewerTicket issueTicketInternal(
            BrowserSandbox sandbox,
            SandboxAuthTokens authTokens,
            String vncPassword,
            Instant now) {
        String token = randomToken(32);
        Duration ttl = config.ticketTtl();
        Instant expiresAt = now.plus(ttl);
        String upstreamBase = daemonBaseUrl(sandbox.externalId());

        ticketStore.saveTicket(new BrowserTicketStore.TicketRecord(
                token,
                sandbox.userId(),
                sandbox.assistantId(),
                sandbox.id(),
                sandbox.externalId(),
                upstreamBase,
                authTokens.daemonToken(),
                authTokens.e2bTrafficToken(),
                expiresAt), ttl);

        String encodedTicket = URLEncoder.encode(token, StandardCharsets.UTF_8);
        String rfbWsUrl = config.gatewayBaseUrl() + "/ws/rfb?ticket=" + encodedTicket;
        String controlWsUrl = config.gatewayBaseUrl() + "/ws/control?ticket=" + encodedTicket;
        long remainingSec = computeRuntimeRemainingSec(
                sandbox.lastActiveAt() != null ? sandbox.lastActiveAt() : sandbox.lastStartedAt(), now);
        return new ViewerTicket(
                ViewerProtocol.RFB_WS,
                expiresAt,
                rfbWsUrl,
                controlWsUrl,
                vncPassword,
                remainingSec);
    }

    private long computeRuntimeRemainingSec(Instant lastStartedAt, Instant now) {
        if (lastStartedAt == null) {
            return config.sandboxTimeout().toSeconds();
        }
        long elapsed = Math.max(0L, Duration.between(lastStartedAt, now).toSeconds());
        return Math.max(0L, config.sandboxTimeout().toSeconds() - elapsed);
    }

    private void configureVncPassword(String sandboxId, String envdToken, String vncPassword) {
        String cmd = "mkdir -p /home/user/.vnc && printf '%s\\n' \"$YUKI_VNC_PASSWORD\" | vncpasswd -f > /home/user/.vnc/passwd && chmod 600 /home/user/.vnc/passwd";
        ShellResult res = e2bClient.execCommand(sandboxId, envdToken, cmd, Map.of("YUKI_VNC_PASSWORD", vncPassword), 15);
        if (res.exitCode() != 0) {
            log.warn("VNC password update returned exitCode={} stderr={}", res.exitCode(), res.stderr());
        }
    }

    private void runResticBackup(
            String sandboxId,
            String envdToken,
            UUID userId,
            UUID assistantId,
            byte[] dekBytes) {
        Map<String, String> env = resticEnv(userId, assistantId, dekBytes);
        String cmd = "(restic snapshots >/dev/null 2>&1 || restic init) && "
                + "restic backup --exclude='*.tmp' --exclude='.cache' --exclude='Cache*' /workspace /home/user/.chrome-profile 2>&1";
        ShellResult res = e2bClient.execCommand(sandboxId, envdToken, cmd, env, 180);
        if (res.exitCode() != 0) {
            throw new IllegalStateException("Restic backup failed (exit=" + res.exitCode() + "): " + res.stderr());
        }
    }

    private void restoreResticSnapshot(
            String sandboxId,
            String envdToken,
            UUID userId,
            UUID assistantId,
            byte[] dekBytes) {
        Map<String, String> env = resticEnv(userId, assistantId, dekBytes);
        String cmd = "if restic snapshots --latest 1 >/dev/null 2>&1; then restic restore latest --target /; fi";
        ShellResult res = e2bClient.execCommand(sandboxId, envdToken, cmd, env, 180);
        if (res.exitCode() != 0) {
            log.warn("Restic restore returned exit={} for assistant {}: {}", res.exitCode(), assistantId, res.stderr());
        }
    }

    private Map<String, String> resticEnv(UUID userId, UUID assistantId, byte[] dekBytes) {
        Map<String, String> env = new LinkedHashMap<>();
        env.put("RESTIC_REPOSITORY", config.restic().repoUri(userId.toString(), assistantId.toString()));
        env.put("RESTIC_PASSWORD", deriveResticPassword(dekBytes, assistantId));
        env.put("AWS_ACCESS_KEY_ID", config.restic().accessKey());
        env.put("AWS_SECRET_ACCESS_KEY", config.restic().secretKey());
        return env;
    }

    static String deriveResticPassword(byte[] dekBytes, UUID assistantId) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(dekBytes, "HmacSHA256"));
            byte[] derived = mac.doFinal(("yuki-restic-v1:" + assistantId).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(derived);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HMAC-SHA256 derivation failed", ex);
        }
    }

    private String decryptToken(String ciphertext) {
        return cipher.decrypt(new EncryptedSecret(ciphertext, cipher.keyVersion()));
    }

    private String decryptTokenOrEmpty(String ciphertext) {
        if (ciphertext == null || ciphertext.isBlank()) {
            return "";
        }
        return decryptToken(ciphertext);
    }

    private BrowserSandbox withStatus(BrowserSandbox src, BrowserStatus status, String errorMessage, Instant now) {
        return new BrowserSandbox(
                src.id(), src.userId(), src.assistantId(), src.externalId(), src.templateId(),
                status, errorMessage, src.dekWrapped(), src.envdTokenEnc(), src.trafficTokenEnc(),
                src.lastStartedAt(), src.pausedAt(), src.lastBackupAt(), src.createdAt(), now);
    }

    private void ensureEnabled() {
        if (!config.enabled()) {
            throw new UnsupportedOperationException("Browser sandbox is disabled (yuki.browser.enabled=false)");
        }
    }

    private static byte[] randomBytes(int length) {
        byte[] out = new byte[length];
        RNG.nextBytes(out);
        return out;
    }

    private static String randomToken(int byteLen) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes(byteLen));
    }

    private static String randomVncPassword() {
        StringBuilder sb = new StringBuilder(VNC_PASSWORD_LEN);
        for (int i = 0; i < VNC_PASSWORD_LEN; i++) {
            sb.append(VNC_ALPHABET.charAt(RNG.nextInt(VNC_ALPHABET.length())));
        }
        return sb.toString();
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
