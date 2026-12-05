package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.AccountStatus;
import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.account.UserAccountRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.persistence.jooq.tables.records.UserAccountsRecord;
import org.jooq.DSLContext;

import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.UserAccounts.USER_ACCOUNTS;

public final class JooqUserAccountRepository implements UserAccountRepository {

    private final DSLContext dsl;

    public JooqUserAccountRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public UserAccount create(NewUserAccount account) {
        DomainPreconditions.requireNonNull(account, "account");
        UserAccountsRecord record = dsl.insertInto(USER_ACCOUNTS)
                .set(USER_ACCOUNTS.EMAIL, account.email().trim().toLowerCase())
                .set(USER_ACCOUNTS.PASSWORD_HASH, account.passwordHash())
                .set(USER_ACCOUNTS.DISPLAY_NAME, account.displayName())
                .set(USER_ACCOUNTS.TIMEZONE, account.timezone())
                .returning()
                .fetchSingle();
        return map(record);
    }

    @Override
    public Optional<UserAccount> findById(UUID id) {
        DomainPreconditions.requireNonNull(id, "id");
        return dsl.selectFrom(USER_ACCOUNTS)
                .where(USER_ACCOUNTS.ID.eq(id))
                .fetchOptional(JooqUserAccountRepository::map);
    }

    @Override
    public Optional<UserAccount> findByEmail(String email) {
        DomainPreconditions.requireNonBlank(email, "email");
        return dsl.selectFrom(USER_ACCOUNTS)
                .where(USER_ACCOUNTS.EMAIL.eq(email.trim().toLowerCase()))
                .fetchOptional(JooqUserAccountRepository::map);
    }

    private static UserAccount map(UserAccountsRecord r) {
        return new UserAccount(
                r.getId(),
                r.getEmail(),
                r.getPasswordHash(),
                r.getDisplayName(),
                r.getTimezone(),
                JooqSupport.wire(AccountStatus.class, r.getStatus()),
                JooqSupport.fromJsonb(r.getSettingsJson(), JsonObject.EMPTY_OBJECT),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }
}
