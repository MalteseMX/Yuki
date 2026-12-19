package app.maltese.yuki.browsergateway;

import app.maltese.yuki.common.redis.RedisKeys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;

@Configuration
@EnableWebSocket
public class BrowserGatewayConfig {

    @Bean
    public Clock browserGatewayClock() {
        return Clock.systemUTC();
    }

    @Bean
    public RedisKeys browserGatewayRedisKeys(@Value("${yuki.env:development}") String env) {
        return RedisKeys.of(env);
    }

    @Bean
    public BrowserSessionRegistry browserSessionRegistry() {
        return new BrowserSessionRegistry();
    }

    @Bean
    public HttpClient browserUpstreamHttpClient() {
        return HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Bean
    @ConditionalOnMissingBean(BrowserTicketLookup.class)
    public BrowserTicketLookup browserTicketLookup(
            StringRedisTemplate redis,
            RedisKeys keys,
            Clock clock) {
        return new RedisBrowserTicketLookup(redis, keys, clock);
    }

    @Bean
    public BrowserEvictSubscriber browserEvictSubscriber(
            BrowserSessionRegistry registry,
            ObjectMapper objectMapper) {
        return new BrowserEvictSubscriber(registry, objectMapper);
    }

    @Bean
    @ConditionalOnProperty(name = "yuki.browser-gateway.redis-evict.enabled", havingValue = "true", matchIfMissing = true)
    public RedisMessageListenerContainer browserEvictListenerContainer(
            RedisConnectionFactory connectionFactory,
            RedisKeys keys,
            BrowserEvictSubscriber subscriber) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(subscriber, ChannelTopic.of(keys.browserEvictChannel()));
        return container;
    }

    @Bean
    public ServletServerContainerFactoryBean browserWebSocketContainer() {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        container.setMaxBinaryMessageBufferSize(4 * 1024 * 1024);
        container.setMaxTextMessageBufferSize(512 * 1024);
        container.setMaxSessionIdleTimeout(600_000L);
        return container;
    }

    @Bean
    public WebSocketConfigurer browserWebSocketConfigurer(
            BrowserTicketLookup ticketLookup,
            BrowserSessionRegistry registry,
            HttpClient httpClient) {
        BrowserRelayWebSocketHandler rfbHandler = new BrowserRelayWebSocketHandler(
                BrowserRelayWebSocketHandler.Mode.RFB, ticketLookup, registry, httpClient);
        BrowserRelayWebSocketHandler controlHandler = new BrowserRelayWebSocketHandler(
                BrowserRelayWebSocketHandler.Mode.CONTROL, ticketLookup, registry, httpClient);
        return (WebSocketHandlerRegistry handlers) -> {
            handlers.addHandler(rfbHandler, "/ws/rfb").setAllowedOriginPatterns("*");
            handlers.addHandler(controlHandler, "/ws/control").setAllowedOriginPatterns("*");
        };
    }
}
