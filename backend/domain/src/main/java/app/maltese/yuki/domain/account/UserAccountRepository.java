package app.maltese.yuki.domain.account;

import java.util.Optional;
import java.util.UUID;

public interface UserAccountRepository {

    UserAccount create(NewUserAccount account);

    Optional<UserAccount> findById(UUID id);

    Optional<UserAccount> findByEmail(String email);
}
