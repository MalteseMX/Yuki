package app.maltese.yuki.api.webhook;

import app.maltese.yuki.api.auth.AccessLevel;
import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.RequireAuth;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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
@RequestMapping("/api/v1")
public final class WebhookController {

    private final WebhookService webhookService;

    public WebhookController(WebhookService webhookService) {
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
    @RequireAuth(AccessLevel.USER)
    public Map<String, List<WebhookService.WebhookView>> list(
            AuthPrincipal principal,
            @PathVariable UUID assistantId) {
        return Map.of("items", webhookService.listByAssistant(principal.subjectId(), assistantId));
    }

    @PostMapping("/assistants/{assistantId}/webhooks")
    @ResponseStatus(HttpStatus.CREATED)
    @RequireAuth(AccessLevel.USER)
    public WebhookService.WebhookView create(
            AuthPrincipal principal,
            @PathVariable UUID assistantId,
            @Valid @RequestBody CreateWebhookRequest body) {
        return webhookService.create(
                principal.subjectId(), assistantId, body.name(), body.description(), body.enabled());
    }

    @PatchMapping("/webhooks/{webhookId}")
    @RequireAuth(AccessLevel.USER)
    public WebhookService.WebhookView update(
            AuthPrincipal principal,
            @PathVariable UUID webhookId,
            @RequestBody UpdateWebhookRequest body) {
        return webhookService.update(
                principal.subjectId(), webhookId, body.name(), body.description(), body.enabled());
    }

    @PostMapping("/webhooks/{webhookId}/rotate")
    @RequireAuth(AccessLevel.USER)
    public WebhookService.WebhookView rotate(
            AuthPrincipal principal,
            @PathVariable UUID webhookId) {
        return webhookService.rotate(principal.subjectId(), webhookId);
    }

    @DeleteMapping("/webhooks/{webhookId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequireAuth(AccessLevel.USER)
    public void delete(AuthPrincipal principal, @PathVariable UUID webhookId) {
        webhookService.delete(principal.subjectId(), webhookId);
    }

    /**
     * Public inbound webhook trigger endpoint (authenticated via opaque webhook token hash, no user JWT).
     */
    @PostMapping("/hooks/{token}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @RequireAuth(AccessLevel.PUBLIC)
    public Map<String, Object> triggerPublic(
            @PathVariable String token,
            @RequestBody(required = false) String body) {
        return webhookService.triggerPublic(token, body);
    }
}
