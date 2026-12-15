package app.maltese.yuki.desktopgateway;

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
public class DesktopGatewayConfig {

    @Bean
    public Clock desktopGatewayClock() {
        return Clock.systemUTC();
    }

    @Bean
    public RedisKeys desktopGatewayRedisKeys(@Value("${yuki.env:development}") String env) {
        return RedisKeys.of(env);
    }

    @Bean
    public DesktopSessionRegistry desktopSessionRegistry() {
        return new DesktopSessionRegistry();
    }

    @Bean
    public HttpClient desktopUpstreamHttpClient() {
        return HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Bean
    @ConditionalOnMissingBean(DesktopTicketLookup.class)
    public DesktopTicketLookup desktopTicketLookup(
            StringRedisTemplate redis,
            RedisKeys keys,
            Clock clock) {
        return new RedisDesktopTicketLookup(redis, keys, clock);
    }

    @Bean
    public DesktopEvictSubscriber desktopEvictSubscriber(
            DesktopSessionRegistry registry,
            ObjectMapper objectMapper) {
        return new DesktopEvictSubscriber(registry, objectMapper);
    }

    @Bean
    @ConditionalOnProperty(name = "yuki.desktop-gateway.redis-evict.enabled", havingValue = "true", matchIfMissing = true)
    public RedisMessageListenerContainer desktopEvictListenerContainer(
            RedisConnectionFactory connectionFactory,
            RedisKeys keys,
            DesktopEvictSubscriber subscriber) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(subscriber, ChannelTopic.of(keys.desktopEvictChannel()));
        return container;
    }

    @Bean
    public ServletServerContainerFactoryBean desktopWebSocketContainer() {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        container.setMaxBinaryMessageBufferSize(4 * 1024 * 1024);
        container.setMaxTextMessageBufferSize(512 * 1024);
        container.setMaxSessionIdleTimeout(600_000L);
        return container;
    }

    @Bean
    public WebSocketConfigurer desktopWebSocketConfigurer(
            DesktopTicketLookup ticketLookup,
            DesktopSessionRegistry registry,
            HttpClient httpClient) {
        DesktopRelayWebSocketHandler rfbHandler = new DesktopRelayWebSocketHandler(
                DesktopRelayWebSocketHandler.Mode.RFB, ticketLookup, registry, httpClient);
        DesktopRelayWebSocketHandler controlHandler = new DesktopRelayWebSocketHandler(
                DesktopRelayWebSocketHandler.Mode.CONTROL, ticketLookup, registry, httpClient);
        return (WebSocketHandlerRegistry handlers) -> {
            handlers.addHandler(rfbHandler, "/ws/rfb").setAllowedOriginPatterns("*");
            handlers.addHandler(controlHandler, "/ws/control").setAllowedOriginPatterns("*");
        };
    }
}
