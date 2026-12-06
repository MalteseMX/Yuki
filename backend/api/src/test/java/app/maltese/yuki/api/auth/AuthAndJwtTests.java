package app.maltese.yuki.api.auth;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthAndJwtTests {

    @Test
    void passwordHasherHashesWithRandomSaltAndVerifies() {
        PasswordHasher hasher = new PasswordHasher();
        String h1 = hasher.hash("super-secret-pass");
        String h2 = hasher.hash("super-secret-pass");
        assertThat(h1).isNotEqualTo(h2);
        assertThat(hasher.verify("super-secret-pass", h1)).isTrue();
        assertThat(hasher.verify("wrong-password", h1)).isFalse();
    }

    @Test
    void jwtServiceSignsVerifiesAndRejectsTamperedOrExpiredTokens() {
        Instant fixed = Instant.parse("2026-12-14T12:00:00Z");
        Clock clock = Clock.fixed(fixed, ZoneOffset.UTC);
        String secret = "0123456789abcdef0123456789abcdef0123456789abcdef";
        JwtService jwt = new JwtService(secret, Duration.ofMinutes(10), Duration.ofDays(7), new ObjectMapper(), clock);

        UUID uid = UUID.randomUUID();
        UUID sid = UUID.randomUUID();
        String token = jwt.issueAccessToken(new AuthPrincipal(uid, sid, "alice@example.com", false, "user"));

        AuthPrincipal decoded = jwt.verifyAccessToken(token);
        assertThat(decoded.subjectId()).isEqualTo(uid);
        assertThat(decoded.sessionId()).isEqualTo(sid);
        assertThat(decoded.email()).isEqualTo("alice@example.com");
        assertThat(decoded.admin()).isFalse();

        assertThatThrownBy(() -> jwt.verifyAccessToken(token + "tamper"))
                .isInstanceOf(ApiException.class)
                .matches(e -> ((ApiException) e).code() == ErrorCode.UNAUTHORIZED);

        JwtService laterJwt = new JwtService(
                secret, Duration.ofMinutes(10), Duration.ofDays(7), new ObjectMapper(),
                Clock.fixed(fixed.plusSeconds(601), ZoneOffset.UTC));
        assertThatThrownBy(() -> laterJwt.verifyAccessToken(token))
                .isInstanceOf(ApiException.class)
                .matches(e -> ((ApiException) e).code() == ErrorCode.UNAUTHORIZED);
    }
}
