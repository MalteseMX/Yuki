package app.maltese.yuki.common.crypto;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * AES-256-GCM encryption for provider keys, channel bot tokens, and MCP secrets.
 */
public final class CredentialCipher {

    private static final int KEY_LENGTH = 32;
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKey key;
    private final String keyVersion;

    public CredentialCipher(byte[] keyBytes, String keyVersion) {
        if (keyBytes == null || keyBytes.length != KEY_LENGTH) {
            throw new IllegalArgumentException("credential key must be 32 bytes");
        }
        if (keyVersion == null || keyVersion.isBlank()) {
            throw new IllegalArgumentException("keyVersion must not be blank");
        }
        this.key = new SecretKeySpec(keyBytes, "AES");
        this.keyVersion = keyVersion;
    }

    public static CredentialCipher fromBase64(String base64Key, String keyVersion) {
        if (base64Key == null || base64Key.isBlank()) {
            throw new IllegalArgumentException("base64Key must not be blank");
        }
        return new CredentialCipher(Base64.getDecoder().decode(base64Key.trim()), keyVersion);
    }

    public String keyVersion() {
        return keyVersion;
    }

    public EncryptedSecret encrypt(String plaintext) {
        if (plaintext == null || plaintext.isEmpty()) {
            throw new IllegalArgumentException("credential must not be empty");
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

            byte[] payload = new byte[IV_LENGTH + encrypted.length];
            System.arraycopy(iv, 0, payload, 0, IV_LENGTH);
            System.arraycopy(encrypted, 0, payload, IV_LENGTH, encrypted.length);
            return new EncryptedSecret(Base64.getEncoder().encodeToString(payload), keyVersion);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("could not encrypt credential", e);
        }
    }

    public String decrypt(EncryptedSecret secret) {
        if (secret == null) {
            throw new IllegalArgumentException("secret must not be null");
        }
        if (!keyVersion.equals(secret.keyVersion())) {
            throw new IllegalArgumentException("credential key version does not match");
        }
        try {
            byte[] payload = Base64.getDecoder().decode(secret.ciphertext());
            if (payload.length <= IV_LENGTH) {
                throw new IllegalArgumentException("credential ciphertext is invalid");
            }
            byte[] iv = new byte[IV_LENGTH];
            byte[] encrypted = new byte[payload.length - IV_LENGTH];
            System.arraycopy(payload, 0, iv, 0, IV_LENGTH);
            System.arraycopy(payload, IV_LENGTH, encrypted, 0, encrypted.length);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("could not decrypt credential", e);
        }
    }
}
