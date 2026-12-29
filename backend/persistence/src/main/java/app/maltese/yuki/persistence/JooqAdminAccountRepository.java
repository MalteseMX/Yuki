package app.maltese.yuki.persistence;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.account.AccountStatus;
import app.maltese.yuki.domain.account.AdminAccount;
import app.maltese.yuki.domain.account.AdminAccountRepository;
import app.maltese.yuki.domain.account.AdminRole;
import app.maltese.yuki.domain.account.NewAdminAccount;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.persistence.jooq.tables.records.AdminAccountsRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.AdminAccounts.ADMIN_ACCOUNTS;
import static app.maltese.yuki.persistence.jooq.tables.AdminTotpRecoveryCodes.ADMIN_TOTP_RECOVERY_CODES;

public final class JooqAdminAccountRepository implements AdminAccountRepository {

    private final DSLContext dsl;

    public JooqAdminAccountRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public AdminAccount create(NewAdminAccount account) {
        DomainPreconditions.requireNonNull(account, "account");
        AdminAccountsRecord record = dsl.insertInto(ADMIN_ACCOUNTS)
                .set(ADMIN_ACCOUNTS.ID, UuidV7.next())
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

    @Override
    public List<AdminAccount> listAll(String query, int limit, int offset) {
        List<Condition> conds = new ArrayList<>();
        if (query != null && !query.isBlank()) {
            String pattern = JooqSupport.containsPattern(query);
            conds.add(ADMIN_ACCOUNTS.EMAIL.likeIgnoreCase(pattern, '\\')
                    .or(ADMIN_ACCOUNTS.DISPLAY_NAME.likeIgnoreCase(pattern, '\\')));
        }
        int bounded = Math.max(1, Math.min(limit <= 0 ? 50 : limit, 200));
        return dsl.selectFrom(ADMIN_ACCOUNTS)
                .where(conds)
                .orderBy(ADMIN_ACCOUNTS.CREATED_AT.asc())
                .limit(bounded)
                .offset(Math.max(0, offset))
                .fetch(JooqAdminAccountRepository::map);
    }

    @Override
    public Optional<AdminAccount> updateAdmin(UUID id, String displayName, AdminRole role, AccountStatus status) {
        DomainPreconditions.requireNonNull(id, "id");
        var step = dsl.update(ADMIN_ACCOUNTS)
                .set(ADMIN_ACCOUNTS.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC));
        if (displayName != null) {
            step = step.set(ADMIN_ACCOUNTS.DISPLAY_NAME, displayName.trim());
        }
        if (role != null) {
            step = step.set(ADMIN_ACCOUNTS.ROLE, JooqSupport.wire(role));
        }
        if (status != null) {
            step = step.set(ADMIN_ACCOUNTS.STATUS, JooqSupport.wire(status));
        }
        return step.where(ADMIN_ACCOUNTS.ID.eq(id))
                .returning()
                .fetchOptional(JooqAdminAccountRepository::map);
    }

    @Override
    public void updatePasswordHash(UUID id, String passwordHash) {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonBlank(passwordHash, "passwordHash");
        dsl.update(ADMIN_ACCOUNTS)
                .set(ADMIN_ACCOUNTS.PASSWORD_HASH, passwordHash)
                .set(ADMIN_ACCOUNTS.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                .where(ADMIN_ACCOUNTS.ID.eq(id))
                .execute();
    }

    @Override
    public void savePendingTotpSecret(UUID id, String pendingSecretEnc) {
        DomainPreconditions.requireNonNull(id, "id");
        dsl.update(ADMIN_ACCOUNTS)
                .set(ADMIN_ACCOUNTS.TOTP_PENDING_SECRET_ENC, pendingSecretEnc)
                .set(ADMIN_ACCOUNTS.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                .where(ADMIN_ACCOUNTS.ID.eq(id))
                .execute();
    }

    @Override
    public void enableTotp(UUID id, String secretEnc, List<String> recoveryCodeHashes) {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonBlank(secretEnc, "secretEnc");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        dsl.transaction(cfg -> {
            DSLContext tx = cfg.dsl();
            tx.update(ADMIN_ACCOUNTS)
                    .set(ADMIN_ACCOUNTS.TOTP_SECRET_ENC, secretEnc)
                    .set(ADMIN_ACCOUNTS.TOTP_ENABLED, true)
                    .set(ADMIN_ACCOUNTS.TOTP_PENDING_SECRET_ENC, (String) null)
                    .set(ADMIN_ACCOUNTS.UPDATED_AT, now)
                    .where(ADMIN_ACCOUNTS.ID.eq(id))
                    .execute();
            tx.deleteFrom(ADMIN_TOTP_RECOVERY_CODES)
                    .where(ADMIN_TOTP_RECOVERY_CODES.ADMIN_ID.eq(id))
                    .execute();
            if (recoveryCodeHashes != null) {
                for (String hash : recoveryCodeHashes) {
                    tx.insertInto(ADMIN_TOTP_RECOVERY_CODES)
                            .set(ADMIN_TOTP_RECOVERY_CODES.ID, UuidV7.next())
                            .set(ADMIN_TOTP_RECOVERY_CODES.ADMIN_ID, id)
                            .set(ADMIN_TOTP_RECOVERY_CODES.CODE_HASH, hash)
                            .execute();
                }
            }
        });
    }

    @Override
    public void disableTotp(UUID id) {
        DomainPreconditions.requireNonNull(id, "id");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        dsl.transaction(cfg -> {
            DSLContext tx = cfg.dsl();
            tx.update(ADMIN_ACCOUNTS)
                    .set(ADMIN_ACCOUNTS.TOTP_SECRET_ENC, (String) null)
                    .set(ADMIN_ACCOUNTS.TOTP_ENABLED, false)
                    .set(ADMIN_ACCOUNTS.TOTP_PENDING_SECRET_ENC, (String) null)
                    .set(ADMIN_ACCOUNTS.UPDATED_AT, now)
                    .where(ADMIN_ACCOUNTS.ID.eq(id))
                    .execute();
            tx.deleteFrom(ADMIN_TOTP_RECOVERY_CODES)
                    .where(ADMIN_TOTP_RECOVERY_CODES.ADMIN_ID.eq(id))
                    .execute();
        });
    }

    @Override
    public boolean consumeRecoveryCode(UUID id, String codeHash) {
        DomainPreconditions.requireNonNull(id, "id");
        if (codeHash == null || codeHash.isBlank()) {
            return false;
        }
        return dsl.update(ADMIN_TOTP_RECOVERY_CODES)
                .set(ADMIN_TOTP_RECOVERY_CODES.USED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                .where(ADMIN_TOTP_RECOVERY_CODES.ADMIN_ID.eq(id)
                        .and(ADMIN_TOTP_RECOVERY_CODES.CODE_HASH.eq(codeHash))
                        .and(ADMIN_TOTP_RECOVERY_CODES.USED_AT.isNull()))
                .execute() > 0;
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
                Boolean.TRUE.equals(r.getTotpEnabled()),
                r.getTotpPendingSecretEnc(),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }
}
