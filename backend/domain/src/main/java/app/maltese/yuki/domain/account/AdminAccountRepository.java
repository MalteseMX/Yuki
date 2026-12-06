package app.maltese.yuki.domain.account;

import java.util.Optional;
import java.util.UUID;

public interface AdminAccountRepository {

    AdminAccount create(NewAdminAccount account);

    Optional<AdminAccount> findById(UUID id);

    Optional<AdminAccount> findByEmail(String email);

    long countAll();
}
