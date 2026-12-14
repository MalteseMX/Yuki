package app.maltese.yuki.common.crypto;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TotpCodecTest {

    @Test
    void generatesAndVerifiesCodesAcrossTimeWindow() {
        String secret = TotpCodec.generateSecretBase32();
        assertThat(secret).hasSize(32);

        Instant now = Instant.ofEpochSecond(1_700_000_000L);
        long step = now.getEpochSecond() / 30L;
        String code = TotpCodec.generateCode(secret, step);
        assertThat(code).matches("\\d{6}");
        assertThat(TotpCodec.verifyCode(secret, code, now)).isTrue();
        assertThat(TotpCodec.verifyCode(secret, code, now.plusSeconds(30))).isTrue();
        assertThat(TotpCodec.verifyCode(secret, code, now.minusSeconds(30))).isTrue();
        assertThat(TotpCodec.verifyCode(secret, code, now.plusSeconds(120))).isFalse();
        assertThat(TotpCodec.verifyCode(secret, "000000", now.plusSeconds(900))).isFalse();
    }

    @Test
    void buildsOtpAuthUriRecoveryCodesAndKeyHint() {
        String uri = TotpCodec.buildOtpAuthUri("Yuki Admin", "admin@example.com", "JBSWY3DPEHPK3PXP");
        assertThat(uri).startsWith("otpauth://totp/Yuki%20Admin:admin%40example.com?secret=JBSWY3DPEHPK3PXP");

        List<String> codes = TotpCodec.generateRecoveryCodes(8);
        assertThat(codes).hasSize(8);
        assertThat(codes).allMatch(c -> c.matches("[A-Z2-9]{4}-[A-Z2-9]{4}"));

        assertThat(TotpCodec.maskApiKey("sk-1234567890abcdef")).isEqualTo("sk-1…cdef");
        assertThat(TotpCodec.maskApiKey("tvly-dev-abcdef1234")).isEqualTo("tvly…1234");
        assertThat(TotpCodec.maskApiKey("")).isEmpty();
    }
}
