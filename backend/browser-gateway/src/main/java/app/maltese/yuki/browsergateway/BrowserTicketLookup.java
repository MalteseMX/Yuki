package app.maltese.yuki.browsergateway;

import java.util.Optional;

/**
 * Stateless ticket resolver backed by Redis 7 (no database access).
 */
@FunctionalInterface
public interface BrowserTicketLookup {

    Optional<ResolvedBrowserTicket> resolve(String token);
}
