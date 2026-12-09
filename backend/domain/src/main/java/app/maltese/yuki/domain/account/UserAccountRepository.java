package app.maltese.yuki.domain.account;

import app.maltese.yuki.domain.shared.JsonObject;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface UserAccountRepository {

    UserAccount create(NewUserAccount account);

    Optional<UserAccount> findById(UUID id);

    Optional<UserAccount> findByEmail(String email);

    Optional<UserAccount> findByUsername(String username);

    Optional<UserAccount> findByIdentifier(String identifier);

    Optional<UserAccount> updateProfile(UUID userId, String displayName, UUID avatarAssetId, JsonObject settingsJson);

    boolean updatePasswordHash(UUID userId, String passwordHash);

    boolean markEmailVerified(UUID userId, Instant verifiedAt);

    boolean updateTotp(UUID userId, String totpSecretEnc, boolean enabled);

    boolean softDelete(UUID userId, Instant deletedAt);
}
