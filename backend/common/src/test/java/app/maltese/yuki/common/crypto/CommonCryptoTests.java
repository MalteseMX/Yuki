package app.maltese.yuki.common.crypto;

import app.maltese.yuki.common.path.PathNormalizer;
import app.maltese.yuki.common.text.TokenEstimator;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CommonCryptoTests {

    @Test
    void credentialCipherRoundTripsAndRejectsMismatchedVersionOrTampering() {
        byte[] rawKey = new byte[32];
        for (int i = 0; i < rawKey.length; i++) {
            rawKey[i] = (byte) (i + 1);
        }
        CredentialCipher cipher = CredentialCipher.fromBase64(
                Base64.getEncoder().encodeToString(rawKey), "v1");

        EncryptedSecret s1 = cipher.encrypt("sk-secret-token");
        EncryptedSecret s2 = cipher.encrypt("sk-secret-token");

        assertThat(s1.ciphertext()).isNotEqualTo(s2.ciphertext());
        assertThat(cipher.decrypt(s1)).isEqualTo("sk-secret-token");
        assertThat(cipher.decrypt(s2)).isEqualTo("sk-secret-token");

        assertThatThrownBy(() -> cipher.decrypt(new EncryptedSecret(s1.ciphertext(), "v2")))
                .isInstanceOf(IllegalArgumentException.class);

        byte[] tampered = Base64.getDecoder().decode(s1.ciphertext());
        tampered[tampered.length - 1] ^= 0x01;
        EncryptedSecret badSecret = new EncryptedSecret(
                Base64.getEncoder().encodeToString(tampered), "v1");
        assertThatThrownBy(() -> cipher.decrypt(badSecret))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void pathNormalizerNormalizesValidPathsAndBlocksTraversal() {
        assertThat(PathNormalizer.normalizeAllowRoot("")).isEmpty();
        assertThat(PathNormalizer.normalizeAllowRoot("/")).isEmpty();
        assertThat(PathNormalizer.normalizeNonRoot("/research-notes/weekly-plan.md/"))
                .isEqualTo("research-notes/weekly-plan.md");
        assertThat(PathNormalizer.parentPath("research-notes/weekly-plan.md"))
                .isEqualTo("research-notes");
        assertThat(PathNormalizer.parentPath("AGENTS.md")).isEmpty();
        assertThat(PathNormalizer.fileName("research-notes/weekly-plan.md"))
                .isEqualTo("weekly-plan.md");

        assertThatThrownBy(() -> PathNormalizer.normalizeNonRoot("/"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PathNormalizer.normalizeNonRoot("../etc/passwd"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PathNormalizer.normalizeNonRoot("a/../b"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PathNormalizer.normalizeNonRoot("a\\b"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PathNormalizer.normalizeNonRoot("a//b"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void tokenEstimatorHandlesEmptyAsciiAndCjkText() {
        assertThat(TokenEstimator.estimateText(null)).isZero();
        assertThat(TokenEstimator.estimateText("")).isZero();
        assertThat(TokenEstimator.estimateText("hello world")).isEqualTo(3);
        assertThat(TokenEstimator.estimateText("你好世界")).isEqualTo(3);
    }

    @Test
    void deterministicUuidIsStableAndVersionFive() {
        UUID ns = UUID.nameUUIDFromBytes("yuki-run".getBytes(StandardCharsets.UTF_8));
        UUID u1 = DeterministicUuid.uuidV5(ns, "step:1:call:0");
        UUID u2 = DeterministicUuid.uuidV5(ns, "step:1:call:0");
        UUID u3 = DeterministicUuid.uuidV5(ns, "step:1:call:1");

        assertThat(u1).isEqualTo(u2);
        assertThat(u1).isNotEqualTo(u3);
        assertThat(u1.version()).isEqualTo(5);
        assertThat(u1.variant()).isEqualTo(2);
    }
}
