package app.maltese.yuki.common.id;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.UUID;

/**
 * Pure-JDK RFC 9562 UUIDv7 generator with sub-millisecond monotonic ordering (Method 1).
 *
 * <p>Layout (128 bits):
 * <ul>
 *   <li>48-bit big-endian Unix timestamp in milliseconds ({@code unix_ts_ms})</li>
 *   <li>4-bit version ({@code 0111} = 7)</li>
 *   <li>12-bit monotonic sub-millisecond counter ({@code rand_a}, seeded randomly per new millisecond)</li>
 *   <li>2-bit RFC 4122/9562 variant ({@code 10})</li>
 *   <li>62-bit cryptographically strong random bits ({@code rand_b})</li>
 * </ul>
 *
 * <p>Thread-safe and strictly monotonic even under multi-threaded burst generation or minor
 * wall-clock rollbacks. Zero external dependencies so {@code common} stays framework-free.
 */
public final class UuidV7 {

    private static final int COUNTER_MASK = 0x0FFF;
    private static final long RANDOM_62_MASK = 0x3FFF_FFFF_FFFF_FFFFL;
    private static final long VARIANT_2_BITS = 0x8000_0000_0000_0000L;
    private static final long VERSION_7_BITS = 0x0000_0000_0000_7000L;

    private static final SecureRandom RNG = new SecureRandom();
    private static final Object LOCK = new Object();

    private static long lastTimestampMs = -1L;
    private static int lastCounter = 0;

    private UuidV7() {
    }

    /**
     * Generates the next strictly monotonically increasing RFC 9562 UUIDv7.
     */
    public static UUID next() {
        long timestampMs;
        int counter;
        long randB = RNG.nextLong() & RANDOM_62_MASK;

        synchronized (LOCK) {
            long now = System.currentTimeMillis();
            if (now > lastTimestampMs) {
                timestampMs = now;
                // Seed top bit 0 so up to 2048 sequential IDs fit cleanly in one millisecond
                // before rolling the logical timestamp forward by 1 ms.
                counter = RNG.nextInt(0x0800);
            } else {
                timestampMs = lastTimestampMs;
                counter = (lastCounter + 1) & COUNTER_MASK;
                if (counter == 0) {
                    timestampMs = lastTimestampMs + 1;
                }
            }
            lastTimestampMs = timestampMs;
            lastCounter = counter;
        }

        long msb = ((timestampMs & 0xFFFF_FFFF_FFFFL) << 16)
                | VERSION_7_BITS
                | (counter & COUNTER_MASK);
        long lsb = VARIANT_2_BITS | randB;
        return new UUID(msb, lsb);
    }

    /**
     * Extracts the embedded millisecond timestamp from a UUIDv7.
     */
    public static Instant extractTimestamp(UUID uuid) {
        if (uuid == null) {
            throw new IllegalArgumentException("uuid must not be null");
        }
        if (uuid.version() != 7) {
            throw new IllegalArgumentException("Expected UUID version 7, got version " + uuid.version());
        }
        long epochMs = uuid.getMostSignificantBits() >>> 16;
        return Instant.ofEpochMilli(epochMs);
    }

    /**
     * Unsigned lexicographical comparison matching PostgreSQL {@code uuid} B-Tree sort order.
     */
    public static int compareUnsigned(UUID a, UUID b) {
        int hi = Long.compareUnsigned(a.getMostSignificantBits(), b.getMostSignificantBits());
        if (hi != 0) {
            return hi;
        }
        return Long.compareUnsigned(a.getLeastSignificantBits(), b.getLeastSignificantBits());
    }
}
