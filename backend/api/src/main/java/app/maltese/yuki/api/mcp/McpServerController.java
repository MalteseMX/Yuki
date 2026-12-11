package app.maltese.yuki.api.mcp;

import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.AuthService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/mcp-servers")
public final class McpServerController {

    private final AuthService authService;
    private final McpServerService service;

    public McpServerController(AuthService authService, McpServerService service) {
        this.authService = authService;
        this.service = service;
    }

    public record CreateMcpServerRequest(
            String name,
            String endpoint,
            Map<String, String> headers,
            Boolean enabled,
            Boolean discoverTools
    ) {
    }

    public record UpdateMcpServerRequest(
            String name,
            String endpoint,
            Map<String, String> headers,
            Boolean enabled
    ) {
    }

    @GetMapping
    public Map<String, List<McpServerService.McpServerView>> list(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return Map.of("items", service.list(principal.subjectId()));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public McpServerService.McpServerView create(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestBody CreateMcpServerRequest body) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return service.create(
                principal.subjectId(),
                body == null ? null : body.name(),
                body == null ? null : body.endpoint(),
                body == null ? null : body.headers(),
                body == null ? Boolean.TRUE : body.enabled(),
                body != null && Boolean.TRUE.equals(body.discoverTools()));
    }

    @PatchMapping("/{serverId}")
    public McpServerService.McpServerView update(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID serverId,
            @RequestBody UpdateMcpServerRequest body) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return service.update(
                principal.subjectId(),
                serverId,
                body == null ? null : body.name(),
                body == null ? null : body.endpoint(),
                body == null ? null : body.headers(),
                body == null ? null : body.enabled());
    }

    @PostMapping("/{serverId}/refresh")
    public McpServerService.McpServerView refresh(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID serverId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return service.refreshTools(principal.subjectId(), serverId);
    }

    @DeleteMapping("/{serverId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID serverId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        service.delete(principal.subjectId(), serverId);
    }
}
