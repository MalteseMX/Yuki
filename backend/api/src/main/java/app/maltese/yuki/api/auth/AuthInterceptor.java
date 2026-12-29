package app.maltese.yuki.api.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Central Spring MVC authentication & RBAC interceptor.
 *
 * <p>Resolves {@link RequireAuth} on handler methods (falling back to controller class) and enforces
 * fail-closed admin protection for any unannotated {@code /api/v1/admin/**} endpoint (GET -> {@link AccessLevel#ADMIN_READ},
 * mutating methods -> {@link AccessLevel#ADMIN_WRITE}).
 */
public final class AuthInterceptor implements HandlerInterceptor {

    public static final String PRINCIPAL_ATTR = AuthPrincipal.class.getName();

    private final AuthService authService;

    public AuthInterceptor(AuthService authService) {
        this.authService = authService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method)) {
            return true;
        }
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }

        AccessLevel required = resolveRequiredLevel(method, request);
        if (required == null || required == AccessLevel.PUBLIC) {
            return true;
        }

        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        AuthPrincipal principal = switch (required) {
            case USER -> authService.authenticateBearer(authHeader);
            case ADMIN_READ -> authService.requireAdmin(authHeader);
            case ADMIN_WRITE -> authService.requireAdminWrite(authHeader);
            case SUPER_ADMIN -> authService.requireSuperAdmin(authHeader);
            case PUBLIC -> null;
        };
        if (principal != null) {
            request.setAttribute(PRINCIPAL_ATTR, principal);
        }
        return true;
    }

    private static AccessLevel resolveRequiredLevel(HandlerMethod method, HttpServletRequest request) {
        RequireAuth methodAnn = AnnotatedElementUtils.findMergedAnnotation(method.getMethod(), RequireAuth.class);
        if (methodAnn != null) {
            return methodAnn.value();
        }
        RequireAuth typeAnn = AnnotatedElementUtils.findMergedAnnotation(method.getBeanType(), RequireAuth.class);
        if (typeAnn != null) {
            return typeAnn.value();
        }
        String uri = request.getRequestURI();
        if (uri != null && uri.startsWith("/api/v1/admin/")) {
            return "GET".equalsIgnoreCase(request.getMethod())
                    ? AccessLevel.ADMIN_READ
                    : AccessLevel.ADMIN_WRITE;
        }
        return null;
    }
}
