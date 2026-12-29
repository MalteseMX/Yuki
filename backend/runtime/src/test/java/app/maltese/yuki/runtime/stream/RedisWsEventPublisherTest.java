package app.maltese.yuki.runtime.stream;

import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.agent.WsEventType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class RedisWsEventPublisherTest {

    @Test
    void publishesCamelCaseWsEnvelopeToUserPubSubChannel() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisKeys keys = RedisKeys.of("test");
        ObjectMapper mapper = new ObjectMapper();
        Clock fixed = Clock.fixed(Instant.parse("2026-12-15T12:00:00Z"), ZoneOffset.UTC);

        RedisWsEventPublisher publisher = new RedisWsEventPublisher(redis, keys, mapper, fixed);
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();

        publisher.publishToUser(userId, assistantId, WsEventType.ASSISTANT_STATUS,
                "{\"assistantId\":\"" + assistantId + "\",\"status\":\"typing\"}");

        ArgumentCaptor<String> frameCaptor = ArgumentCaptor.forClass(String.class);
        verify(redis).convertAndSend(eq(keys.wsUserChannel(userId)), frameCaptor.capture());

        JsonNode envelope = mapper.readTree(frameCaptor.getValue());
        assertThat(envelope.get("id").asString()).isNotBlank();
        assertThat(envelope.get("type").asString()).isEqualTo("assistant.status");
        assertThat(envelope.get("ts").asString()).isEqualTo("2026-12-15T12:00:00Z");
        assertThat(envelope.get("assistantId").asString()).isEqualTo(assistantId.toString());
        assertThat(envelope.get("data").get("status").asString()).isEqualTo("typing");
    }
}
