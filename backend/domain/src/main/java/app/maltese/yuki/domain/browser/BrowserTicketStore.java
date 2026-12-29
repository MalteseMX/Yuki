package app.maltese.yuki.domain.browser;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Redis-backed short-lived viewer ticket store & eviction broadcaster shared between
 * the control plane ({@code api}/{@code execution}) and the stateless {@code browser-gateway}.
 */
public interface BrowserTicketStore {

    record TicketRecord(
            String token,
            UUID userId,
            UUID assistantId,
            UUID sandboxId,
            String externalId,
            String upstreamBaseUrl,
            String trafficToken,
            String e2bTrafficToken,
            Instant expiresAt
    ) {
        public TicketRecord {
            DomainPreconditions.requireNonBlank(token, "token");
            DomainPreconditions.requireNonNull(userId, "userId");
            DomainPreconditions.requireNonNull(assistantId, "assistantId");
            DomainPreconditions.requireNonNull(sandboxId, "sandboxId");
            externalId = externalId == null ? "" : externalId.trim();
            DomainPreconditions.requireNonBlank(upstreamBaseUrl, "upstreamBaseUrl");
            DomainPreconditions.requireNonBlank(trafficToken, "trafficToken");
            e2bTrafficToken = e2bTrafficToken == null ? "" : e2bTrafficToken.trim();
            DomainPreconditions.requireNonNull(expiresAt, "expiresAt");
        }

        public TicketRecord(
                String token,
                UUID userId,
                UUID assistantId,
                UUID sandboxId,
                String externalId,
                String upstreamBaseUrl,
                String trafficToken,
                Instant expiresAt) {
            this(token, userId, assistantId, sandboxId, externalId, upstreamBaseUrl, trafficToken, "", expiresAt);
        }
    }

    void saveTicket(TicketRecord ticket, Duration ttl);

    Optional<TicketRecord> findTicket(String token);

    void revokeAndEvict(UUID userId, UUID assistantId, String reason);

    static BrowserTicketStore noop() {
        return new BrowserTicketStore() {
            @Override
            public void saveTicket(TicketRecord ticket, Duration ttl) {
            }

            @Override
            public Optional<TicketRecord> findTicket(String token) {
                return Optional.empty();
            }

            @Override
            public void revokeAndEvict(UUID userId, UUID assistantId, String reason) {
            }
        };
    }
}
