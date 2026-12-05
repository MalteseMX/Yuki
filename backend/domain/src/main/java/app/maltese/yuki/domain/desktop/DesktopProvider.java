package app.maltese.yuki.domain.desktop;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

/**
 * Reserved Phase 8 cloud desktop provider port (decoupled from hot-path desktop-gateway).
 */
public interface DesktopProvider {

    record ViewerTicket(
            ViewerProtocol protocol,
            Instant expiresAt,
            String rfbWsUrl,
            String controlWsUrl,
            String vncPassword
    ) {
        public ViewerTicket {
            DomainPreconditions.requireNonNull(protocol, "protocol");
            DomainPreconditions.requireNonNull(expiresAt, "expiresAt");
            DomainPreconditions.requireNonBlank(rfbWsUrl, "rfbWsUrl");
            DomainPreconditions.requireNonBlank(controlWsUrl, "controlWsUrl");
            DomainPreconditions.requireNonBlank(vncPassword, "vncPassword");
        }
    }

    boolean isEnabled();

    ViewerTicket issueViewerTicket(UUID userId);
}
