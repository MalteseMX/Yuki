package app.maltese.yuki.audit.archive;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.telemetry.LlmSpanRecord;
import app.maltese.yuki.domain.workspace.ObjectStoragePort;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Compresses sanitized LLM request/response payloads as concatenated RFC 1952 GZIP members into
 * a single batch object in RustFS and returns exact {@code (bucket, key, offset, length)} pointers
 * so individual spans can later be fetched via HTTP {@code Range} reads without inflating the whole batch.
 */
public final class RustFsArchiveWriter {

    private final ObjectStoragePort storage;
    private final String bucket;
    private final PayloadSanitizer sanitizer;

    public RustFsArchiveWriter(ObjectStoragePort storage, String bucket, PayloadSanitizer sanitizer) {
        this.storage = DomainPreconditions.requireNonNull(storage, "storage");
        this.bucket = DomainPreconditions.requireNonBlank(bucket, "bucket");
        this.sanitizer = DomainPreconditions.requireNonNull(sanitizer, "sanitizer");
    }

    public Map<UUID, ArchivePointer> archiveBatch(List<LlmSpanRecord> spans, Instant batchTime) {
        if (spans == null || spans.isEmpty()) {
            return Map.of();
        }
        Instant ts = batchTime == null ? Instant.now() : batchTime;
        ZonedDateTime utc = ts.atZone(ZoneOffset.UTC);
        String key = String.format(
                "archives/llm/%04d/%02d/%02d/%s.ndjson.gz",
                utc.getYear(), utc.getMonthValue(), utc.getDayOfMonth(), UUID.randomUUID());

        ByteArrayOutputStream batchOut = new ByteArrayOutputStream();
        Map<UUID, ArchivePointer> pointers = new LinkedHashMap<>();

        for (LlmSpanRecord span : spans) {
            if (span == null || span.rawPayloadJson() == null || span.rawPayloadJson().isBlank()) {
                continue;
            }
            String sanitized = sanitizer.sanitize(span.rawPayloadJson());
            byte[] member = gzipMember(sanitized + "\n");
            long offset = batchOut.size();
            batchOut.writeBytes(member);
            pointers.put(span.spanId(), new ArchivePointer(bucket, key, offset, member.length));
        }

        if (pointers.isEmpty()) {
            return Map.of();
        }

        storage.putObject(key, batchOut.toByteArray(), "application/gzip");
        return Map.copyOf(pointers);
    }

    public Optional<String> readEntry(ArchivePointer pointer) {
        if (pointer == null || pointer.key() == null || pointer.key().isBlank() || pointer.length() <= 0) {
            return Optional.empty();
        }
        Optional<byte[]> allOpt = storage.getObject(pointer.key());
        if (allOpt.isEmpty()) {
            return Optional.empty();
        }
        byte[] all = allOpt.get();
        int offset = Math.toIntExact(pointer.offset());
        if (offset < 0 || offset + pointer.length() > all.length) {
            throw new IllegalStateException("archive pointer out of bounds: " + pointer);
        }
        try (GZIPInputStream gis = new GZIPInputStream(
                new ByteArrayInputStream(all, offset, pointer.length()))) {
            return Optional.of(new String(gis.readAllBytes(), StandardCharsets.UTF_8).stripTrailing());
        } catch (IOException ex) {
            throw new IllegalStateException("failed to decompress archive entry: " + pointer.key(), ex);
        }
    }

    private static byte[] gzipMember(String line) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gos = new GZIPOutputStream(out)) {
            gos.write(line.getBytes(StandardCharsets.UTF_8));
        } catch (IOException ex) {
            throw new IllegalStateException("failed to compress archive member", ex);
        }
        return out.toByteArray();
    }
}
