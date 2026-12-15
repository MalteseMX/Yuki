package app.maltese.yuki.desktopgateway;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public final class GatewayHealthController {

    private final DesktopSessionRegistry registry;

    public GatewayHealthController(DesktopSessionRegistry registry) {
        this.registry = registry;
    }

    @GetMapping("/healthz")
    public Map<String, Object> healthz() {
        return Map.of(
                "status", "ok",
                "activeSessions", registry.activeSessionCount());
    }
}
