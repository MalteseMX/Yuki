package app.maltese.yuki.common.crypto;

import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CredentialCipherTest {

    @Test
    void encryptsWithRandomNonceAndDecryptsPlaintext() {
        CredentialCipher cipher = testCipher();

        EncryptedSecret first = cipher.encrypt("sk-secret-token");
        EncryptedSecret second = cipher.encrypt("sk-secret-token");

        assertThat(first.ciphertext()).isNotEqualTo(second.ciphertext());
        assertThat(cipher.decrypt(first)).isEqualTo("sk-secret-token");
        assertThat(cipher.decrypt(second)).isEqualTo("sk-secret-token");
    }

    @Test
    void rejectsMismatchedKeyVersionOrTamperedCiphertext() {
        CredentialCipher cipher = testCipher();
        EncryptedSecret encrypted = cipher.encrypt("sk-secret-token");

        assertThatThrownBy(() -> cipher.decrypt(new EncryptedSecret(encrypted.ciphertext(), "v2")))
                .isInstanceOf(IllegalArgumentException.class);

        byte[] tampered = Base64.getDecoder().decode(encrypted.ciphertext());
        tampered[tampered.length - 1] ^= 0x01;
        EncryptedSecret corrupted = new EncryptedSecret(Base64.getEncoder().encodeToString(tampered), "v1");
        assertThatThrownBy(() -> cipher.decrypt(corrupted))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static CredentialCipher testCipher() {
        byte[] rawKey = new byte[32];
        for (int i = 0; i < rawKey.length; i++) {
            rawKey[i] = (byte) (i + 1);
        }
        return CredentialCipher.fromBase64(Base64.getEncoder().encodeToString(rawKey), "v1");
    }
}
