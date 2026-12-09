package app.maltese.yuki.domain.account;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

public record OAuthIdentity(
        UUID id,
        UUID userId,
        String provider,
        String providerUserId,
        String providerUsername,
        String providerEmail,
        String avatarUrl,
        Instant createdAt
) {

    public OAuthIdentity {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(provider, "provider");
        DomainPreconditions.requireNonBlank(providerUserId, "providerUserId");
        providerUsername = providerUsername == null ? "" : providerUsername;
        providerEmail = providerEmail == null ? "" : providerEmail;
        avatarUrl = avatarUrl == null ? "" : avatarUrl;
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
    }
}
