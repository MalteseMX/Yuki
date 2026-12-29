package app.maltese.yuki.api.config;

import app.maltese.yuki.api.auth.AuthInterceptor;
import app.maltese.yuki.api.auth.AuthPrincipalArgumentResolver;
import app.maltese.yuki.api.auth.AuthService;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

@Configuration
public class ApiWebMvcConfig implements WebMvcConfigurer {

    private final AuthService authService;

    public ApiWebMvcConfig(AuthService authService) {
        this.authService = authService;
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
}
