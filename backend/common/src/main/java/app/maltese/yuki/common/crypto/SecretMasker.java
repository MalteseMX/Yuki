package app.maltese.yuki.common.crypto;

/**
 * Display masking helpers for sensitive API keys and credentials.
 */
public final class SecretMasker {

    private SecretMasker() {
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
}
