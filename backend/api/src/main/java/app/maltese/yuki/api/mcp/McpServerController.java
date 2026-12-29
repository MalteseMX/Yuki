package app.maltese.yuki.api.mcp;

import app.maltese.yuki.api.auth.AccessLevel;
import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.RequireAuth;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/mcp-servers")
@RequireAuth(AccessLevel.USER)
public final class McpServerController {

    private final McpServerService service;

    public McpServerController(McpServerService service) {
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
    public Map<String, List<McpServerService.McpServerView>> list(AuthPrincipal principal) {
        return Map.of("items", service.list(principal.subjectId()));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public McpServerService.McpServerView create(
            AuthPrincipal principal,
            @RequestBody CreateMcpServerRequest body) {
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
            AuthPrincipal principal,
            @PathVariable UUID serverId,
            @RequestBody UpdateMcpServerRequest body) {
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
            AuthPrincipal principal,
            @PathVariable UUID serverId) {
        return service.refreshTools(principal.subjectId(), serverId);
    }

    @DeleteMapping("/{serverId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(AuthPrincipal principal, @PathVariable UUID serverId) {
        service.delete(principal.subjectId(), serverId);
    }
}
