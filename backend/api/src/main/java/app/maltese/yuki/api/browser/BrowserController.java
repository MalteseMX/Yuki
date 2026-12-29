package app.maltese.yuki.api.browser;

import app.maltese.yuki.api.auth.AccessLevel;
import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.RequireAuth;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Per-assistant browser-only sandbox control-plane endpoints.
 * Returns {@code 501 browser_disabled} while {@code yuki.browser.enabled=false}.
 */
@RestController
@RequestMapping("/api/v1/assistants/{assistantId}/browser")
@RequireAuth(AccessLevel.USER)
public final class BrowserController {

    public record ClaimTakeoverRequest(String note) {
    }

    public record ResolveTakeoverRequest(String action, String note, Boolean resume) {
        public ResolveTakeoverRequest(String action, String note) {
            this(action, note, null);
        }
    }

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

    @GetMapping("/takeover/pending")
    public Map<String, Object> getPendingTakeover(
            AuthPrincipal principal,
            @PathVariable UUID assistantId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("takeover", browserControlService.findPendingTakeover(principal.subjectId(), assistantId).orElse(null));
        return out;
    }

    @PostMapping("/takeover/claim")
    public BrowserControlService.BrowserTakeoverView claimTakeover(
            AuthPrincipal principal,
            @PathVariable UUID assistantId,
            @RequestBody(required = false) ClaimTakeoverRequest body) {
        String note = body == null ? "" : body.note();
        return browserControlService.claimTakeover(principal.subjectId(), assistantId, note);
    }

    @PostMapping("/takeover/{takeoverId}/resolve")
    public BrowserControlService.BrowserTakeoverView resolveTakeover(
            AuthPrincipal principal,
            @PathVariable UUID assistantId,
            @PathVariable UUID takeoverId,
            @RequestBody(required = false) ResolveTakeoverRequest body) {
        String action = body == null ? "completed" : body.action();
        String note = body == null ? "" : body.note();
        Boolean resume = body == null ? null : body.resume();
        return browserControlService.resolveTakeover(principal.subjectId(), assistantId, takeoverId, action, note, resume);
    }
}
