package app.maltese.yuki.browsergateway;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public final class GatewayHealthController {

    private final BrowserSessionRegistry registry;

    public GatewayHealthController(BrowserSessionRegistry registry) {
        this.registry = registry;
    }

    @GetMapping("/healthz")
    public Map<String, Object> healthz() {
        return Map.of(
                "status", "ok",
                "activeSessions", registry.activeSessionCount());
    }
}
