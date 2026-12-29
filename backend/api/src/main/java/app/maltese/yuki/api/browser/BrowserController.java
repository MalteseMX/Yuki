package app.maltese.yuki.api.browser;

import app.maltese.yuki.api.auth.AccessLevel;
import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.RequireAuth;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Per-assistant browser-only sandbox control-plane endpoints.
 * Returns {@code 501 browser_disabled} while {@code yuki.browser.enabled=false}.
 */
@RestController
@RequestMapping("/api/v1/assistants/{assistantId}/browser")
@RequireAuth(AccessLevel.USER)
public final class BrowserController {

    private final BrowserControlService browserControlService;

    public BrowserController(BrowserControlService browserControlService) {
        this.browserControlService = browserControlService;
    }

    @GetMapping
    public BrowserControlService.BrowserSandboxView getBrowser(
            AuthPrincipal principal,
            @PathVariable UUID assistantId) {
        return browserControlService.getBrowser(principal.subjectId(), assistantId);
    }

    @PostMapping("/start")
    public BrowserControlService.BrowserStartResultView startBrowser(
            AuthPrincipal principal,
            @PathVariable UUID assistantId) {
        return browserControlService.startBrowser(principal.subjectId(), assistantId);
    }

    @PostMapping("/pause")
    public BrowserControlService.BrowserSandboxView pauseBrowser(
            AuthPrincipal principal,
            @PathVariable UUID assistantId) {
        return browserControlService.pauseBrowser(principal.subjectId(), assistantId);
    }

    @DeleteMapping
    public BrowserControlService.BrowserSandboxView destroyBrowser(
            AuthPrincipal principal,
            @PathVariable UUID assistantId) {
        return browserControlService.destroyBrowser(principal.subjectId(), assistantId);
    }
}
