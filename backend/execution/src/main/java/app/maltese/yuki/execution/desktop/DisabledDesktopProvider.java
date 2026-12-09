package app.maltese.yuki.execution.desktop;

import app.maltese.yuki.domain.desktop.DesktopProvider;

import java.util.UUID;

/**
 * Placeholder {@link DesktopProvider} active throughout Phase 0–7 when {@code yuki.desktop.enabled=false}.
 * Phase 8 activates the E2B provider + standalone stateless {@code desktop-gateway}.
 */
public final class DisabledDesktopProvider implements DesktopProvider {

    @Override
    public boolean isEnabled() {
        return false;
    }

    @Override
    public ViewerTicket issueViewerTicket(UUID userId, UUID assistantId) {
        throw new UnsupportedOperationException("Cloud desktop is disabled (yuki.desktop.enabled=false)");
    }
}
