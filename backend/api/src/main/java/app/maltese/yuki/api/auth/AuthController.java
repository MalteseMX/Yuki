package app.maltese.yuki.api.auth;

import app.maltese.yuki.api.response.ApiResponse;
import app.maltese.yuki.api.web.RequestId;
import app.maltese.yuki.domain.account.UserAccount;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public final class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    public record RegisterRequest(
            @NotBlank @Email String email,
            @NotBlank @Size(min = 8, max = 128) String password,
            String displayName,
            String timezone
    ) {
    }

    public record LoginRequest(
            @NotBlank @Email String email,
            @NotBlank String password
    ) {
    }

    public record RefreshRequest(@NotBlank String refreshToken) {
    }

    public record UserProfileView(UUID id, String email, String displayName, String timezone, String status) {
    }

    @PostMapping("/auth/register")
    public ApiResponse<AuthService.TokenPair> register(
            @Valid @RequestBody RegisterRequest body,
            HttpServletRequest request) {
        String ua = request.getHeader("User-Agent");
        AuthService.TokenPair pair = authService.register(
                body.email(), body.password(), body.displayName(), body.timezone(), ua);
        return ApiResponse.ok(RequestId.from(request), pair);
    }

    @PostMapping("/auth/login")
    public ApiResponse<AuthService.TokenPair> login(
            @Valid @RequestBody LoginRequest body,
            HttpServletRequest request) {
        AuthService.TokenPair pair = authService.login(body.email(), body.password(), request.getHeader("User-Agent"));
        return ApiResponse.ok(RequestId.from(request), pair);
    }

    @PostMapping("/auth/refresh")
    public ApiResponse<AuthService.TokenPair> refresh(
            @Valid @RequestBody RefreshRequest body,
            HttpServletRequest request) {
        AuthService.TokenPair pair = authService.refresh(body.refreshToken(), request.getHeader("User-Agent"));
        return ApiResponse.ok(RequestId.from(request), pair);
    }

    @PostMapping("/auth/logout")
    public ApiResponse<Map<String, Boolean>> logout(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            HttpServletRequest request) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        authService.logout(principal);
        return ApiResponse.ok(RequestId.from(request), Map.of("revoked", true));
    }

    @PostMapping("/admin/auth/login")
    public ApiResponse<Map<String, String>> adminLogin(
            @Valid @RequestBody LoginRequest body,
            HttpServletRequest request) {
        String token = authService.loginAdmin(body.email(), body.password());
        return ApiResponse.ok(RequestId.from(request), Map.of("access_token", token));
    }

    @GetMapping("/me")
    public ApiResponse<UserProfileView> me(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            HttpServletRequest request) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        UserAccount user = authService.getUser(principal.subjectId());
        return ApiResponse.ok(RequestId.from(request), new UserProfileView(
                user.id(), user.email(), user.displayName(), user.timezone(), user.status().wireValue()));
    }
}
