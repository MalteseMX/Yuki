package app.maltese.yuki.common.id;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UuidV7Test {

    @Test
    void generatesValidRfc9562MonotonicUuidV7() {
        Instant before = Instant.now().minusSeconds(1);
        UUID prev = null;
        for (int i = 0; i < 5_000; i++) {
            UUID id = UuidV7.next();
            assertEquals(7, id.version(), "version must be 7");
            assertEquals(2, id.variant(), "variant must be RFC 4122/9562 (2)");
            if (prev != null) {
                assertTrue(UuidV7.compareUnsigned(id, prev) > 0,
                        "UUIDv7 must be strictly monotonic in unsigned B-Tree order");
                assertTrue(id.toString().compareTo(prev.toString()) > 0,
                        "UUIDv7 canonical string representation must be strictly monotonic");
            }
            prev = id;
        }
        Instant extracted = UuidV7.extractTimestamp(prev);
        Instant after = Instant.now().plusSeconds(5);
        assertTrue(!extracted.isBefore(before) && !extracted.isAfter(after),
                "extracted timestamp should match current epoch ms: " + extracted);
    }

    @Test
    void generatesUniqueIdsUnderHighConcurrency() throws Exception {
        int threads = 8;
        int perThread = 2_000;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Callable<List<UUID>>> tasks = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                tasks.add(() -> {
                    List<UUID> ids = new ArrayList<>(perThread);
                    for (int i = 0; i < perThread; i++) {
                        ids.add(UuidV7.next());
                    }
                    return ids;
                });
            }
            List<Future<List<UUID>>> futures = pool.invokeAll(tasks);
            Set<UUID> all = new HashSet<>(threads * perThread);
            for (Future<List<UUID>> f : futures) {
                for (UUID id : f.get()) {
                    assertEquals(7, id.version());
                    assertTrue(all.add(id), "duplicate UUIDv7 detected: " + id);
                }
            }
            assertEquals(threads * perThread, all.size());
        } finally {
            pool.shutdownNow();
        }
    }
}
