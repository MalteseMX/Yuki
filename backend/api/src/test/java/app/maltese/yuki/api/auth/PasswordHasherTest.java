package app.maltese.yuki.api.auth;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PasswordHasherTest {

    @Test
    void hashesWithRandomSaltAndVerifiesMatchingPassword() {
        PasswordHasher hasher = new PasswordHasher();
        String firstHash = hasher.hash("super-secret-pass");
        String secondHash = hasher.hash("super-secret-pass");

        assertThat(firstHash).isNotEqualTo(secondHash);
        assertThat(hasher.verify("super-secret-pass", firstHash)).isTrue();
        assertThat(hasher.verify("wrong-password", firstHash)).isFalse();
    }
}
