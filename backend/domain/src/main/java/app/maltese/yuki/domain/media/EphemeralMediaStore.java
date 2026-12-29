package app.maltese.yuki.domain.media;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Short-lived multimodal inspection artifact store (browser screenshots, workspace images,
 * PDFs, and audio files) that automatically expires without polluting persistent storage.
 */
public interface EphemeralMediaStore {

    Duration DEFAULT_TTL = Duration.ofMinutes(20);
    int MAX_BYTES = 8 * 1024 * 1024;

    record StoredMedia(UUID id, String mimeType, String filename, byte[] bytes) {
        public StoredMedia {
            DomainPreconditions.requireNonNull(id, "id");
            DomainPreconditions.requireNonBlank(mimeType, "mimeType");
            filename = filename == null ? "" : filename.trim();
            bytes = bytes == null ? new byte[0] : bytes.clone();
        }
    }

    UUID store(UUID userId, String mimeType, String filename, byte[] bytes, Duration ttl);

    default UUID store(UUID userId, String mimeType, String filename, byte[] bytes) {
        return store(userId, mimeType, filename, bytes, DEFAULT_TTL);
    }

    Optional<StoredMedia> load(UUID userId, UUID mediaId);

    static EphemeralMediaStore noop() {
        return new EphemeralMediaStore() {
            @Override
            public UUID store(UUID userId, String mimeType, String filename, byte[] bytes, Duration ttl) {
                return UuidV7.next();
            }

            @Override
            public Optional<StoredMedia> load(UUID userId, UUID mediaId) {
                return Optional.empty();
            }
        };
    }

    static EphemeralMediaStore inMemory(int maxEntries) {
        int cap = Math.max(16, maxEntries);
        return new InMemoryEphemeralMediaStore(cap);
    }

    final class InMemoryEphemeralMediaStore implements EphemeralMediaStore {
        private record Entry(UUID userId, StoredMedia media, Instant expiresAt) {
        }

        private final int maxEntries;
        private final ConcurrentHashMap<UUID, Entry> entries = new ConcurrentHashMap<>();

        InMemoryEphemeralMediaStore(int maxEntries) {
            this.maxEntries = maxEntries;
        }

        @Override
        public UUID store(UUID userId, String mimeType, String filename, byte[] bytes, Duration ttl) {
            DomainPreconditions.requireNonNull(userId, "userId");
            DomainPreconditions.requireNonBlank(mimeType, "mimeType");
            if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) {
                throw new IllegalArgumentException("Ephemeral media bytes must be between 1 and " + MAX_BYTES);
            }
            Duration effectiveTtl = (ttl == null || ttl.isZero() || ttl.isNegative()) ? DEFAULT_TTL : ttl;
            Instant now = Instant.now();
            evictExpired(now);
            if (entries.size() >= maxEntries) {
                Iterator<Map.Entry<UUID, Entry>> it = entries.entrySet().iterator();
                if (it.hasNext()) {
                    it.next();
                    it.remove();
                }
            }
            UUID id = UuidV7.next();
            entries.put(id, new Entry(userId, new StoredMedia(id, mimeType.trim(), filename, bytes), now.plus(effectiveTtl)));
            return id;
        }

        @Override
        public Optional<StoredMedia> load(UUID userId, UUID mediaId) {
            if (userId == null || mediaId == null) {
                return Optional.empty();
            }
            Entry entry = entries.get(mediaId);
            if (entry == null || !entry.userId().equals(userId)) {
                return Optional.empty();
            }
            if (!entry.expiresAt().isAfter(Instant.now())) {
                entries.remove(mediaId);
                return Optional.empty();
            }
            return Optional.of(entry.media());
        }

        private void evictExpired(Instant now) {
            entries.entrySet().removeIf(e -> !e.getValue().expiresAt().isAfter(now));
        }
    }
}
