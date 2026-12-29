package app.maltese.yuki.execution.browser;

import java.time.Duration;

/**
 * Runtime configuration for the browser-only sandbox (unified E2B + local/Docker daemon mode)
 * and DEK-encrypted Restic backup to RustFS/S3.
 */
public record BrowserConfig(
        boolean enabled,
        String mode,
        String gatewayBaseUrl,
        String e2bApiBaseUrl,
        String e2bApiKey,
        String e2bTemplateId,
        String e2bSandboxDomain,
        String localDaemonBaseUrl,
        String localTrafficToken,
        String localVncPassword,
        Duration sandboxTimeout,
        Duration ticketTtl,
        String proxyUrl,
        ResticConfig restic,
        boolean allowPrivateNav
) {

    public BrowserConfig(
            boolean enabled,
            String mode,
            String gatewayBaseUrl,
            String e2bApiBaseUrl,
            String e2bApiKey,
            String e2bTemplateId,
            String e2bSandboxDomain,
            String localDaemonBaseUrl,
            String localTrafficToken,
            String localVncPassword,
            Duration sandboxTimeout,
            Duration ticketTtl,
            String proxyUrl,
            ResticConfig restic) {
        this(enabled, mode, gatewayBaseUrl, e2bApiBaseUrl, e2bApiKey, e2bTemplateId, e2bSandboxDomain,
                localDaemonBaseUrl, localTrafficToken, localVncPassword, sandboxTimeout, ticketTtl,
                proxyUrl, restic, false);
    }

    public record ResticConfig(
            boolean enabled,
            String s3Endpoint,
            String bucket,
            String accessKey,
            String secretKey,
            String keyPrefix
    ) {
        public static final ResticConfig DISABLED = new ResticConfig(false, "", "", "", "", "browser-backups");

        public ResticConfig {
            s3Endpoint = s3Endpoint == null ? "" : s3Endpoint.trim();
            bucket = bucket == null ? "" : bucket.trim();
            accessKey = accessKey == null ? "" : accessKey.trim();
            secretKey = secretKey == null ? "" : secretKey.trim();
            keyPrefix = (keyPrefix == null || keyPrefix.isBlank()) ? "browser-backups" : keyPrefix.trim();
        }

        public String repoUri(String userId, String assistantId) {
            String base = s3Endpoint.endsWith("/") ? s3Endpoint.substring(0, s3Endpoint.length() - 1) : s3Endpoint;
            return "s3:" + base + "/" + bucket + "/" + keyPrefix + "/" + userId + "/" + assistantId;
        }
    }

    public BrowserConfig {
        mode = (mode == null || mode.isBlank()) ? "e2b" : mode.trim().toLowerCase();
        gatewayBaseUrl = (gatewayBaseUrl == null || gatewayBaseUrl.isBlank())
                ? "ws://127.0.0.1:8085"
                : stripTrailingSlash(gatewayBaseUrl.trim());
        e2bApiBaseUrl = (e2bApiBaseUrl == null || e2bApiBaseUrl.isBlank())
                ? "https://api.e2b.app"
                : stripTrailingSlash(e2bApiBaseUrl.trim());
        e2bApiKey = e2bApiKey == null ? "" : e2bApiKey.trim();
        e2bTemplateId = (e2bTemplateId == null || e2bTemplateId.isBlank())
                ? "yuki-browser-v1"
                : e2bTemplateId.trim();
        e2bSandboxDomain = (e2bSandboxDomain == null || e2bSandboxDomain.isBlank())
                ? "e2b.app"
                : e2bSandboxDomain.trim();
        localDaemonBaseUrl = (localDaemonBaseUrl == null || localDaemonBaseUrl.isBlank())
                ? "http://127.0.0.1:6080"
                : stripTrailingSlash(localDaemonBaseUrl.trim());
        localTrafficToken = localTrafficToken == null ? "" : localTrafficToken.trim();
        localVncPassword = (localVncPassword == null || localVncPassword.isBlank())
                ? "yukivnc8"
                : localVncPassword.trim();
        sandboxTimeout = (sandboxTimeout == null || sandboxTimeout.isNegative() || sandboxTimeout.isZero())
                ? Duration.ofMinutes(15)
                : sandboxTimeout;
        ticketTtl = (ticketTtl == null || ticketTtl.isNegative() || ticketTtl.isZero())
                ? Duration.ofMinutes(10)
                : ticketTtl;
        proxyUrl = proxyUrl == null ? "" : proxyUrl.trim();
        restic = restic == null ? ResticConfig.DISABLED : restic;
    }

    public boolean isLocalMode() {
        return "local".equalsIgnoreCase(mode);
    }

    public String daemonUpstreamBaseUrl(String externalId) {
        if (isLocalMode()) {
            return localDaemonBaseUrl;
        }
        return "https://6080-" + externalId + "." + e2bSandboxDomain;
    }

    private static String stripTrailingSlash(String url) {
        String s = url;
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }
}
