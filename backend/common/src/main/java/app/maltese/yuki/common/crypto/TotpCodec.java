package app.maltese.yuki.common.crypto;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Zero-dependency RFC 6238 / RFC 4226 TOTP authenticator codec (HMAC-SHA1, 6 digits, 30s period)
 * plus API key display masking and recovery-code generation.
 */
public final class TotpCodec {

    private static final String BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final String RECOVERY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int PERIOD_SECONDS = 30;
    private static final int CODE_DIGITS = 6;
    private static final int CODE_MODULO = 1_000_000;
    private static final SecureRandom RNG = new SecureRandom();

    private TotpCodec() {
    }

    public static String generateSecretBase32() {
        byte[] bytes = new byte[20];
        RNG.nextBytes(bytes);
        return encodeBase32(bytes);
    }

    public static String buildOtpAuthUri(String issuer, String accountName, String secretBase32) {
        String safeIssuer = (issuer == null || issuer.isBlank()) ? "Yuki" : issuer.trim();
        String safeAccount = (accountName == null || accountName.isBlank()) ? "admin" : accountName.trim();
        String label = urlEncode(safeIssuer) + ":" + urlEncode(safeAccount);
        return "otpauth://totp/" + label
                + "?secret=" + urlEncode(secretBase32)
                + "&issuer=" + urlEncode(safeIssuer)
                + "&algorithm=SHA1&digits=6&period=30";
    }

    public static boolean verifyCode(String secretBase32, String code, Instant now) {
        if (secretBase32 == null || secretBase32.isBlank() || code == null) {
            return false;
        }
        String normalized = code.replaceAll("[\\s-]", "");
        if (normalized.length() != CODE_DIGITS) {
            return false;
        }
        for (int i = 0; i < normalized.length(); i++) {
            if (!Character.isDigit(normalized.charAt(i))) {
                return false;
            }
        }
        long step = (now == null ? Instant.now() : now).getEpochSecond() / PERIOD_SECONDS;
        byte[] expectedBytes = normalized.getBytes(StandardCharsets.UTF_8);
        for (long delta = -1; delta <= 1; delta++) {
            String candidate = generateCode(secretBase32, step + delta);
            if (MessageDigest.isEqual(candidate.getBytes(StandardCharsets.UTF_8), expectedBytes)) {
                return true;
            }
        }
        return false;
    }

    public static String generateCode(String secretBase32, long timeStep) {
        byte[] key = decodeBase32(secretBase32);
        byte[] msg = ByteBuffer.allocate(8).putLong(timeStep).array();
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            byte[] hash = mac.doFinal(msg);
            int offset = hash[hash.length - 1] & 0x0F;
            int binary = ((hash[offset] & 0x7F) << 24)
                    | ((hash[offset + 1] & 0xFF) << 16)
                    | ((hash[offset + 2] & 0xFF) << 8)
                    | (hash[offset + 3] & 0xFF);
            int otp = binary % CODE_MODULO;
            return String.format(Locale.ROOT, "%06d", otp);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HMAC-SHA1 unavailable", ex);
        }
    }

    public static List<String> generateRecoveryCodes(int count) {
        int n = Math.max(1, Math.min(count, 16));
        List<String> codes = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            StringBuilder sb = new StringBuilder(9);
            for (int j = 0; j < 8; j++) {
                if (j == 4) {
                    sb.append('-');
                }
                sb.append(RECOVERY_ALPHABET.charAt(RNG.nextInt(RECOVERY_ALPHABET.length())));
            }
            codes.add(sb.toString());
        }
        return List.copyOf(codes);
    }

    public static String normalizeRecoveryCode(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    public static String maskApiKey(String rawKey) {
        if (rawKey == null) {
            return "";
        }
        String trimmed = rawKey.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        if (trimmed.length() <= 8) {
            return "****";
        }
        return trimmed.substring(0, 4) + "…" + trimmed.substring(trimmed.length() - 4);
    }

    static String encodeBase32(byte[] data) {
        StringBuilder out = new StringBuilder((data.length * 8 + 4) / 5);
        int buffer = 0;
        int bitsLeft = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xFF);
            bitsLeft += 8;
            while (bitsLeft >= 5) {
                int index = (buffer >> (bitsLeft - 5)) & 0x1F;
                bitsLeft -= 5;
                out.append(BASE32_ALPHABET.charAt(index));
            }
        }
        if (bitsLeft > 0) {
            int index = (buffer << (5 - bitsLeft)) & 0x1F;
            out.append(BASE32_ALPHABET.charAt(index));
        }
        return out.toString();
    }

    static byte[] decodeBase32(String input) {
        String cleaned = input.trim().toUpperCase(Locale.ROOT).replaceAll("[=\\s-]", "");
        byte[] out = new byte[(cleaned.length() * 5) / 8];
        int buffer = 0;
        int bitsLeft = 0;
        int pos = 0;
        for (int i = 0; i < cleaned.length(); i++) {
            int val = BASE32_ALPHABET.indexOf(cleaned.charAt(i));
            if (val < 0) {
                throw new IllegalArgumentException("Invalid Base32 character: " + cleaned.charAt(i));
            }
            buffer = (buffer << 5) | val;
            bitsLeft += 5;
            if (bitsLeft >= 8) {
                out[pos++] = (byte) ((buffer >> (bitsLeft - 8)) & 0xFF);
                bitsLeft -= 8;
            }
        }
        return out;
    }

    private static String urlEncode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
