package app.maltese.yuki.execution.media;

import app.maltese.yuki.domain.media.MediaStoragePort;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.AbortMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompleteMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompletedMultipartUpload;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadResponse;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.ListPartsRequest;
import software.amazon.awssdk.services.s3.model.ListPartsResponse;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.Part;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.UploadPartRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedUploadPartRequest;
import software.amazon.awssdk.services.s3.presigner.model.UploadPartPresignRequest;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * S3-compatible multipart presigned media storage adapter backed by AWS SDK v2
 * (configured for RustFS with path-style access and optional distinct {@code publicEndpoint} for client SigV4 URLs).
 */
public final class S3MediaStorage implements MediaStoragePort, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(S3MediaStorage.class);

    private final S3Client s3;
    private final S3Presigner presigner;
    private final String bucket;
    private final AtomicBoolean bucketVerified = new AtomicBoolean(false);

    public S3MediaStorage(
            String endpoint,
            String publicEndpoint,
            String region,
            String accessKey,
            String secretKey,
            String bucket) {
        DomainPreconditions.requireNonBlank(endpoint, "endpoint");
        DomainPreconditions.requireNonBlank(bucket, "bucket");
        String effectivePublic = (publicEndpoint == null || publicEndpoint.isBlank())
                ? endpoint.trim()
                : publicEndpoint.trim();
        Region awsRegion = Region.of((region == null || region.isBlank()) ? "us-east-1" : region.trim());
        StaticCredentialsProvider creds = StaticCredentialsProvider.create(
                AwsBasicCredentials.create(
                        DomainPreconditions.requireNonBlank(accessKey, "accessKey"),
                        DomainPreconditions.requireNonBlank(secretKey, "secretKey")));
        S3Configuration s3Cfg = S3Configuration.builder()
                .pathStyleAccessEnabled(true)
                .checksumValidationEnabled(false)
                .build();

        this.bucket = bucket.trim();
        this.s3 = S3Client.builder()
                .endpointOverride(URI.create(endpoint.trim()))
                .region(awsRegion)
                .credentialsProvider(creds)
                .serviceConfiguration(s3Cfg)
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .build();
        this.presigner = S3Presigner.builder()
                .endpointOverride(URI.create(effectivePublic))
                .region(awsRegion)
                .credentialsProvider(creds)
                .serviceConfiguration(s3Cfg)
                .build();
    }

    @Override
    public String initiateMultipartUpload(String key, String contentType) {
        DomainPreconditions.requireNonBlank(key, "key");
        ensureBucket();
        String safeType = (contentType == null || contentType.isBlank()) ? "application/octet-stream" : contentType;
        CreateMultipartUploadResponse response = s3.createMultipartUpload(CreateMultipartUploadRequest.builder()
                .bucket(bucket)
                .key(key)
                .contentType(safeType)
                .build());
        return response.uploadId();
    }

    @Override
    public PresignedRequest presignUploadPart(String key, String uploadId, int partNumber, Duration ttl) {
        DomainPreconditions.requireNonBlank(key, "key");
        DomainPreconditions.requireNonBlank(uploadId, "uploadId");
        DomainPreconditions.requirePositive(partNumber, "partNumber");
        Duration duration = (ttl == null || ttl.isNegative() || ttl.isZero()) ? Duration.ofMinutes(15) : ttl;

        UploadPartRequest partReq = UploadPartRequest.builder()
                .bucket(bucket)
                .key(key)
                .uploadId(uploadId)
                .partNumber(partNumber)
                .build();
        PresignedUploadPartRequest presigned = presigner.presignUploadPart(UploadPartPresignRequest.builder()
                .signatureDuration(duration)
                .uploadPartRequest(partReq)
                .build());

        Map<String, String> headers = new LinkedHashMap<>();
        presigned.signedHeaders().forEach((name, values) -> {
            if (!"host".equalsIgnoreCase(name) && values != null && !values.isEmpty()) {
                headers.put(name, String.join(",", values));
            }
        });
        return new PresignedRequest(presigned.url().toString(), headers);
    }

    @Override
    public List<UploadedPart> listUploadedParts(String key, String uploadId) {
        DomainPreconditions.requireNonBlank(key, "key");
        DomainPreconditions.requireNonBlank(uploadId, "uploadId");
        List<UploadedPart> parts = new ArrayList<>();
        Integer marker = null;
        while (true) {
            ListPartsRequest.Builder reqBuilder = ListPartsRequest.builder()
                    .bucket(bucket)
                    .key(key)
                    .uploadId(uploadId);
            if (marker != null) {
                reqBuilder.partNumberMarker(marker);
            }
            ListPartsResponse resp = s3.listParts(reqBuilder.build());
            for (Part p : resp.parts()) {
                parts.add(new UploadedPart(
                        p.partNumber(),
                        p.eTag(),
                        p.size() == null ? 0L : p.size()));
            }
            if (!Boolean.TRUE.equals(resp.isTruncated())) {
                break;
            }
            marker = resp.nextPartNumberMarker();
            if (marker == null) {
                break;
            }
        }
        parts.sort(Comparator.comparingInt(UploadedPart::partNumber));
        return parts;
    }

    @Override
    public void completeMultipartUpload(String key, String uploadId, List<UploadedPart> parts) {
        DomainPreconditions.requireNonBlank(key, "key");
        DomainPreconditions.requireNonBlank(uploadId, "uploadId");
        if (parts == null || parts.isEmpty()) {
            throw new IllegalArgumentException("multipart upload has no parts to complete");
        }
        List<CompletedPart> completedParts = parts.stream()
                .sorted(Comparator.comparingInt(UploadedPart::partNumber))
                .map(p -> CompletedPart.builder()
                        .partNumber(p.partNumber())
                        .eTag(p.etag())
                        .build())
                .toList();
        s3.completeMultipartUpload(CompleteMultipartUploadRequest.builder()
                .bucket(bucket)
                .key(key)
                .uploadId(uploadId)
                .multipartUpload(CompletedMultipartUpload.builder().parts(completedParts).build())
                .build());
    }

    @Override
    public void abortMultipartUpload(String key, String uploadId) {
        if (key == null || key.isBlank() || uploadId == null || uploadId.isBlank()) {
            return;
        }
        try {
            s3.abortMultipartUpload(AbortMultipartUploadRequest.builder()
                    .bucket(bucket)
                    .key(key)
                    .uploadId(uploadId)
                    .build());
        } catch (S3Exception ex) {
            if (ex.statusCode() != 404) {
                log.warn("Failed to abort multipart upload {} for key {}: {}", uploadId, key, ex.getMessage());
            }
        }
    }

    @Override
    public String presignGetObject(String key, String filename, String contentType, Duration ttl) {
        DomainPreconditions.requireNonBlank(key, "key");
        Duration duration = (ttl == null || ttl.isNegative() || ttl.isZero()) ? Duration.ofMinutes(15) : ttl;
        GetObjectRequest.Builder getBuilder = GetObjectRequest.builder()
                .bucket(bucket)
                .key(key);
        if (contentType != null && !contentType.isBlank()) {
            getBuilder.responseContentType(contentType);
        }
        if (filename != null && !filename.isBlank()) {
            String safeName = sanitizeFilename(filename);
            boolean inline = contentType != null && (
                    contentType.toLowerCase(Locale.ROOT).startsWith("image/")
                            || contentType.toLowerCase(Locale.ROOT).startsWith("audio/")
                            || contentType.toLowerCase(Locale.ROOT).startsWith("video/")
                            || contentType.equalsIgnoreCase("application/pdf"));
            getBuilder.responseContentDisposition((inline ? "inline" : "attachment") + "; filename=\"" + safeName + "\"");
        }
        PresignedGetObjectRequest presigned = presigner.presignGetObject(GetObjectPresignRequest.builder()
                .signatureDuration(duration)
                .getObjectRequest(getBuilder.build())
                .build());
        return presigned.url().toString();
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

    private static String sanitizeFilename(String filename) {
        String cleaned = filename.replaceAll("[\\r\\n\"\\\\/]", "_").trim();
        return cleaned.isEmpty() ? "file" : cleaned;
    }

    @Override
    public void close() {
        presigner.close();
        s3.close();
    }
}
