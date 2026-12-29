package app.maltese.yuki.api.auth;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.api.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuthInterceptorMvcTest {

    @RestController
    @RequestMapping("/api/v1")
    static final class StubController {

        @GetMapping("/public/ping")
        @RequireAuth(AccessLevel.PUBLIC)
        Map<String, String> publicPing() {
            return Map.of("ok", "true");
        }

        @PostMapping("/admin/auth/login")
        @RequireAuth(AccessLevel.PUBLIC)
        Map<String, String> adminLogin() {
            return Map.of("login", "ok");
        }

        @GetMapping("/me/stub")
        @RequireAuth(AccessLevel.USER)
        Map<String, String> me(AuthPrincipal principal) {
            return Map.of("subjectId", principal.subjectId().toString(), "role", principal.role());
        }

        @GetMapping("/admin/items")
        @RequireAuth(AccessLevel.ADMIN_READ)
        Map<String, String> adminRead(AuthPrincipal admin) {
            return Map.of("actor", admin.role());
        }

        @PostMapping("/admin/items")
        @RequireAuth(AccessLevel.ADMIN_WRITE)
        Map<String, String> adminWrite(AuthPrincipal admin) {
            return Map.of("actor", admin.role());
        }

        @PostMapping("/admin/unannotated-write")
        Map<String, String> unannotatedAdminWrite(AuthPrincipal admin) {
            return Map.of("actor", admin.role());
        }

        @PostMapping("/admin/super-only")
        @RequireAuth(AccessLevel.SUPER_ADMIN)
        Map<String, String> superOnly(AuthPrincipal admin) {
            return Map.of("actor", admin.role());
        }
    }

    @Test
    void enforcesRbacLevelsBlocksAuditorWritesAndResolvesPrincipal() throws Exception {
        AuthService authService = mock(AuthService.class);
        AuthPrincipal user = new AuthPrincipal(UUID.randomUUID(), UUID.randomUUID(), "u@yuki.dev", false, "user");
        AuthPrincipal auditor = new AuthPrincipal(UUID.randomUUID(), UUID.randomUUID(), "aud@yuki.dev", true, "auditor");
        AuthPrincipal admin = new AuthPrincipal(UUID.randomUUID(), UUID.randomUUID(), "adm@yuki.dev", true, "admin");
        AuthPrincipal superAdmin = new AuthPrincipal(UUID.randomUUID(), UUID.randomUUID(), "sa@yuki.dev", true, "super_admin");

        when(authService.authenticateBearer("Bearer user")).thenReturn(user);
        when(authService.requireAdmin("Bearer auditor")).thenReturn(auditor);
        when(authService.requireAdminWrite("Bearer auditor"))
                .thenThrow(new ApiException(ErrorCode.FORBIDDEN, "auditor role is read-only"));
        when(authService.requireAdmin("Bearer admin")).thenReturn(admin);
        when(authService.requireAdminWrite("Bearer admin")).thenReturn(admin);
        when(authService.requireSuperAdmin("Bearer admin"))
                .thenThrow(new ApiException(ErrorCode.FORBIDDEN, "super admin privileges required"));
        when(authService.requireSuperAdmin("Bearer super")).thenReturn(superAdmin);

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new StubController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .addInterceptors(new AuthInterceptor(authService))
                .setCustomArgumentResolvers(new AuthPrincipalArgumentResolver(authService))
                .build();

        // Public endpoints bypass auth even under /api/v1/admin/auth/*
        mvc.perform(get("/api/v1/public/ping"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/admin/auth/login"))
                .andExpect(status().isOk());

        // USER endpoint injects AuthPrincipal
        mvc.perform(get("/api/v1/me/stub").header(HttpHeaders.AUTHORIZATION, "Bearer user"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subjectId").value(user.subjectId().toString()))
                .andExpect(jsonPath("$.role").value("user"));

        // Auditor can read admin endpoints, but is blocked from ADMIN_WRITE and unannotated admin POST
        mvc.perform(get("/api/v1/admin/items").header(HttpHeaders.AUTHORIZATION, "Bearer auditor"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.actor").value("auditor"));
        mvc.perform(post("/api/v1/admin/items").header(HttpHeaders.AUTHORIZATION, "Bearer auditor"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/unannotated-write").header(HttpHeaders.AUTHORIZATION, "Bearer auditor"))
                .andExpect(status().isForbidden());

        // Regular admin can write but cannot access SUPER_ADMIN
        mvc.perform(post("/api/v1/admin/items").header(HttpHeaders.AUTHORIZATION, "Bearer admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.actor").value("admin"));
        mvc.perform(post("/api/v1/admin/super-only").header(HttpHeaders.AUTHORIZATION, "Bearer admin"))
                .andExpect(status().isForbidden());

        // Super admin passes SUPER_ADMIN
        mvc.perform(post("/api/v1/admin/super-only").header(HttpHeaders.AUTHORIZATION, "Bearer super"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.actor").value("super_admin"));
    }
}
