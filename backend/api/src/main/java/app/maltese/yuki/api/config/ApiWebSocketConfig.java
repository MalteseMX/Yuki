package app.maltese.yuki.api.config;

import app.maltese.yuki.api.assistant.AssistantService;
import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.api.ws.UserWsHub;
import app.maltese.yuki.api.ws.YukiWebSocketHandler;
import app.maltese.yuki.common.redis.RedisKeys;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

@Configuration
public class ApiWebSocketConfig {

    @Bean
    public UserWsHub userWsHub(RedisKeys keys, RedisMessageListenerContainer yukiRedisListenerContainer) {
        return new UserWsHub(keys, yukiRedisListenerContainer);
    }

    @Bean
    public YukiWebSocketHandler yukiWebSocketHandler(
            AuthService authService,
            AssistantService assistantService,
            UserWsHub hub,
            ObjectMapper mapper,
            Clock clock) {
        return new YukiWebSocketHandler(authService, assistantService, hub, mapper, clock);
    }
}
