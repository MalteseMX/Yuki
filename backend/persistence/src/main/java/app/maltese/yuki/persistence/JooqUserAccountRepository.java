package app.maltese.yuki.persistence;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.account.AccountStatus;
import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.account.UserAccountRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.persistence.jooq.tables.records.UserAccountsRecord;
import org.jooq.DSLContext;
import org.jooq.UpdateSetMoreStep;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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
                .set(USER_ACCOUNTS.ID, UuidV7.next())
                .set(USER_ACCOUNTS.EMAIL, account.email().trim().toLowerCase())
                .set(USER_ACCOUNTS.USERNAME, account.username().trim().toLowerCase())
                .set(USER_ACCOUNTS.PASSWORD_HASH, account.passwordHash())
                .set(USER_ACCOUNTS.DISPLAY_NAME, account.displayName())
                .set(USER_ACCOUNTS.LOCAL_DB_KEY_ENC, account.localDbKeyEnc())
                .set(USER_ACCOUNTS.SETTINGS_JSON, JooqSupport.toJsonb(account.settingsJson()))
                .returning()
                .fetchSingle();
        return map(record);
    }

    @Override
    public Optional<UserAccount> findById(UUID id) {
        DomainPreconditions.requireNonNull(id, "id");
        return dsl.selectFrom(USER_ACCOUNTS)
                .where(USER_ACCOUNTS.ID.eq(id).and(USER_ACCOUNTS.DELETED_AT.isNull()))
                .fetchOptional(JooqUserAccountRepository::map);
    }

    @Override
    public Optional<UserAccount> findByEmail(String email) {
        DomainPreconditions.requireNonBlank(email, "email");
        return dsl.selectFrom(USER_ACCOUNTS)
                .where(USER_ACCOUNTS.EMAIL.eq(email.trim().toLowerCase())
                        .and(USER_ACCOUNTS.DELETED_AT.isNull()))
                .fetchOptional(JooqUserAccountRepository::map);
    }

    @Override
    public Optional<UserAccount> findByUsername(String username) {
        DomainPreconditions.requireNonBlank(username, "username");
        return dsl.selectFrom(USER_ACCOUNTS)
                .where(USER_ACCOUNTS.USERNAME.eq(username.trim().toLowerCase())
                        .and(USER_ACCOUNTS.DELETED_AT.isNull()))
                .fetchOptional(JooqUserAccountRepository::map);
    }

    @Override
    public Optional<UserAccount> findByIdentifier(String identifier) {
        DomainPreconditions.requireNonBlank(identifier, "identifier");
        String normalized = identifier.trim().toLowerCase();
        return dsl.selectFrom(USER_ACCOUNTS)
                .where(USER_ACCOUNTS.DELETED_AT.isNull()
                        .and(USER_ACCOUNTS.EMAIL.eq(normalized)
                                .or(USER_ACCOUNTS.USERNAME.eq(normalized))))
                .fetchOptional(JooqUserAccountRepository::map);
    }

    @Override
    public Optional<UserAccount> updateProfile(
            UUID userId, String displayName, UUID avatarAssetId, JsonObject settingsJson) {
        DomainPreconditions.requireNonNull(userId, "userId");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        UpdateSetMoreStep<UserAccountsRecord> step = dsl.update(USER_ACCOUNTS)
                .set(USER_ACCOUNTS.UPDATED_AT, now);
        if (displayName != null) {
            step = step.set(USER_ACCOUNTS.DISPLAY_NAME, displayName);
        }
        if (avatarAssetId != null) {
            step = step.set(USER_ACCOUNTS.AVATAR_ASSET_ID, avatarAssetId);
        }
        if (settingsJson != null) {
            step = step.set(USER_ACCOUNTS.SETTINGS_JSON, JooqSupport.toJsonb(settingsJson));
        }
        return step.where(USER_ACCOUNTS.ID.eq(userId).and(USER_ACCOUNTS.DELETED_AT.isNull()))
                .returning()
                .fetchOptional(JooqUserAccountRepository::map);
    }

    @Override
    public boolean updatePasswordHash(UUID userId, String passwordHash) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(passwordHash, "passwordHash");
        return dsl.update(USER_ACCOUNTS)
                .set(USER_ACCOUNTS.PASSWORD_HASH, passwordHash)
                .set(USER_ACCOUNTS.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                .where(USER_ACCOUNTS.ID.eq(userId).and(USER_ACCOUNTS.DELETED_AT.isNull()))
                .execute() > 0;
    }

    @Override
    public boolean markEmailVerified(UUID userId, Instant verifiedAt) {
        DomainPreconditions.requireNonNull(userId, "userId");
        OffsetDateTime ts = JooqSupport.toOffsetDateTime(verifiedAt == null ? Instant.now() : verifiedAt);
        return dsl.update(USER_ACCOUNTS)
                .set(USER_ACCOUNTS.EMAIL_VERIFIED_AT, ts)
                .set(USER_ACCOUNTS.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                .where(USER_ACCOUNTS.ID.eq(userId).and(USER_ACCOUNTS.DELETED_AT.isNull()))
                .execute() > 0;
    }

    @Override
    public boolean updateTotp(UUID userId, String totpSecretEnc, boolean enabled) {
        DomainPreconditions.requireNonNull(userId, "userId");
        return dsl.update(USER_ACCOUNTS)
                .set(USER_ACCOUNTS.TOTP_SECRET_ENC, totpSecretEnc == null ? "" : totpSecretEnc)
                .set(USER_ACCOUNTS.TOTP_ENABLED, enabled)
                .set(USER_ACCOUNTS.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                .where(USER_ACCOUNTS.ID.eq(userId).and(USER_ACCOUNTS.DELETED_AT.isNull()))
                .execute() > 0;
    }

    @Override
    public boolean softDelete(UUID userId, Instant deletedAt) {
        DomainPreconditions.requireNonNull(userId, "userId");
        OffsetDateTime ts = JooqSupport.toOffsetDateTime(deletedAt == null ? Instant.now() : deletedAt);
        return dsl.update(USER_ACCOUNTS)
                .set(USER_ACCOUNTS.DELETED_AT, ts)
                .set(USER_ACCOUNTS.UPDATED_AT, ts)
                .where(USER_ACCOUNTS.ID.eq(userId).and(USER_ACCOUNTS.DELETED_AT.isNull()))
                .execute() > 0;
    }

    private static UserAccount map(UserAccountsRecord r) {
        return new UserAccount(
                r.getId(),
                r.getEmail(),
                r.getUsername(),
                r.getPasswordHash(),
                r.getDisplayName(),
                r.getAvatarAssetId(),
                JooqSupport.wire(AccountStatus.class, r.getStatus()),
                JooqSupport.toInstant(r.getEmailVerifiedAt()),
                r.getTotpSecretEnc(),
                Boolean.TRUE.equals(r.getTotpEnabled()),
                r.getLocalDbKeyEnc(),
                JooqSupport.fromJsonb(r.getSettingsJson(), JsonObject.EMPTY_OBJECT),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()),
                JooqSupport.toInstant(r.getDeletedAt()));
    }
}
