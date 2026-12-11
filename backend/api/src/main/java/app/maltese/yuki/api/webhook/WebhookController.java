package app.maltese.yuki.api.webhook;

import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.AuthService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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
@RequestMapping("/api/v1")
public final class WebhookController {

    private final AuthService authService;
    private final WebhookService webhookService;

    public WebhookController(AuthService authService, WebhookService webhookService) {
        this.authService = authService;
        this.webhookService = webhookService;
    }

    public record CreateWebhookRequest(
            @NotBlank String name,
            String description,
            Boolean enabled
    ) {
    }

    public record UpdateWebhookRequest(
            String name,
            String description,
            Boolean enabled
    ) {
    }

    @GetMapping("/assistants/{assistantId}/webhooks")
    public Map<String, List<WebhookService.WebhookView>> list(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return Map.of("items", webhookService.listByAssistant(principal.subjectId(), assistantId));
    }

    @PostMapping("/assistants/{assistantId}/webhooks")
    @ResponseStatus(HttpStatus.CREATED)
    public WebhookService.WebhookView create(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId,
            @Valid @RequestBody CreateWebhookRequest body) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return webhookService.create(
                principal.subjectId(), assistantId, body.name(), body.description(), body.enabled());
    }

    @PatchMapping("/webhooks/{webhookId}")
    public WebhookService.WebhookView update(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID webhookId,
            @RequestBody UpdateWebhookRequest body) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return webhookService.update(
                principal.subjectId(), webhookId, body.name(), body.description(), body.enabled());
    }

    @PostMapping("/webhooks/{webhookId}/rotate")
    public WebhookService.WebhookView rotate(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID webhookId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return webhookService.rotate(principal.subjectId(), webhookId);
    }

    @DeleteMapping("/webhooks/{webhookId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID webhookId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        webhookService.delete(principal.subjectId(), webhookId);
    }

    /**
     * Public inbound webhook trigger endpoint (authenticated via opaque webhook token hash, no user JWT).
     */
    @PostMapping("/hooks/{token}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> triggerPublic(
            @PathVariable String token,
            @RequestBody(required = false) String body) {
        return webhookService.triggerPublic(token, body);
    }
}
