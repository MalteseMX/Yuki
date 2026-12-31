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
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;

/**
 * Manages live Admin-configured SMTP delivery settings and email verification toggle,
 * stored in {@code system_settings} with AES-GCM encrypted SMTP credentials and Redis Pub/Sub
 * hot-reload across API replicas.
 */
public final class SmtpSettingsService {

    private static final Logger log = LoggerFactory.getLogger(SmtpSettingsService.class);

    static final String KEY_EMAIL_VERIFICATION_REQUIRED = "auth.emailVerificationRequired";
    static final String KEY_SMTP_HOST = "auth.smtpHost";
    static final String KEY_SMTP_PORT = "auth.smtpPort";
    static final String KEY_SMTP_ENCRYPTION = "auth.smtpEncryption";
    static final String KEY_SMTP_USERNAME = "auth.smtpUsername";
    static final String KEY_SMTP_PASSWORD_ENC = "auth.smtpPasswordEnc";
    static final String KEY_SMTP_PASSWORD_VER = "auth.smtpPasswordVersion";
    static final String KEY_SMTP_PASSWORD_HINT = "auth.smtpPasswordHint";
    static final String KEY_SMTP_FROM_ADDRESS = "auth.smtpFromAddress";
    static final String KEY_SMTP_FROM_NAME = "auth.smtpFromName";

    private static final Set<String> ALLOWED_ENCRYPTIONS = Set.of("ssl", "starttls", "none");
    private static final int DEFAULT_PORT = 465;
    private static final String DEFAULT_ENCRYPTION = "ssl";
    private static final String DEFAULT_FROM_NAME = "Yuki";
    private static final String SMTP_TIMEOUT_MS = "10000";

    @FunctionalInterface
    public interface MailTransport {
        void send(SmtpSettings settings, String plainPassword, String toEmail, String subject, String plainText, String htmlBody);
    }

    public record SmtpSettings(
            boolean emailVerificationRequired,
            String smtpHost,
            int smtpPort,
            String smtpEncryption,
            String smtpUsername,
            String smtpPasswordEnc,
            String smtpPasswordVersion,
            String smtpPasswordHint,
            String smtpFromAddress,
            String smtpFromName
    ) {
        public boolean hasSmtpPassword() {
            return smtpPasswordEnc != null && !smtpPasswordEnc.isBlank();
        }

        public boolean isSmtpConfigured() {
            return smtpHost != null && !smtpHost.isBlank()
                    && smtpPort >= 1 && smtpPort <= 65535
                    && smtpFromAddress != null && !smtpFromAddress.isBlank();
        }
    }

    public record AdminSmtpSettingsView(
            boolean emailVerificationRequired,
            boolean smtpConfigured,
            String smtpHost,
            int smtpPort,
            String smtpEncryption,
            String smtpUsername,
            boolean hasSmtpPassword,
            String smtpPasswordHint,
            String smtpFromAddress,
            String smtpFromName
    ) {
    }

    public record UpdateSmtpSettingsRequest(
            Boolean emailVerificationRequired,
            String smtpHost,
            Integer smtpPort,
            String smtpEncryption,
            String smtpUsername,
            String smtpPassword,
            Boolean clearSmtpPassword,
            String smtpFromAddress,
            String smtpFromName
    ) {
    }

    public record SmtpTestResult(
            boolean ok,
            long latencyMs,
            String message
    ) {
    }

    private final SystemSettingsRepository settingsRepository;
    private final CredentialCipher cipher;
    private final AuditEventRepository auditRepository;
    private final ObjectMapper mapper;
    private final MailTransport transport;

    public SmtpSettingsService(
            SystemSettingsRepository settingsRepository,
            CredentialCipher cipher,
            AuditEventRepository auditRepository,
            ObjectMapper mapper) {
        this(settingsRepository, cipher, auditRepository, mapper, SmtpSettingsService::sendViaJavaMail);
    }

    SmtpSettingsService(
            SystemSettingsRepository settingsRepository,
            CredentialCipher cipher,
            AuditEventRepository auditRepository,
            ObjectMapper mapper,
            MailTransport transport) {
        this.settingsRepository = settingsRepository;
        this.cipher = cipher;
        this.auditRepository = auditRepository;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.transport = transport == null ? SmtpSettingsService::sendViaJavaMail : transport;
    }

    public SmtpSettings load() {
        Map<String, String> raw = safeLoadRaw();
        boolean required = readBoolean(raw, KEY_EMAIL_VERIFICATION_REQUIRED, false);
        String host = readString(raw, KEY_SMTP_HOST, "");
        int port = readInt(raw, KEY_SMTP_PORT, DEFAULT_PORT);
        String enc = normalizeEncryption(readString(raw, KEY_SMTP_ENCRYPTION, DEFAULT_ENCRYPTION));
        String username = readString(raw, KEY_SMTP_USERNAME, "");
        String passEnc = readString(raw, KEY_SMTP_PASSWORD_ENC, "");
        String passVer = readString(raw, KEY_SMTP_PASSWORD_VER, "v1");
        String passHint = readString(raw, KEY_SMTP_PASSWORD_HINT, "");
        String fromAddress = readString(raw, KEY_SMTP_FROM_ADDRESS, "");
        String fromName = readString(raw, KEY_SMTP_FROM_NAME, DEFAULT_FROM_NAME);
        if (fromName.isBlank()) {
            fromName = DEFAULT_FROM_NAME;
        }
        return new SmtpSettings(
                required, host, port, enc, username, passEnc, passVer, passHint, fromAddress, fromName);
    }

    public boolean isEmailVerificationEffective() {
        SmtpSettings s = load();
        return s.emailVerificationRequired() && s.isSmtpConfigured();
    }

    public AdminSmtpSettingsView getAdminView() {
        return toAdminView(load());
    }

    public AdminSmtpSettingsView update(UUID adminId, UpdateSmtpSettingsRequest req) {
        if (settingsRepository == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "system settings store unavailable");
        }
        SmtpSettings current = load();
        if (req == null) {
            return toAdminView(current);
        }

        boolean nextRequired = req.emailVerificationRequired() != null
                ? req.emailVerificationRequired()
                : current.emailVerificationRequired();
        String nextHost = req.smtpHost() != null ? sanitizeHeaderless(req.smtpHost().trim()) : current.smtpHost();
        if (!nextHost.isEmpty() && nextHost.chars().anyMatch(Character::isWhitespace)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "SMTP 服务器地址不能包含空白字符");
        }
        int nextPort = req.smtpPort() != null ? req.smtpPort() : current.smtpPort();
        if (nextPort < 1 || nextPort > 65535) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "SMTP 端口必须在 1 到 65535 之间");
        }
        String nextEncryption = req.smtpEncryption() != null
                ? parseStrictEncryption(req.smtpEncryption())
                : current.smtpEncryption();
        String nextUsername = req.smtpUsername() != null
                ? sanitizeHeaderless(req.smtpUsername().trim())
                : current.smtpUsername();
        String nextFromAddress = req.smtpFromAddress() != null
                ? sanitizeHeaderless(req.smtpFromAddress().trim())
                : current.smtpFromAddress();
        if (!nextFromAddress.isEmpty() && !isValidEmailSyntax(nextFromAddress)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "发件人邮箱格式不正确");
        }
        String nextFromName = req.smtpFromName() != null
                ? sanitizeHeaderless(req.smtpFromName().trim())
                : current.smtpFromName();
        if (nextFromName.isBlank()) {
            nextFromName = DEFAULT_FROM_NAME;
        }

        String nextPassEnc = current.smtpPasswordEnc();
        String nextPassVer = current.smtpPasswordVersion();
        String nextPassHint = current.smtpPasswordHint();
        if (Boolean.TRUE.equals(req.clearSmtpPassword())) {
            nextPassEnc = "";
            nextPassVer = "v1";
            nextPassHint = "";
        } else if (req.smtpPassword() != null && !req.smtpPassword().isBlank()) {
            if (cipher == null) {
                throw new ApiException(ErrorCode.INTERNAL_ERROR, "credential cipher unavailable");
            }
            String plain = req.smtpPassword();
            EncryptedSecret enc = cipher.encrypt(plain);
            nextPassEnc = enc.ciphertext();
            nextPassVer = enc.keyVersion();
            nextPassHint = SecretMasker.maskApiKey(plain);
        }

        if (nextRequired && (nextHost.isBlank() || nextFromAddress.isBlank())) {
            throw new ApiException(
                    ErrorCode.VALIDATION_ERROR,
                    "启用注册邮箱验证前，请先配置完整的 SMTP 服务器地址与发件人邮箱");
        }

        Map<String, String> toSave = new LinkedHashMap<>();
        toSave.put(KEY_EMAIL_VERIFICATION_REQUIRED, Boolean.toString(nextRequired));
        toSave.put(KEY_SMTP_HOST, mapper.writeValueAsString(nextHost));
        toSave.put(KEY_SMTP_PORT, Integer.toString(nextPort));
        toSave.put(KEY_SMTP_ENCRYPTION, mapper.writeValueAsString(nextEncryption));
        toSave.put(KEY_SMTP_USERNAME, mapper.writeValueAsString(nextUsername));
        toSave.put(KEY_SMTP_PASSWORD_ENC, mapper.writeValueAsString(nextPassEnc));
        toSave.put(KEY_SMTP_PASSWORD_VER, mapper.writeValueAsString(nextPassVer));
        toSave.put(KEY_SMTP_PASSWORD_HINT, mapper.writeValueAsString(nextPassHint));
        toSave.put(KEY_SMTP_FROM_ADDRESS, mapper.writeValueAsString(nextFromAddress));
        toSave.put(KEY_SMTP_FROM_NAME, mapper.writeValueAsString(nextFromName));

        settingsRepository.upsert(toSave, adminId);
        recordAudit(adminId, "admin.smtp.updated", Map.of(
                "emailVerificationRequired", nextRequired,
                "smtpHost", nextHost,
                "smtpPort", nextPort,
                "smtpEncryption", nextEncryption,
                "smtpConfigured", !nextHost.isBlank() && !nextFromAddress.isBlank()));
        return getAdminView();
    }

    public void sendMail(String toEmail, String subject, String plainText, String htmlBody) {
        SmtpSettings settings = load();
        if (!settings.isSmtpConfigured()) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "SMTP 发信服务尚未配置");
        }
        String cleanTo = sanitizeHeaderless(toEmail == null ? "" : toEmail.trim());
        if (!isValidEmailSyntax(cleanTo)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "收件人邮箱格式不正确");
        }
        String plainPassword = decryptPassword(settings);
        transport.send(settings, plainPassword, cleanTo, sanitizeHeaderless(subject), plainText, htmlBody);
    }

    public SmtpTestResult sendTestEmail(UUID adminId, String toEmail) {
        SmtpSettings settings = load();
        if (!settings.isSmtpConfigured()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "请先保存 SMTP 服务器地址与发件人邮箱");
        }
        String cleanTo = sanitizeHeaderless(toEmail == null ? "" : toEmail.trim());
        if (!isValidEmailSyntax(cleanTo)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "请输入合法的测试收件邮箱");
        }
        long start = System.nanoTime();
        try {
            String plainPassword = decryptPassword(settings);
            String plain = "这是一封来自 Yuki 管理后台的 SMTP 测试邮件。如果您收到此邮件，说明当前发信配置可用。";
            String html = """
                    <div style="font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;max-width:480px;margin:0 auto;padding:24px;color:#111827;">
                      <h2 style="margin:0 0 12px;font-size:18px;">Yuki SMTP 配置测试成功</h2>
                      <p style="margin:0;font-size:14px;line-height:1.6;color:#4b5563;">
                        这是一封来自 Yuki 管理后台的测试邮件。如果您收到此邮件，说明当前 SMTP 服务器配置可以正常发送注册验证码。
                      </p>
                    </div>
                    """;
            transport.send(settings, plainPassword, cleanTo, "Yuki SMTP 配置测试邮件", plain, html);
            long latencyMs = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);
            recordAudit(adminId, "admin.smtp.tested", Map.of("ok", true, "latencyMs", latencyMs));
            return new SmtpTestResult(true, latencyMs, "测试邮件已发送至 " + cleanTo);
        } catch (RuntimeException ex) {
            long latencyMs = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);
            String reason = summarizeError(ex);
            log.warn("SMTP test email failed: {}", reason);
            recordAudit(adminId, "admin.smtp.tested", Map.of("ok", false, "latencyMs", latencyMs));
            return new SmtpTestResult(false, latencyMs, reason);
        }
    }

    String decryptPassword(SmtpSettings s) {
        if (s == null || !s.hasSmtpPassword() || cipher == null) {
            return "";
        }
        return cipher.decrypt(new EncryptedSecret(s.smtpPasswordEnc(), s.smtpPasswordVersion()));
    }

    private static void sendViaJavaMail(
            SmtpSettings settings,
            String plainPassword,
            String toEmail,
            String subject,
            String plainText,
            String htmlBody) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(settings.smtpHost());
        sender.setPort(settings.smtpPort());
        sender.setDefaultEncoding(StandardCharsets.UTF_8.name());
        boolean useAuth = (settings.smtpUsername() != null && !settings.smtpUsername().isBlank())
                || (plainPassword != null && !plainPassword.isBlank());
        if (useAuth) {
            sender.setUsername(settings.smtpUsername());
            sender.setPassword(plainPassword);
        }

        Properties props = sender.getJavaMailProperties();
        props.put("mail.transport.protocol", "smtp");
        props.put("mail.smtp.auth", Boolean.toString(useAuth));
        props.put("mail.smtp.connectiontimeout", SMTP_TIMEOUT_MS);
        props.put("mail.smtp.timeout", SMTP_TIMEOUT_MS);
        props.put("mail.smtp.writetimeout", SMTP_TIMEOUT_MS);
        if ("ssl".equals(settings.smtpEncryption())) {
            props.put("mail.smtp.ssl.enable", "true");
            props.put("mail.smtp.ssl.checkserveridentity", "true");
        } else if ("starttls".equals(settings.smtpEncryption())) {
            props.put("mail.smtp.starttls.enable", "true");
            props.put("mail.smtp.starttls.required", "true");
            props.put("mail.smtp.ssl.checkserveridentity", "true");
        }

        try {
            MimeMessage msg = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(msg, true, StandardCharsets.UTF_8.name());
            helper.setFrom(new InternetAddress(settings.smtpFromAddress(), settings.smtpFromName(), StandardCharsets.UTF_8.name()));
            helper.setTo(toEmail);
            helper.setSubject(subject);
            helper.setText(plainText, htmlBody);
            sender.send(msg);
        } catch (MessagingException | UnsupportedEncodingException | MailException ex) {
            throw new IllegalStateException("SMTP 发送失败: " + summarizeError(ex), ex);
        }
    }

    private AdminSmtpSettingsView toAdminView(SmtpSettings s) {
        return new AdminSmtpSettingsView(
                s.emailVerificationRequired(),
                s.isSmtpConfigured(),
                s.smtpHost(),
                s.smtpPort(),
                s.smtpEncryption(),
                s.smtpUsername(),
                s.hasSmtpPassword(),
                s.smtpPasswordHint(),
                s.smtpFromAddress(),
                s.smtpFromName());
    }

    private Map<String, String> safeLoadRaw() {
        if (settingsRepository == null) {
            return Map.of();
        }
        try {
            Map<String, String> raw = settingsRepository.loadRaw();
            return raw == null ? Map.of() : raw;
        } catch (RuntimeException ex) {
            log.debug("Failed to load raw SMTP settings, using defaults: {}", ex.getMessage());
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

    private int readInt(Map<String, String> raw, String key, int fallback) {
        String val = raw.get(key);
        if (val == null || val.isBlank()) {
            return fallback;
        }
        try {
            JsonNode n = mapper.readTree(val);
            if (n != null && n.isIntegralNumber()) {
                int parsed = n.asInt();
                if (parsed >= 1 && parsed <= 65535) {
                    return parsed;
                }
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

    private static String normalizeEncryption(String raw) {
        String norm = raw == null ? DEFAULT_ENCRYPTION : raw.trim().toLowerCase(Locale.ROOT);
        return ALLOWED_ENCRYPTIONS.contains(norm) ? norm : DEFAULT_ENCRYPTION;
    }

    private static String parseStrictEncryption(String raw) {
        String norm = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (!ALLOWED_ENCRYPTIONS.contains(norm)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "SMTP 加密方式仅支持 ssl、starttls 或 none");
        }
        return norm;
    }

    private static String sanitizeHeaderless(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\r", "").replace("\n", "");
    }

    static boolean isValidEmailSyntax(String email) {
        if (email == null || email.isBlank() || email.length() > 254) {
            return false;
        }
        if (email.contains("\r") || email.contains("\n") || email.chars().anyMatch(Character::isWhitespace)) {
            return false;
        }
        int at = email.indexOf('@');
        if (at <= 0 || at != email.lastIndexOf('@') || at >= email.length() - 3) {
            return false;
        }
        String domain = email.substring(at + 1);
        return domain.contains(".") && !domain.startsWith(".") && !domain.endsWith(".");
    }

    private static String summarizeError(Throwable ex) {
        Throwable cur = ex;
        String msg = ex.getMessage();
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
            if (cur.getMessage() != null && !cur.getMessage().isBlank()) {
                msg = cur.getMessage();
            }
        }
        if (msg == null || msg.isBlank()) {
            return cur.getClass().getSimpleName();
        }
        return msg.length() > 240 ? msg.substring(0, 240) + "..." : msg;
    }

    private void recordAudit(UUID adminId, String action, Map<String, Object> details) {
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
                    action,
                    "medium",
                    "success",
                    "system_settings",
                    "smtp",
                    mapper.writeValueAsString(details)));
        } catch (RuntimeException ex) {
            log.warn("Failed to record SMTP audit log: {}", ex.getMessage());
        }
    }
}
