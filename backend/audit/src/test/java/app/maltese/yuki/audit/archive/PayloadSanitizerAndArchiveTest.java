package app.maltese.yuki.audit.archive;

import app.maltese.yuki.domain.telemetry.LlmSpanRecord;
import app.maltese.yuki.domain.workspace.ObjectStoragePort;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;

class PayloadSanitizerAndArchiveTest {

    @Test
    void sanitizerRedactsMediaBase64AndSecretsWhileKeepingTokenCounters() {
        PayloadSanitizer sanitizer = new PayloadSanitizer(new ObjectMapper());
        String raw = """
                {
                  "authorization": "Bearer eyJhbGciOiJIUzI1NiJ9.secretpayload",
                  "apiKey": "sk-proj-1234567890abcdef123456",
                  "input_tokens": 1200,
                  "cached_tokens": 800,
                  "prompt": "Using key sk-live-abcdef1234567890 and Bearer mysecrettokenvalue",
                  "image": "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk"
                }
                """;

        String sanitized = sanitizer.sanitize(raw);
        assertThat(sanitized).doesNotContain("eyJhbGciOiJIUzI1NiJ9");
        assertThat(sanitized).doesNotContain("sk-proj-1234567890");
        assertThat(sanitized).doesNotContain("sk-live-abcdef");
        assertThat(sanitized).doesNotContain("mysecrettokenvalue");
        assertThat(sanitized).doesNotContain("iVBORw0KGgo");
        assertThat(sanitized).contains("[REDACTED]");
        assertThat(sanitized).contains("[REDACTED_MEDIA mime=image/png sha256=");
        assertThat(sanitized).contains("\"input_tokens\":1200");
        assertThat(sanitized).contains("\"cached_tokens\":800");
    }

    @Test
    void archiveWriterPacksConcatenatedGzipMembersWithByteExactOffsets() {
        Map<String, byte[]> store = new ConcurrentHashMap<>();
        ObjectStoragePort memoryStorage = new ObjectStoragePort() {
            @Override
            public void putObject(String key, byte[] content, String contentType) {
                store.put(key, content.clone());
            }

            @Override
            public Optional<byte[]> getObject(String key) {
                return Optional.ofNullable(store.get(key));
            }

            @Override
            public void deleteObject(String key) {
                store.remove(key);
            }
        };

        RustFsArchiveWriter writer = new RustFsArchiveWriter(
                memoryStorage, "yuki-data", new PayloadSanitizer(new ObjectMapper()));

        UUID span1Id = UUID.randomUUID();
        UUID span2Id = UUID.randomUUID();
        UUID spanNoRawId = UUID.randomUUID();

        LlmSpanRecord s1 = sampleSpan(span1Id, "{\"msg\":\"hello-one\",\"api_key\":\"sk-1111111111111111\"}");
        LlmSpanRecord s2 = sampleSpan(span2Id, "{\"msg\":\"hello-two\",\"img\":\"data:image/jpeg;base64,/9j/4AAQSkZJRg==\"}");
        LlmSpanRecord s3 = sampleSpan(spanNoRawId, null);

        Map<UUID, ArchivePointer> pointers = writer.archiveBatch(
                List.of(s1, s2, s3), Instant.parse("2026-12-16T10:15:30Z"));

        assertThat(store).hasSize(1);
        assertThat(pointers).containsOnlyKeys(span1Id, span2Id);

        ArchivePointer p1 = pointers.get(span1Id);
        ArchivePointer p2 = pointers.get(span2Id);
        assertThat(p1.bucket()).isEqualTo("yuki-data");
        assertThat(p1.key()).startsWith("archives/llm/2026/12/16/").endsWith(".ndjson.gz");
        assertThat(p1.key()).isEqualTo(p2.key());
        assertThat(p1.offset()).isZero();
        assertThat(p2.offset()).isEqualTo(p1.length());

        String entry1 = writer.readEntry(p1).orElseThrow();
        String entry2 = writer.readEntry(p2).orElseThrow();
        assertThat(entry1).contains("hello-one").contains("[REDACTED]").doesNotContain("sk-1111");
        assertThat(entry2).contains("hello-two").contains("[REDACTED_MEDIA mime=image/jpeg");
    }

    private static LlmSpanRecord sampleSpan(UUID spanId, String rawPayload) {
        UUID uid = UUID.randomUUID();
        UUID aid = UUID.randomUUID();
        UUID rid = UUID.randomUUID();
        return new LlmSpanRecord(
                spanId, Instant.parse("2026-12-16T10:15:30Z"), uid, aid, rid, rid, null,
                "main", 1, "chat", null, "gpt-5", "medium", 200, "success", null,
                120, 900, 1000, 500, 200, 50, 3500, true,
                null, null, 0L, 0, rawPayload);
    }
}
