package app.maltese.yuki.common.crypto;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/**
 * Deterministic RFC 4122 UUIDv5 (SHA-1) generator for idempotent PTC tool call reservations.
 */
public final class DeterministicUuid {

    private DeterministicUuid() {
    }

    public static UUID uuidV5(UUID namespace, String name) {
        if (namespace == null) {
            throw new IllegalArgumentException("namespace must not be null");
        }
        if (name == null) {
            throw new IllegalArgumentException("name must not be null");
        }
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            ByteBuffer nsBuf = ByteBuffer.allocate(16);
            nsBuf.putLong(namespace.getMostSignificantBits());
            nsBuf.putLong(namespace.getLeastSignificantBits());
            sha1.update(nsBuf.array());
            sha1.update(name.getBytes(StandardCharsets.UTF_8));
            byte[] hash = sha1.digest();

            hash[6] = (byte) ((hash[6] & 0x0F) | 0x50); // version 5
            hash[8] = (byte) ((hash[8] & 0x3F) | 0x80); // IETF variant

            ByteBuffer out = ByteBuffer.wrap(hash, 0, 16);
            return new UUID(out.getLong(), out.getLong());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 algorithm unavailable", e);
        }
    }
}
