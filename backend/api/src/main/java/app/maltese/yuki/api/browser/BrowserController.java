package app.maltese.yuki.api.browser;

import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.AuthService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Per-assistant browser-only sandbox control-plane endpoints.
 * Returns {@code 501 browser_disabled} while {@code yuki.browser.enabled=false}.
 */
@RestController
@RequestMapping("/api/v1/assistants/{assistantId}/browser")
public final class BrowserController {

    private final AuthService authService;
    private final BrowserControlService browserControlService;

    public BrowserController(AuthService authService, BrowserControlService browserControlService) {
        this.authService = authService;
        this.browserControlService = browserControlService;
    }

    @GetMapping
    public BrowserControlService.BrowserSandboxView getBrowser(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return browserControlService.getBrowser(principal.subjectId(), assistantId);
    }

    @PostMapping("/start")
    public BrowserControlService.BrowserStartResultView startBrowser(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return browserControlService.startBrowser(principal.subjectId(), assistantId);
    }

    @PostMapping("/pause")
    public BrowserControlService.BrowserSandboxView pauseBrowser(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return browserControlService.pauseBrowser(principal.subjectId(), assistantId);
    }

    @DeleteMapping
    public BrowserControlService.BrowserSandboxView destroyBrowser(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return browserControlService.destroyBrowser(principal.subjectId(), assistantId);
    }
}
