package app.maltese.yuki.execution.workspace;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.workspace.ObjectStoragePort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.net.URI;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * S3-compatible object storage adapter backed by AWS SDK v2 (configured for RustFS with path-style access).
 */
public final class S3ObjectStorage implements ObjectStoragePort, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(S3ObjectStorage.class);

    private final S3Client s3;
    private final String bucket;
    private final AtomicBoolean bucketVerified = new AtomicBoolean(false);

    public S3ObjectStorage(String endpoint, String region, String accessKey, String secretKey, String bucket) {
        DomainPreconditions.requireNonBlank(endpoint, "endpoint");
        DomainPreconditions.requireNonBlank(bucket, "bucket");
        this.bucket = bucket.trim();
        this.s3 = S3Client.builder()
                .endpointOverride(URI.create(endpoint.trim()))
                .region(Region.of((region == null || region.isBlank()) ? "us-east-1" : region.trim()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(
                                DomainPreconditions.requireNonBlank(accessKey, "accessKey"),
                                DomainPreconditions.requireNonBlank(secretKey, "secretKey"))))
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(true)
                        .build())
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .build();
    }

    @Override
    public void putObject(String key, byte[] content, String contentType) {
        DomainPreconditions.requireNonBlank(key, "key");
        ensureBucket();
        PutObjectRequest req = PutObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .contentType(contentType == null || contentType.isBlank() ? "application/octet-stream" : contentType)
                .build();
        s3.putObject(req, RequestBody.fromBytes(content == null ? new byte[0] : content));
    }

    @Override
    public Optional<byte[]> getObject(String key) {
        DomainPreconditions.requireNonBlank(key, "key");
        try {
            ResponseBytes<GetObjectResponse> bytes = s3.getObjectAsBytes(GetObjectRequest.builder()
                    .bucket(bucket)
                    .key(key)
                    .build());
            return Optional.of(bytes.asByteArray());
        } catch (NoSuchKeyException | NoSuchBucketException notFound) {
            return Optional.empty();
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                return Optional.empty();
            }
            throw ex;
        }
    }

    @Override
    public void deleteObject(String key) {
        if (key == null || key.isBlank()) {
            return;
        }
        try {
            s3.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key).build());
        } catch (S3Exception ex) {
            if (ex.statusCode() != 404) {
                log.warn("Failed to delete object {} from bucket {}: {}", key, bucket, ex.getMessage());
            }
        }
    }

    private void ensureBucket() {
        if (bucketVerified.get()) {
            return;
        }
        try {
            s3.headBucket(HeadBucketRequest.builder().bucket(bucket).build());
            bucketVerified.set(true);
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404 || ex instanceof NoSuchBucketException) {
                try {
                    s3.createBucket(CreateBucketRequest.builder().bucket(bucket).build());
                } catch (S3Exception createEx) {
                    if (createEx.statusCode() != 409) {
                        throw createEx;
                    }
                }
                bucketVerified.set(true);
            } else {
                throw ex;
            }
        }
    }

    @Override
    public void close() {
        s3.close();
    }
}
