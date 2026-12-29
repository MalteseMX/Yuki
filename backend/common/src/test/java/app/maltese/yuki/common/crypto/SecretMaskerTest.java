package app.maltese.yuki.common.crypto;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SecretMaskerTest {

    @Test
    void masksLongKeysShortKeysAndBlankInputs() {
        assertThat(SecretMasker.maskApiKey("sk-1234567890abcdef")).isEqualTo("sk-1…cdef");
        assertThat(SecretMasker.maskApiKey("tvly-dev-abcdef1234")).isEqualTo("tvly…1234");
        assertThat(SecretMasker.maskApiKey("short")).isEqualTo("****");
        assertThat(SecretMasker.maskApiKey("")).isEmpty();
        assertThat(SecretMasker.maskApiKey(null)).isEmpty();
    }
}
