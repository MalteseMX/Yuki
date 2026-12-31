package app.maltese.yuki.api.config;

import app.maltese.yuki.api.auth.AuthInterceptor;
import app.maltese.yuki.api.auth.AuthPrincipalArgumentResolver;
import app.maltese.yuki.api.auth.AuthService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.ArrayList;
import java.util.List;

@Configuration
public class ApiWebMvcConfig implements WebMvcConfigurer {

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

    private final AuthService authService;
    private final String appEnv;
    private final String corsAllowedOrigins;

    public ApiWebMvcConfig(
            AuthService authService,
            @Value("${yuki.env:development}") String appEnv,
            @Value("${yuki.cors.allowed-origins:}") String corsAllowedOrigins) {
        this.authService = authService;
        this.appEnv = appEnv == null ? "development" : appEnv.trim();
        this.corsAllowedOrigins = corsAllowedOrigins == null ? "" : corsAllowedOrigins.trim();
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new AuthInterceptor(authService))
                .addPathPatterns("/api/v1/**");
    }

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new AuthPrincipalArgumentResolver(authService));
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        String[] patterns = resolveAllowedOriginPatterns();
        if (patterns.length == 0) {
            return;
        }
        String[] methods = {"GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"};
        for (String path : new String[] {"/api/v1/**", "/healthz"}) {
            registry.addMapping(path)
                    .allowedOriginPatterns(patterns)
                    .allowedMethods(methods)
                    .allowedHeaders("*")
                    .maxAge(3600);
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
        if ("development".equalsIgnoreCase(appEnv)
                || "dev".equalsIgnoreCase(appEnv)
                || "local".equalsIgnoreCase(appEnv)
                || "test".equalsIgnoreCase(appEnv)) {
            patterns.addAll(DEV_DEFAULT_ORIGIN_PATTERNS);
            patterns.addAll(DESKTOP_ORIGIN_PATTERNS);
            return patterns.toArray(String[]::new);
        }
        return DESKTOP_ORIGIN_PATTERNS.toArray(String[]::new);
    }
}
