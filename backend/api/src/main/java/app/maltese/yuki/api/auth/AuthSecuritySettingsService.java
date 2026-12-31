package app.maltese.yuki.api.auth;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.common.crypto.SecretMasker;
import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.audit.NewAuditEvent;
import app.maltese.yuki.domain.settings.SystemSettingsRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Manages live registration anti-abuse settings (open registration toggle, Cloudflare Turnstile,
 * disposable email filtering) persisted in {@code system_settings} with AES-GCM encrypted secrets
 * and Redis Pub/Sub hot-reload across API replicas.
 */
public final class AuthSecuritySettingsService {

    private static final Logger log = LoggerFactory.getLogger(AuthSecuritySettingsService.class);

    static final String KEY_REGISTRATION_ENABLED = "auth.registrationEnabled";
    static final String KEY_TURNSTILE_ENABLED = "auth.turnstileEnabled";
    static final String KEY_TURNSTILE_SITE_KEY = "auth.turnstileSiteKey";
    static final String KEY_TURNSTILE_SECRET_ENC = "auth.turnstileSecretKeyEnc";
    static final String KEY_TURNSTILE_SECRET_VER = "auth.turnstileSecretKeyVersion";
    static final String KEY_TURNSTILE_SECRET_HINT = "auth.turnstileSecretKeyHint";
    static final String KEY_TURNSTILE_HOSTNAMES = "auth.turnstileAllowedHostnames";
    static final String KEY_BLOCK_DISPOSABLE_EMAILS = "auth.blockDisposableEmails";

    public record AuthSecuritySettings(
            boolean registrationEnabled,
            boolean turnstileEnabled,
            String turnstileSiteKey,
            String turnstileSecretKeyEnc,
            String turnstileSecretKeyVersion,
            String turnstileSecretKeyHint,
            List<String> turnstileAllowedHostnames,
            boolean blockDisposableEmails
    ) {
        public boolean hasTurnstileSecretKey() {
            return turnstileSecretKeyEnc != null && !turnstileSecretKeyEnc.isBlank();
        }
    }

    public record PublicAuthConfigView(
            boolean registrationEnabled,
            boolean turnstileEnabled,
            String turnstileSiteKey,
            boolean emailVerificationRequired,
            boolean passwordResetEnabled
    ) {
        public PublicAuthConfigView(
                boolean registrationEnabled,
                boolean turnstileEnabled,
                String turnstileSiteKey,
                boolean emailVerificationRequired) {
            this(registrationEnabled, turnstileEnabled, turnstileSiteKey, emailVerificationRequired, false);
        }
    }

    public record AdminAuthSecurityView(
            boolean registrationEnabled,
            boolean turnstileEnabled,
            String turnstileSiteKey,
            boolean hasTurnstileSecretKey,
            String turnstileSecretKeyHint,
            List<String> turnstileAllowedHostnames,
            boolean blockDisposableEmails
    ) {
    }

    public record UpdateAuthSecurityRequest(
            Boolean registrationEnabled,
            Boolean turnstileEnabled,
            String turnstileSiteKey,
            String turnstileSecretKey,
            Boolean clearTurnstileSecretKey,
            List<String> turnstileAllowedHostnames,
            Boolean blockDisposableEmails
    ) {
    }

    private final SystemSettingsRepository settingsRepository;
    private final CredentialCipher cipher;
    private final AuditEventRepository auditRepository;
    private final ObjectMapper mapper;
    private final boolean defaultRegistrationEnabled;

    public AuthSecuritySettingsService(
            SystemSettingsRepository settingsRepository,
            CredentialCipher cipher,
            AuditEventRepository auditRepository,
            ObjectMapper mapper,
            boolean defaultRegistrationEnabled) {
        this.settingsRepository = settingsRepository;
        this.cipher = cipher;
        this.auditRepository = auditRepository;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.defaultRegistrationEnabled = defaultRegistrationEnabled;
    }

    public AuthSecuritySettings load() {
        Map<String, String> raw = safeLoadRaw();
        boolean regEnabled = readBoolean(raw, KEY_REGISTRATION_ENABLED, defaultRegistrationEnabled);
        boolean turnstileEnabled = readBoolean(raw, KEY_TURNSTILE_ENABLED, false);
        String siteKey = readString(raw, KEY_TURNSTILE_SITE_KEY, "");
        String secretEnc = readString(raw, KEY_TURNSTILE_SECRET_ENC, "");
        String secretVer = readString(raw, KEY_TURNSTILE_SECRET_VER, "v1");
        String secretHint = readString(raw, KEY_TURNSTILE_SECRET_HINT, "");
        List<String> hostnames = readStringList(raw, KEY_TURNSTILE_HOSTNAMES);
        boolean blockDisposable = readBoolean(raw, KEY_BLOCK_DISPOSABLE_EMAILS, true);
        return new AuthSecuritySettings(
                regEnabled,
                turnstileEnabled,
                siteKey,
                secretEnc,
                secretVer,
                secretHint,
                hostnames,
                blockDisposable);
    }

    public PublicAuthConfigView getPublicConfig() {
        AuthSecuritySettings s = load();
        boolean effectiveTurnstile = s.turnstileEnabled()
                && !s.turnstileSiteKey().isBlank()
                && s.hasTurnstileSecretKey();
        return new PublicAuthConfigView(
                s.registrationEnabled(),
                effectiveTurnstile,
                effectiveTurnstile ? s.turnstileSiteKey() : "",
                false);
    }

    public AdminAuthSecurityView getAdminView() {
        return toAdminView(load());
    }

    public AdminAuthSecurityView update(UUID adminId, UpdateAuthSecurityRequest req) {
        if (settingsRepository == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "system settings store unavailable");
        }
        AuthSecuritySettings current = load();
        if (req == null) {
            return toAdminView(current);
        }

        boolean nextRegEnabled = req.registrationEnabled() != null
                ? req.registrationEnabled()
                : current.registrationEnabled();
        boolean nextTurnstileEnabled = req.turnstileEnabled() != null
                ? req.turnstileEnabled()
                : current.turnstileEnabled();
        String nextSiteKey = req.turnstileSiteKey() != null
                ? req.turnstileSiteKey().trim()
                : current.turnstileSiteKey();
        boolean nextBlockDisposable = req.blockDisposableEmails() != null
                ? req.blockDisposableEmails()
                : current.blockDisposableEmails();
        List<String> nextHostnames = req.turnstileAllowedHostnames() != null
                ? normalizeHostnames(req.turnstileAllowedHostnames())
                : current.turnstileAllowedHostnames();

        String nextSecretEnc = current.turnstileSecretKeyEnc();
        String nextSecretVer = current.turnstileSecretKeyVersion();
        String nextSecretHint = current.turnstileSecretKeyHint();
        if (Boolean.TRUE.equals(req.clearTurnstileSecretKey())) {
            nextSecretEnc = "";
            nextSecretVer = "v1";
            nextSecretHint = "";
        } else if (req.turnstileSecretKey() != null && !req.turnstileSecretKey().isBlank()) {
            if (cipher == null) {
                throw new ApiException(ErrorCode.INTERNAL_ERROR, "credential cipher unavailable");
            }
            String plain = req.turnstileSecretKey().trim();
            EncryptedSecret enc = cipher.encrypt(plain);
            nextSecretEnc = enc.ciphertext();
            nextSecretVer = enc.keyVersion();
            nextSecretHint = SecretMasker.maskApiKey(plain);
        }

        if (nextTurnstileEnabled && (nextSiteKey.isBlank() || nextSecretEnc.isBlank())) {
            throw new ApiException(
                    ErrorCode.VALIDATION_ERROR,
                    "turnstileSiteKey and turnstileSecretKey are required when Turnstile is enabled");
        }

        Map<String, String> toSave = new LinkedHashMap<>();
        toSave.put(KEY_REGISTRATION_ENABLED, Boolean.toString(nextRegEnabled));
        toSave.put(KEY_TURNSTILE_ENABLED, Boolean.toString(nextTurnstileEnabled));
        toSave.put(KEY_TURNSTILE_SITE_KEY, mapper.writeValueAsString(nextSiteKey));
        toSave.put(KEY_TURNSTILE_SECRET_ENC, mapper.writeValueAsString(nextSecretEnc));
        toSave.put(KEY_TURNSTILE_SECRET_VER, mapper.writeValueAsString(nextSecretVer));
        toSave.put(KEY_TURNSTILE_SECRET_HINT, mapper.writeValueAsString(nextSecretHint));
        toSave.put(KEY_TURNSTILE_HOSTNAMES, mapper.writeValueAsString(nextHostnames));
        toSave.put(KEY_BLOCK_DISPOSABLE_EMAILS, Boolean.toString(nextBlockDisposable));

        settingsRepository.upsert(toSave, adminId);
        recordAudit(adminId, nextRegEnabled, nextTurnstileEnabled, nextBlockDisposable);
        return getAdminView();
    }

    public String decryptTurnstileSecret(AuthSecuritySettings s) {
        if (s == null || !s.hasTurnstileSecretKey() || cipher == null) {
            return "";
        }
        return cipher.decrypt(new EncryptedSecret(s.turnstileSecretKeyEnc(), s.turnstileSecretKeyVersion()));
    }

    private AdminAuthSecurityView toAdminView(AuthSecuritySettings s) {
        return new AdminAuthSecurityView(
                s.registrationEnabled(),
                s.turnstileEnabled(),
                s.turnstileSiteKey(),
                s.hasTurnstileSecretKey(),
                s.turnstileSecretKeyHint(),
                s.turnstileAllowedHostnames(),
                s.blockDisposableEmails());
    }

    private Map<String, String> safeLoadRaw() {
        if (settingsRepository == null) {
            return Map.of();
        }
        try {
            Map<String, String> raw = settingsRepository.loadRaw();
            return raw == null ? Map.of() : raw;
        } catch (RuntimeException ex) {
            log.debug("Failed to load raw auth security settings, using defaults: {}", ex.getMessage());
            return Map.of();
        }
    }

    private boolean readBoolean(Map<String, String> raw, String key, boolean fallback) {
        String val = raw.get(key);
        if (val == null || val.isBlank()) {
            return fallback;
        }
        try {
            JsonNode n = mapper.readTree(val);
            if (n != null && n.isBoolean()) {
                return n.asBoolean();
            }
        } catch (RuntimeException ignored) {
            // fallback
        }
        return fallback;
    }

    private String readString(Map<String, String> raw, String key, String fallback) {
        String val = raw.get(key);
        if (val == null || val.isBlank()) {
            return fallback;
        }
        try {
            JsonNode n = mapper.readTree(val);
            if (n != null && n.isString()) {
                return n.asString().trim();
            }
        } catch (RuntimeException ignored) {
            // fallback
        }
        return fallback;
    }

    private List<String> readStringList(Map<String, String> raw, String key) {
        String val = raw.get(key);
        if (val == null || val.isBlank()) {
            return List.of();
        }
        try {
            JsonNode n = mapper.readTree(val);
            if (n != null && n.isArray()) {
                List<String> out = new ArrayList<>();
                for (JsonNode el : n) {
                    if (el.isString() && !el.asString().isBlank()) {
                        out.add(el.asString().trim());
                    }
                }
                return List.copyOf(out);
            }
        } catch (RuntimeException ignored) {
            // fallback
        }
        return List.of();
    }

    private static List<String> normalizeHostnames(List<String> raw) {
        List<String> out = new ArrayList<>();
        for (String h : raw) {
            if (h == null) {
                continue;
            }
            String trimmed = h.trim().toLowerCase();
            if (!trimmed.isEmpty() && !out.contains(trimmed)) {
                out.add(trimmed);
            }
        }
        return List.copyOf(out);
    }

    private void recordAudit(
            UUID adminId,
            boolean registrationEnabled,
            boolean turnstileEnabled,
            boolean blockDisposableEmails) {
        if (auditRepository == null) {
            return;
        }
        try {
            auditRepository.record(new NewAuditEvent(
                    UuidV7.next(),
                    null,
                    "admin",
                    adminId == null ? "" : adminId.toString(),
                    "general",
                    "admin.auth_security.updated",
                    "medium",
                    "success",
                    "system_settings",
                    "auth_security",
                    mapper.writeValueAsString(Map.of(
                            "registrationEnabled", registrationEnabled,
                            "turnstileEnabled", turnstileEnabled,
                            "blockDisposableEmails", blockDisposableEmails))));
        } catch (RuntimeException ex) {
            log.warn("Failed to record auth security audit log: {}", ex.getMessage());
        }
    }
}
