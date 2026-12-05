package app.maltese.yuki.common.crypto;

/**
 * Versioned encrypted secret payload stored in PostgreSQL.
 */
public record EncryptedSecret(String ciphertext, String keyVersion) {

    public EncryptedSecret {
        if (ciphertext == null || ciphertext.isBlank()) {
            throw new IllegalArgumentException("ciphertext must not be blank");
        }
        if (keyVersion == null || keyVersion.isBlank()) {
            throw new IllegalArgumentException("keyVersion must not be blank");
        }
    }
}
