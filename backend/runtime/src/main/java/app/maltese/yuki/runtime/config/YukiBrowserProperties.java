package app.maltese.yuki.runtime.config;

import app.maltese.yuki.execution.browser.BrowserConfig;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Strongly-typed {@code yuki.browser.*} configuration shared between {@code api} and {@code worker}.
 */
@ConfigurationProperties(prefix = "yuki.browser")
public class YukiBrowserProperties {

    private boolean enabled = false;
    private String mode = "e2b";
    private String gatewayBaseUrl = "ws://127.0.0.1:8085";
    private long sandboxTimeoutSeconds = 900;
    private long ticketTtlSeconds = 600;
    private int reaperBatchLimit = 50;
    private String proxyUrl = "";
    private boolean allowPrivateNav = false;
    private E2b e2b = new E2b();
    private Local local = new Local();
    private Restic restic = new Restic();

    public BrowserConfig toBrowserConfig(YukiStorageProperties storage) {
        String resticEndpoint = nonBlankOr(restic.s3Endpoint, storage.getEndpoint());
        String resticBucket = nonBlankOr(restic.bucket, storage.resolveMediaBucket());
        String resticAccessKey = nonBlankOr(restic.accessKey, storage.getAccessKey());
        String resticSecretKey = nonBlankOr(restic.secretKey, storage.getSecretKey());
        return new BrowserConfig(
                enabled,
                mode,
                gatewayBaseUrl,
                e2b.apiBaseUrl,
                e2b.apiKey,
                e2b.templateId,
                e2b.sandboxDomain,
                local.daemonBaseUrl,
                local.trafficToken,
                local.vncPassword,
                Duration.ofSeconds(sandboxTimeoutSeconds),
                Duration.ofSeconds(ticketTtlSeconds),
                proxyUrl,
                new BrowserConfig.ResticConfig(
                        restic.enabled,
                        resticEndpoint,
                        resticBucket,
                        resticAccessKey,
                        resticSecretKey,
                        restic.keyPrefix),
                allowPrivateNav);
    }

    private static String nonBlankOr(String candidate, String fallback) {
        return (candidate == null || candidate.isBlank()) ? fallback : candidate;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getMode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode;
    }

    public String getGatewayBaseUrl() {
        return gatewayBaseUrl;
    }

    public void setGatewayBaseUrl(String gatewayBaseUrl) {
        this.gatewayBaseUrl = gatewayBaseUrl;
    }

    public long getSandboxTimeoutSeconds() {
        return sandboxTimeoutSeconds;
    }

    public void setSandboxTimeoutSeconds(long sandboxTimeoutSeconds) {
        this.sandboxTimeoutSeconds = sandboxTimeoutSeconds;
    }

    public long getTicketTtlSeconds() {
        return ticketTtlSeconds;
    }

    public void setTicketTtlSeconds(long ticketTtlSeconds) {
        this.ticketTtlSeconds = ticketTtlSeconds;
    }

    public int getReaperBatchLimit() {
        return reaperBatchLimit;
    }

    public void setReaperBatchLimit(int reaperBatchLimit) {
        this.reaperBatchLimit = reaperBatchLimit;
    }

    public String getProxyUrl() {
        return proxyUrl;
    }

    public void setProxyUrl(String proxyUrl) {
        this.proxyUrl = proxyUrl;
    }

    public boolean isAllowPrivateNav() {
        return allowPrivateNav;
    }

    public void setAllowPrivateNav(boolean allowPrivateNav) {
        this.allowPrivateNav = allowPrivateNav;
    }

    public E2b getE2b() {
        return e2b;
    }

    public void setE2b(E2b e2b) {
        this.e2b = e2b;
    }

    public Local getLocal() {
        return local;
    }

    public void setLocal(Local local) {
        this.local = local;
    }

    public Restic getRestic() {
        return restic;
    }

    public void setRestic(Restic restic) {
        this.restic = restic;
    }

    public static class E2b {
        private String apiBaseUrl = "https://api.e2b.app";
        private String apiKey = "";
        private String templateId = "yuki-browser-v1";
        private String sandboxDomain = "e2b.app";

        public String getApiBaseUrl() {
            return apiBaseUrl;
        }

        public void setApiBaseUrl(String apiBaseUrl) {
            this.apiBaseUrl = apiBaseUrl;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getTemplateId() {
            return templateId;
        }

        public void setTemplateId(String templateId) {
            this.templateId = templateId;
        }

        public String getSandboxDomain() {
            return sandboxDomain;
        }

        public void setSandboxDomain(String sandboxDomain) {
            this.sandboxDomain = sandboxDomain;
        }
    }

    public static class Local {
        private String daemonBaseUrl = "http://127.0.0.1:6080";
        private String trafficToken = "";
        private String vncPassword = "yukivnc8";

        public String getDaemonBaseUrl() {
            return daemonBaseUrl;
        }

        public void setDaemonBaseUrl(String daemonBaseUrl) {
            this.daemonBaseUrl = daemonBaseUrl;
        }

        public String getTrafficToken() {
            return trafficToken;
        }

        public void setTrafficToken(String trafficToken) {
            this.trafficToken = trafficToken;
        }

        public String getVncPassword() {
            return vncPassword;
        }

        public void setVncPassword(String vncPassword) {
            this.vncPassword = vncPassword;
        }
    }

    public static class Restic {
        private boolean enabled = false;
        private String s3Endpoint = "";
        private String bucket = "";
        private String accessKey = "";
        private String secretKey = "";
        private String keyPrefix = "browser-backups";

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getS3Endpoint() {
            return s3Endpoint;
        }

        public void setS3Endpoint(String s3Endpoint) {
            this.s3Endpoint = s3Endpoint;
        }

        public String getBucket() {
            return bucket;
        }

        public void setBucket(String bucket) {
            this.bucket = bucket;
        }

        public String getAccessKey() {
            return accessKey;
        }

        public void setAccessKey(String accessKey) {
            this.accessKey = accessKey;
        }

        public String getSecretKey() {
            return secretKey;
        }

        public void setSecretKey(String secretKey) {
            this.secretKey = secretKey;
        }

        public String getKeyPrefix() {
            return keyPrefix;
        }

        public void setKeyPrefix(String keyPrefix) {
            this.keyPrefix = keyPrefix;
        }
    }
}
