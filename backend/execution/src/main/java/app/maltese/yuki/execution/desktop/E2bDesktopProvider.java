package app.maltese.yuki.execution.desktop;

import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.domain.desktop.DesktopProvider;
import app.maltese.yuki.domain.desktop.DesktopSandbox;
import app.maltese.yuki.domain.desktop.DesktopSandboxRepository;
import app.maltese.yuki.domain.desktop.DesktopStatus;
import app.maltese.yuki.domain.desktop.DesktopTicketStore;
import app.maltese.yuki.domain.desktop.ViewerProtocol;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Phase 8 cloud desktop control-plane provider supporting:
 * <ul>
 *   <li>E2B Sandbox lifecycle ({@code create}, {@code resume}, {@code pause}, {@code destroy})</li>
 *   <li>Per-sandbox AES-256 DEK envelope encryption wrapped by platform KEK ({@link CredentialCipher})</li>
 *   <li>Restic encrypted snapshot backup/restore to RustFS/S3 using DEK-derived repository passwords</li>
 *   <li>Bidirectional incremental workspace sync ({@link DesktopWorkspaceSyncService})</li>
 *   <li>Short-lived Redis viewer ticket issuance &amp; Pub/Sub eviction for stateless {@code desktop-gateway}</li>
 *   <li>Optional {@code local} daemon mode for local development without an E2B API key</li>
 * </ul>
 */
public final class E2bDesktopProvider implements DesktopProvider {

    private static final Logger log = LoggerFactory.getLogger(E2bDesktopProvider.class);
    private static final String VNC_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
    private static final int VNC_PASSWORD_LEN = 8;
    private static final SecureRandom RNG = new SecureRandom();

    private final DesktopConfig config;
    private final DesktopSandboxRepository sandboxRepository;
    private final DesktopTicketStore ticketStore;
    private final CredentialCipher cipher;
    private final E2bHttpClient e2bClient;
    private final DesktopWorkspaceSyncService syncService;
    private final Clock clock;

    public E2bDesktopProvider(
            DesktopConfig config,
            DesktopSandboxRepository sandboxRepository,
            DesktopTicketStore ticketStore,
            CredentialCipher cipher,
            E2bHttpClient e2bClient,
            DesktopWorkspaceSyncService syncService,
            Clock clock) {
        this.config = DomainPreconditions.requireNonNull(config, "config");
        this.sandboxRepository = DomainPreconditions.requireNonNull(sandboxRepository, "sandboxRepository");
        this.ticketStore = ticketStore == null ? DesktopTicketStore.noop() : ticketStore;
        this.cipher = DomainPreconditions.requireNonNull(cipher, "cipher");
        this.e2bClient = e2bClient;
        this.syncService = syncService;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Override
    public boolean isEnabled() {
        return config.enabled();
    }

    @Override
    public DesktopSandbox getStatus(UUID userId, UUID assistantId) {
        ensureEnabled();
        return sandboxRepository.findByAssistantId(userId, assistantId)
                .orElseGet(() -> DesktopSandbox.cold(userId, assistantId, config.e2bTemplateId(), clock.instant()));
    }

    @Override
    public StartResult startOrResume(UUID userId, UUID assistantId) {
        ensureEnabled();
        Instant now = clock.instant();
        DesktopSandbox current = sandboxRepository.findByAssistantId(userId, assistantId)
                .orElseGet(() -> DesktopSandbox.cold(userId, assistantId, config.e2bTemplateId(), now));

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

        String trafficToken = (current.trafficTokenEnc() != null && !current.trafficTokenEnc().isBlank())
                ? decryptToken(current.trafficTokenEnc())
                : randomToken(32);
        String trafficTokenEnc = cipher.encrypt(trafficToken).ciphertext();
        String vncPassword = randomVncPassword();
        int timeoutSec = (int) config.sandboxTimeout().toSeconds();

        try {
            if (current.status() == DesktopStatus.RUNNING && !current.externalId().isBlank()) {
                e2bClient.extendTimeout(current.externalId(), timeoutSec);
                String envdToken = decryptTokenOrEmpty(current.envdTokenEnc());
                configureVncPassword(current.externalId(), envdToken, vncPassword);
                DesktopSandbox updated = sandboxRepository.upsert(new DesktopSandbox(
                        current.id(), userId, assistantId, current.externalId(), current.templateId(),
                        DesktopStatus.RUNNING, "", dekWrapped, current.envdTokenEnc(), trafficTokenEnc,
                        now, current.pausedAt(), current.lastBackupAt(), current.createdAt(), now));
                ViewerTicket viewer = issueTicketInternal(updated, trafficToken, vncPassword, now);
                return new StartResult(updated, viewer);
            }

            E2bHttpClient.SandboxHandle handle = null;
            boolean restoredFromPause = false;
            if (current.status() == DesktopStatus.PAUSED && !current.externalId().isBlank()) {
                sandboxRepository.upsert(withStatus(current, DesktopStatus.RESUMING, "", now));
                try {
                    handle = e2bClient.resumeSandbox(current.externalId(), timeoutSec);
                    restoredFromPause = true;
                } catch (RuntimeException ex) {
                    log.warn("Failed to resume E2B sandbox {} for assistant {}, recreating fresh VM: {}",
                            current.externalId(), assistantId, ex.getMessage());
                }
            }

            if (handle == null) {
                sandboxRepository.upsert(withStatus(current, DesktopStatus.CREATING, "", now));
                Map<String, String> envVars = new LinkedHashMap<>();
                envVars.put("YUKI_TRAFFIC_TOKEN", trafficToken);
                envVars.put("YUKI_VNC_PASSWORD", vncPassword);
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
                trafficToken = handle.trafficAccessToken();
                trafficTokenEnc = cipher.encrypt(trafficToken).ciphertext();
            }

            DesktopSandbox initializing = sandboxRepository.upsert(new DesktopSandbox(
                    current.id(), userId, assistantId, handle.sandboxId(),
                    handle.templateId().isBlank() ? config.e2bTemplateId() : handle.templateId(),
                    DesktopStatus.INITIALIZING, "", dekWrapped, envdTokenEnc, trafficTokenEnc,
                    now, current.pausedAt(), current.lastBackupAt(), current.createdAt(), now));

            if (!restoredFromPause && current.lastBackupAt() != null && config.restic().enabled()) {
                restoreResticSnapshot(handle.sandboxId(), envdToken, userId, assistantId, dekBytes);
            }
            configureVncPassword(handle.sandboxId(), envdToken, vncPassword);
            if (syncService != null) {
                syncService.syncToDesktop(userId, assistantId, handle.sandboxId(), envdToken);
            }

            DesktopSandbox running = sandboxRepository.upsert(new DesktopSandbox(
                    initializing.id(), userId, assistantId, handle.sandboxId(), initializing.templateId(),
                    DesktopStatus.RUNNING, "", dekWrapped, envdTokenEnc, trafficTokenEnc,
                    now, current.pausedAt(), current.lastBackupAt(), current.createdAt(), clock.instant()));
            ViewerTicket viewer = issueTicketInternal(running, trafficToken, vncPassword, clock.instant());
            return new StartResult(running, viewer);
        } catch (RuntimeException ex) {
            sandboxRepository.upsert(withStatus(current, DesktopStatus.FAILED, truncate(ex.getMessage(), 500), clock.instant()));
            throw ex;
        }
    }

    @Override
    public DesktopSandbox pauseAndBackup(UUID userId, UUID assistantId) {
        ensureEnabled();
        Instant now = clock.instant();
        DesktopSandbox current = sandboxRepository.findByAssistantId(userId, assistantId)
                .orElseGet(() -> DesktopSandbox.cold(userId, assistantId, config.e2bTemplateId(), now));

        ticketStore.revokeAndEvict(userId, assistantId, "desktop_paused");

        if (config.isLocalMode() || current.externalId().isBlank()) {
            return sandboxRepository.upsert(new DesktopSandbox(
                    current.id(), userId, assistantId, current.externalId(), current.templateId(),
                    DesktopStatus.PAUSED, "", current.dekWrapped(), current.envdTokenEnc(), current.trafficTokenEnc(),
                    current.lastStartedAt(), now, current.lastBackupAt(), current.createdAt(), now));
        }

        sandboxRepository.updateLifecycle(assistantId, DesktopStatus.PAUSING, "", null, null, null);
        try {
            String envdToken = decryptTokenOrEmpty(current.envdTokenEnc());
            if (syncService != null) {
                syncService.syncFromDesktop(userId, assistantId, current.externalId(), envdToken);
            }
            Instant backupTime = current.lastBackupAt();
            if (config.restic().enabled() && !current.dekWrapped().isBlank()) {
                byte[] dekBytes = Base64.getDecoder().decode(decryptToken(current.dekWrapped()));
                runResticBackup(current.externalId(), envdToken, userId, assistantId, dekBytes);
                backupTime = clock.instant();
            }
            e2bClient.pauseSandbox(current.externalId());
            return sandboxRepository.updateLifecycle(
                            assistantId, DesktopStatus.PAUSED, "", null, clock.instant(), backupTime)
                    .orElse(current);
        } catch (RuntimeException ex) {
            sandboxRepository.updateLifecycle(
                    assistantId, DesktopStatus.FAILED, truncate(ex.getMessage(), 500), null, null, null);
            throw ex;
        }
    }

    @Override
    public DesktopSandbox destroy(UUID userId, UUID assistantId) {
        ensureEnabled();
        Instant now = clock.instant();
        DesktopSandbox current = sandboxRepository.findByAssistantId(userId, assistantId)
                .orElseGet(() -> DesktopSandbox.cold(userId, assistantId, config.e2bTemplateId(), now));

        ticketStore.revokeAndEvict(userId, assistantId, "desktop_destroyed");
        if (!config.isLocalMode() && !current.externalId().isBlank() && e2bClient != null) {
            sandboxRepository.updateLifecycle(assistantId, DesktopStatus.DESTROYING, "", null, null, null);
            e2bClient.destroySandbox(current.externalId());
        }
        return sandboxRepository.upsert(new DesktopSandbox(
                current.id(), userId, assistantId, "", current.templateId(),
                DesktopStatus.DESTROYED, "", current.dekWrapped(), "", "",
                current.lastStartedAt(), current.pausedAt(), current.lastBackupAt(), current.createdAt(), clock.instant()));
    }

    @Override
    public ExecResult execCommand(UUID userId, UUID assistantId, String command, int timeoutSeconds) {
        ensureEnabled();
        DomainPreconditions.requireNonBlank(command, "command");
        DesktopSandbox running = ensureRunningSandbox(userId, assistantId);
        if (config.isLocalMode()) {
            throw new UnsupportedOperationException("desktop_exec requires E2B mode (local mode only proxies VNC/control)");
        }
        String envdToken = decryptTokenOrEmpty(running.envdTokenEnc());
        return e2bClient.execCommand(running.externalId(), envdToken, command, Map.of(), timeoutSeconds);
    }

    @Override
    public byte[] captureScreenshot(UUID userId, UUID assistantId) {
        ensureEnabled();
        DesktopSandbox running = ensureRunningSandbox(userId, assistantId);
        if (config.isLocalMode()) {
            throw new UnsupportedOperationException("desktop_screenshot requires E2B mode");
        }
        String envdToken = decryptTokenOrEmpty(running.envdTokenEnc());
        String remoteFile = "/tmp/yuki-shot-" + UUID.randomUUID() + ".png";
        ExecResult res = e2bClient.execCommand(
                running.externalId(),
                envdToken,
                "DISPLAY=:0 scrot -o " + remoteFile + " || DISPLAY=:0 import -window root " + remoteFile
                        + " || DISPLAY=:99 scrot -o " + remoteFile,
                Map.of(),
                20);
        if (res.exitCode() != 0) {
            throw new IllegalStateException("Failed to capture desktop screenshot: " + res.stderr());
        }
        try {
            return e2bClient.readFile(running.externalId(), envdToken, remoteFile);
        } finally {
            try {
                e2bClient.execCommand(running.externalId(), envdToken, "rm -f " + remoteFile, Map.of(), 5);
            } catch (RuntimeException ignored) {
            }
        }
    }

    @Override
    public SyncStats syncWorkspaceToDesktop(UUID userId, UUID assistantId) {
        ensureEnabled();
        if (syncService == null || config.isLocalMode()) {
            return new SyncStats(0, 0, 0);
        }
        DesktopSandbox running = ensureRunningSandbox(userId, assistantId);
        return syncService.syncToDesktop(userId, assistantId, running.externalId(), decryptTokenOrEmpty(running.envdTokenEnc()));
    }

    @Override
    public SyncStats syncDesktopToWorkspace(UUID userId, UUID assistantId) {
        ensureEnabled();
        if (syncService == null || config.isLocalMode()) {
            return new SyncStats(0, 0, 0);
        }
        DesktopSandbox running = ensureRunningSandbox(userId, assistantId);
        return syncService.syncFromDesktop(userId, assistantId, running.externalId(), decryptTokenOrEmpty(running.envdTokenEnc()));
    }

    @Override
    public ViewerTicket issueViewerTicket(UUID userId, UUID assistantId) {
        return startOrResume(userId, assistantId).viewer();
    }

    private StartResult startLocalMode(DesktopSandbox current, Instant now) {
        String trafficToken = !config.localTrafficToken().isBlank()
                ? config.localTrafficToken()
                : (!current.trafficTokenEnc().isBlank() ? decryptToken(current.trafficTokenEnc()) : randomToken(24));
        String trafficTokenEnc = cipher.encrypt(trafficToken).ciphertext();
        String externalId = current.externalId().isBlank() ? "local-daemon" : current.externalId();
        DesktopSandbox running = sandboxRepository.upsert(new DesktopSandbox(
                current.id(), current.userId(), current.assistantId(), externalId, "local",
                DesktopStatus.RUNNING, "", current.dekWrapped(), "", trafficTokenEnc,
                now, current.pausedAt(), current.lastBackupAt(), current.createdAt(), now));
        ViewerTicket viewer = issueTicketInternal(running, trafficToken, config.localVncPassword(), now);
        return new StartResult(running, viewer);
    }

    private DesktopSandbox ensureRunningSandbox(UUID userId, UUID assistantId) {
        Optional<DesktopSandbox> existing = sandboxRepository.findByAssistantId(userId, assistantId);
        if (existing.isPresent() && existing.get().status() == DesktopStatus.RUNNING && !existing.get().externalId().isBlank()) {
            return existing.get();
        }
        return startOrResume(userId, assistantId).desktop();
    }

    private ViewerTicket issueTicketInternal(
            DesktopSandbox sandbox,
            String trafficToken,
            String vncPassword,
            Instant now) {
        String token = randomToken(32);
        Duration ttl = config.ticketTtl();
        Instant expiresAt = now.plus(ttl);
        String upstreamBase = config.daemonUpstreamBaseUrl(sandbox.externalId());

        ticketStore.saveTicket(new DesktopTicketStore.TicketRecord(
                token,
                sandbox.userId(),
                sandbox.assistantId(),
                sandbox.id(),
                sandbox.externalId(),
                upstreamBase,
                trafficToken,
                expiresAt), ttl);

        String encodedTicket = URLEncoder.encode(token, StandardCharsets.UTF_8);
        String rfbWsUrl = config.gatewayBaseUrl() + "/ws/rfb?ticket=" + encodedTicket;
        String controlWsUrl = config.gatewayBaseUrl() + "/ws/control?ticket=" + encodedTicket;
        long remainingSec = computeRuntimeRemainingSec(sandbox.lastStartedAt(), now);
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
        ExecResult res = e2bClient.execCommand(sandboxId, envdToken, cmd, Map.of("YUKI_VNC_PASSWORD", vncPassword), 15);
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
                + "restic backup --exclude='*.tmp' --exclude='.cache' /workspace /home/user/Desktop 2>&1";
        ExecResult res = e2bClient.execCommand(sandboxId, envdToken, cmd, env, 180);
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
        ExecResult res = e2bClient.execCommand(sandboxId, envdToken, cmd, env, 180);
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

    private DesktopSandbox withStatus(DesktopSandbox src, DesktopStatus status, String errorMessage, Instant now) {
        return new DesktopSandbox(
                src.id(), src.userId(), src.assistantId(), src.externalId(), src.templateId(),
                status, errorMessage, src.dekWrapped(), src.envdTokenEnc(), src.trafficTokenEnc(),
                src.lastStartedAt(), src.pausedAt(), src.lastBackupAt(), src.createdAt(), now);
    }

    private void ensureEnabled() {
        if (!config.enabled()) {
            throw new UnsupportedOperationException("Cloud desktop is disabled (yuki.desktop.enabled=false)");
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
