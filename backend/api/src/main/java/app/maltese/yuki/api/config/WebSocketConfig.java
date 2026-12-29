package app.maltese.yuki.api.config;

import app.maltese.yuki.api.ws.YukiWebSocketHandler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

import java.util.ArrayList;
import java.util.List;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private static final List<String> DEV_DEFAULT_ORIGIN_PATTERNS = List.of(
            "http://localhost:*",
            "http://127.0.0.1:*",
            "http://192.168.*:*",
            "http://10.*:*",
            "http://172.*:*");

    private static final List<String> DESKTOP_ORIGIN_PATTERNS = List.of(
            "tauri://localhost",
            "http://tauri.localhost",
            "https://tauri.localhost");

    private final YukiWebSocketHandler handler;
    private final String appEnv;
    private final String corsAllowedOrigins;

    public WebSocketConfig(
            YukiWebSocketHandler handler,
            @Value("${yuki.env:development}") String appEnv,
            @Value("${yuki.cors.allowed-origins:}") String corsAllowedOrigins) {
        this.handler = handler;
        this.appEnv = appEnv == null ? "development" : appEnv.trim();
        this.corsAllowedOrigins = corsAllowedOrigins == null ? "" : corsAllowedOrigins.trim();
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        var registration = registry.addHandler(handler, "/api/v1/ws");
        String[] patterns = resolveAllowedOriginPatterns();
        if (patterns.length > 0) {
            registration.setAllowedOriginPatterns(patterns);
        }
    }

    String[] resolveAllowedOriginPatterns() {
        List<String> patterns = new ArrayList<>();
        if (!corsAllowedOrigins.isEmpty()) {
            for (String raw : corsAllowedOrigins.split(",")) {
                String trimmed = raw.trim();
                if (!trimmed.isEmpty()) {
                    patterns.add(trimmed);
                }
            }
            patterns.addAll(DESKTOP_ORIGIN_PATTERNS);
            return patterns.toArray(String[]::new);
        }
        if ("development".equalsIgnoreCase(appEnv) || "dev".equalsIgnoreCase(appEnv)
                || "local".equalsIgnoreCase(appEnv) || "test".equalsIgnoreCase(appEnv)) {
            patterns.addAll(DEV_DEFAULT_ORIGIN_PATTERNS);
            patterns.addAll(DESKTOP_ORIGIN_PATTERNS);
            return patterns.toArray(String[]::new);
        }
        return DESKTOP_ORIGIN_PATTERNS.toArray(String[]::new);
    }
}
