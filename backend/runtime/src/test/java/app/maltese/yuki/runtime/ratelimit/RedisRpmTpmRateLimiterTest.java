package app.maltese.yuki.runtime.ratelimit;

import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.llm.RateLimitPort;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisRpmTpmRateLimiterTest {

    @Test
    @SuppressWarnings("unchecked")
    void parsesAllowedAndRejectedLuaScriptDecisionsAndReconcilesDelta() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisRpmTpmRateLimiter limiter = new RedisRpmTpmRateLimiter(redis, RedisKeys.of("test"));

        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any(), any()))
                .thenReturn(List.of(1L, 59L, 95_000L, 0L))
                .thenReturn(List.of(0L, 0L, 95_000L, 12_500L));

        RateLimitPort.LimitDecision ok = limiter.tryAcquire("provider", "p1", 60, 100_000L, 5_000L);
        assertThat(ok.allowed()).isTrue();
        assertThat(ok.remainingRpm()).isEqualTo(59L);
        assertThat(ok.remainingTpm()).isEqualTo(95_000L);

        RateLimitPort.LimitDecision denied = limiter.tryAcquire("provider", "p1", 60, 100_000L, 5_000L);
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.retryAfterMs()).isEqualTo(12_500L);

        limiter.reconcileTokens("provider", "p1", -2_000L);
        verify(redis).execute(any(RedisScript.class), anyList(), any());
    }

    @Test
    void bypassesRedisWhenLimitsDisabled() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisRpmTpmRateLimiter limiter = new RedisRpmTpmRateLimiter(redis, RedisKeys.of("test"));

        RateLimitPort.LimitDecision decision = limiter.tryAcquire("provider", "p1", 0, 0L, 1000L);
        assertThat(decision.allowed()).isTrue();
    }
}
