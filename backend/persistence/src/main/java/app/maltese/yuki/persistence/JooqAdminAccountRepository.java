package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.AccountStatus;
import app.maltese.yuki.domain.account.AdminAccount;
import app.maltese.yuki.domain.account.AdminAccountRepository;
import app.maltese.yuki.domain.account.AdminRole;
import app.maltese.yuki.domain.account.NewAdminAccount;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.persistence.jooq.tables.records.AdminAccountsRecord;
import org.jooq.DSLContext;

import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.AdminAccounts.ADMIN_ACCOUNTS;

public final class JooqAdminAccountRepository implements AdminAccountRepository {

    private final DSLContext dsl;

    public JooqAdminAccountRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public AdminAccount create(NewAdminAccount account) {
        DomainPreconditions.requireNonNull(account, "account");
        AdminAccountsRecord record = dsl.insertInto(ADMIN_ACCOUNTS)
                .set(ADMIN_ACCOUNTS.EMAIL, account.email().trim().toLowerCase())
                .set(ADMIN_ACCOUNTS.PASSWORD_HASH, account.passwordHash())
                .set(ADMIN_ACCOUNTS.DISPLAY_NAME, account.displayName())
                .set(ADMIN_ACCOUNTS.ROLE, JooqSupport.wire(account.role()))
                .returning()
                .fetchSingle();
        return map(record);
    }

    @Override
    public Optional<AdminAccount> findById(UUID id) {
        DomainPreconditions.requireNonNull(id, "id");
        return dsl.selectFrom(ADMIN_ACCOUNTS)
                .where(ADMIN_ACCOUNTS.ID.eq(id))
                .fetchOptional(JooqAdminAccountRepository::map);
    }

    @Override
    public Optional<AdminAccount> findByEmail(String email) {
        DomainPreconditions.requireNonBlank(email, "email");
        return dsl.selectFrom(ADMIN_ACCOUNTS)
                .where(ADMIN_ACCOUNTS.EMAIL.eq(email.trim().toLowerCase()))
                .fetchOptional(JooqAdminAccountRepository::map);
    }

    @Override
    public long countAll() {
        return dsl.fetchCount(ADMIN_ACCOUNTS);
    }

    private static AdminAccount map(AdminAccountsRecord r) {
        return new AdminAccount(
                r.getId(),
                r.getEmail(),
                r.getPasswordHash(),
                r.getDisplayName(),
                JooqSupport.wire(AdminRole.class, r.getRole()),
                JooqSupport.wire(AccountStatus.class, r.getStatus()),
                r.getTotpSecretEnc(),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }
}
