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

class JwtServiceTest {

    private static final String SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final Instant ISSUED_AT = Instant.parse("2026-12-14T12:00:00Z");

    @Test
    void signsAndVerifiesAccessTokenAndRejectsTamperedOrExpiredTokens() {
        JwtService jwtService = new JwtService(
                SECRET, Duration.ofMinutes(10), Duration.ofDays(7), new ObjectMapper(),
                Clock.fixed(ISSUED_AT, ZoneOffset.UTC));

        UUID userId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        String token = jwtService.issueAccessToken(
                new AuthPrincipal(userId, sessionId, "alice@example.com", false, "user"));

        AuthPrincipal decoded = jwtService.verifyAccessToken(token);
        assertThat(decoded.subjectId()).isEqualTo(userId);
        assertThat(decoded.sessionId()).isEqualTo(sessionId);
        assertThat(decoded.email()).isEqualTo("alice@example.com");
        assertThat(decoded.admin()).isFalse();

        assertThatThrownBy(() -> jwtService.verifyAccessToken(token + "tamper"))
                .isInstanceOf(ApiException.class)
                .matches(ex -> ((ApiException) ex).code() == ErrorCode.UNAUTHORIZED);

        JwtService expiredClockService = new JwtService(
                SECRET, Duration.ofMinutes(10), Duration.ofDays(7), new ObjectMapper(),
                Clock.fixed(ISSUED_AT.plusSeconds(601), ZoneOffset.UTC));
        assertThatThrownBy(() -> expiredClockService.verifyAccessToken(token))
                .isInstanceOf(ApiException.class)
                .matches(ex -> ((ApiException) ex).code() == ErrorCode.UNAUTHORIZED);
    }
}
