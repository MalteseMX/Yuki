package app.maltese.yuki.api.auth;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.llm.RateLimitPort;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthRateLimiterTest {

    @Test
    void rejectsLoginWhenRateLimiterDeniesRequest() {
        RateLimitPort limiter = mock(RateLimitPort.class);
        when(limiter.tryAcquire(anyString(), anyString(), anyInt(), anyLong(), anyLong()))
                .thenReturn(new RateLimitPort.LimitDecision(false, 0L, 0L, 60_000L));

        AuthRateLimiter authLimiter = new AuthRateLimiter(limiter, null, RedisKeys.of("test"));

        assertThatThrownBy(() -> authLimiter.checkUserLogin("203.0.113.10", "user@example.com"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).code())
                .isEqualTo(ErrorCode.RATE_LIMITED);
    }

    @Test
    void locksAdminMfaTokenAfterFiveAttemptsAndPreventsReplayOnceConsumed() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);

        Map<String, Long> counters = new HashMap<>();
        Map<String, String> values = new HashMap<>();
        when(redis.hasKey(anyString())).thenAnswer(inv -> values.containsKey(inv.getArgument(0)));
        when(ops.increment(anyString())).thenAnswer(inv -> counters.merge(inv.getArgument(0), 1L, Long::sum));
        org.mockito.Mockito.doAnswer(inv -> {
            values.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(ops).set(anyString(), anyString(), any(Duration.class));

        AuthRateLimiter authLimiter = new AuthRateLimiter(null, redis, RedisKeys.of("test"));

        // First 5 attempts allowed
        for (int i = 0; i < 5; i++) {
            assertThatCode(() -> authLimiter.checkAdminMfaAttempt("198.51.100.5", "tok-1"))
                    .doesNotThrowAnyException();
        }
        // 6th attempt rejected with RATE_LIMITED
        assertThatThrownBy(() -> authLimiter.checkAdminMfaAttempt("198.51.100.5", "tok-1"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).code())
                .isEqualTo(ErrorCode.RATE_LIMITED);

        // Consuming a fresh token prevents replay
        assertThatCode(() -> authLimiter.checkAdminMfaAttempt("198.51.100.5", "tok-2"))
                .doesNotThrowAnyException();
        authLimiter.markAdminMfaConsumed("tok-2");
        assertThatThrownBy(() -> authLimiter.checkAdminMfaAttempt("198.51.100.5", "tok-2"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).code())
                .isEqualTo(ErrorCode.UNAUTHORIZED);
    }
}
