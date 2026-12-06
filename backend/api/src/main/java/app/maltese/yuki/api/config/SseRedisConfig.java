package app.maltese.yuki.api.config;

import app.maltese.yuki.api.stream.RedisStreamReader;
import app.maltese.yuki.api.stream.SseStreamHub;
import app.maltese.yuki.common.redis.RedisKeys;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.nio.charset.StandardCharsets;

/**
 * Configures the single node-level Redis Pub/Sub listener container that wakes up
 * virtual-thread SSE subscribers whenever new frames are appended to Redis Streams.
 */
@Configuration
public class SseRedisConfig {

    @Bean
    public RedisStreamReader redisStreamReader(StringRedisTemplate redis) {
        return new RedisStreamReader(redis);
    }

    @Bean
    public SseStreamHub sseStreamHub(RedisStreamReader reader, RedisKeys keys) {
        return new SseStreamHub(reader, keys);
    }

    @Bean
    public RedisMessageListenerContainer sseWakeupListenerContainer(
            RedisConnectionFactory connectionFactory,
            RedisKeys keys,
            SseStreamHub hub) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);

        MessageListener runListener = (message, pattern) ->
                hub.onRunWakeup(new String(message.getBody(), StandardCharsets.UTF_8));
        MessageListener userListener = (message, pattern) ->
                hub.onUserWakeup(new String(message.getBody(), StandardCharsets.UTF_8));

        container.addMessageListener(runListener, new ChannelTopic(keys.runWakeupChannel()));
        container.addMessageListener(userListener, new ChannelTopic(keys.userWakeupChannel()));
        return container;
    }
}
