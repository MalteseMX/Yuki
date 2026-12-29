package app.maltese.yuki.runtime.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Unified S3/RustFS configuration shared across {@code api} and {@code worker} for media assets,
 * assistant workspaces, telemetry archives, and browser Restic backups.
 */
@ConfigurationProperties(prefix = "yuki.s3")
public class YukiStorageProperties {

    private String endpoint = "http://localhost:9000";
    private String publicEndpoint = "";
    private String region = "us-east-1";
    private String accessKey = "rustfsadmin";
    private String secretKey = "rustfsadmin";
    private String bucket = "yuki-data";
    private String mediaBucket = "";
    private String workspaceBucket = "";
    private String archiveBucket = "";

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public String getPublicEndpoint() {
        return publicEndpoint;
    }

    public void setPublicEndpoint(String publicEndpoint) {
        this.publicEndpoint = publicEndpoint;
    }

    public String resolvePublicEndpoint() {
        return (publicEndpoint == null || publicEndpoint.isBlank()) ? endpoint : publicEndpoint;
    }

    public String getRegion() {
        return region;
    }

    public void setRegion(String region) {
        this.region = region;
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

    public String getBucket() {
        return bucket;
    }

    public void setBucket(String bucket) {
        this.bucket = bucket;
    }

    public String getMediaBucket() {
        return mediaBucket;
    }

    public void setMediaBucket(String mediaBucket) {
        this.mediaBucket = mediaBucket;
    }

    public String getWorkspaceBucket() {
        return workspaceBucket;
    }

    public void setWorkspaceBucket(String workspaceBucket) {
        this.workspaceBucket = workspaceBucket;
    }

    public String getArchiveBucket() {
        return archiveBucket;
    }

    public void setArchiveBucket(String archiveBucket) {
        this.archiveBucket = archiveBucket;
    }

    public String resolveMediaBucket() {
        if (mediaBucket != null && !mediaBucket.isBlank()) {
            return mediaBucket;
        }
        return (bucket == null || bucket.isBlank()) ? "yuki-data" : bucket;
    }

    public String resolveWorkspaceBucket() {
        if (workspaceBucket != null && !workspaceBucket.isBlank()) {
            return workspaceBucket;
        }
        return (bucket == null || bucket.isBlank()) ? "yuki-workspaces" : bucket;
    }

    public String resolveArchiveBucket() {
        if (archiveBucket != null && !archiveBucket.isBlank()) {
            return archiveBucket;
        }
        return resolveMediaBucket();
    }
}
