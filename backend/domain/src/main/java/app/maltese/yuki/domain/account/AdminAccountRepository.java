package app.maltese.yuki.domain.account;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AdminAccountRepository {

    AdminAccount create(NewAdminAccount account);

    Optional<AdminAccount> findById(UUID id);

    Optional<AdminAccount> findByEmail(String email);

    long countAll();

    default List<AdminAccount> listAll(String query, int limit, int offset) {
        return List.of();
    }

    default Optional<AdminAccount> updateAdmin(UUID id, String displayName, AdminRole role, AccountStatus status) {
        throw new UnsupportedOperationException("updateAdmin not supported");
    }

    default void updatePasswordHash(UUID id, String passwordHash) {
        throw new UnsupportedOperationException("updatePasswordHash not supported");
    }

    default void savePendingTotpSecret(UUID id, String pendingSecretEnc) {
        throw new UnsupportedOperationException("savePendingTotpSecret not supported");
    }

    default void enableTotp(UUID id, String secretEnc, List<String> recoveryCodeHashes) {
        throw new UnsupportedOperationException("enableTotp not supported");
    }

    default void disableTotp(UUID id) {
        throw new UnsupportedOperationException("disableTotp not supported");
    }

    default boolean consumeRecoveryCode(UUID id, String codeHash) {
        return false;
    }
}
