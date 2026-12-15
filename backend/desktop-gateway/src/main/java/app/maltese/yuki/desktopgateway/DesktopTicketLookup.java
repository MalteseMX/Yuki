package app.maltese.yuki.desktopgateway;

import java.util.Optional;

/**
 * Stateless ticket resolver backed by Redis 7 (no database access).
 */
@FunctionalInterface
public interface DesktopTicketLookup {

    Optional<ResolvedDesktopTicket> resolve(String token);
}
