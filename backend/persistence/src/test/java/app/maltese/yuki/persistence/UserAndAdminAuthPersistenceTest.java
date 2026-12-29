package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.AccountStatus;
import app.maltese.yuki.domain.account.AdminAccount;
import app.maltese.yuki.domain.account.AdminRole;
import app.maltese.yuki.domain.account.AdminSession;
import app.maltese.yuki.domain.account.DevicePlatform;
import app.maltese.yuki.domain.account.NewAdminAccount;
import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.account.UserDevice;
import app.maltese.yuki.domain.account.UserSession;
import app.maltese.yuki.domain.shared.RawJson;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class UserAndAdminAuthPersistenceTest {

    private static PostgresTestContainerSupport.IsolatedDatabase db;

    @BeforeAll
    static void setUp() {
        db = PostgresTestContainerSupport.openIsolatedDatabase("user_admin_auth");
    }

    @AfterAll
    static void tearDown() {
        if (db != null) {
            db.close();
        }
    }

    @Test
    void persistsUserAccountsDevicesAndSessions() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(db.dsl());
        JooqUserSessionRepository sessions = new JooqUserSessionRepository(db.dsl());
        JooqUserDeviceRepository devices = new JooqUserDeviceRepository(db.dsl());

        UserAccount user = users.create(new NewUserAccount(
                "Sess@Example.com", "SessUser", "hash", "Sess", "enc-db-key", RawJson.EMPTY_OBJECT));
        assertThat(users.findByIdentifier("sess@example.com")).isPresent();
        assertThat(users.findByIdentifier("sessuser")).isPresent();
        assertThat(users.updateTotp(user.id(), "enc-totp", true)).isTrue();
        assertThat(users.findById(user.id()).orElseThrow().totpEnabled()).isTrue();

        UserDevice device = devices.upsertPushToken(
                user.id(), "ios-device-1", DevicePlatform.IOS, "ExponentPushToken[v1]");
        UserDevice updatedDevice = devices.upsertPushToken(
                user.id(), "ios-device-1", DevicePlatform.IOS, "ExponentPushToken[v2]");
        assertThat(updatedDevice.id()).isEqualTo(device.id());
        assertThat(updatedDevice.pushToken()).isEqualTo("ExponentPushToken[v2]");
        assertThat(devices.listByUser(user.id())).hasSize(1);

        Instant expiresAt = Instant.now().plusSeconds(3600);
        UserSession firstSession = sessions.create(
                user.id(), "sha256-refresh-1", "dev-1", "iPhone 16", DevicePlatform.IOS, expiresAt);
        UserSession secondSession = sessions.create(
                user.id(), "sha256-refresh-2", "dev-2", "Chrome", DevicePlatform.WEB, expiresAt);
        assertThat(firstSession.isActive(Instant.now())).isTrue();
        assertThat(sessions.findByRefreshTokenHash("sha256-refresh-1")).isPresent();
        assertThat(sessions.listActiveByUser(user.id(), Instant.now())).hasSize(2);

        assertThat(sessions.revokeOthers(user.id(), firstSession.id(), Instant.now())).isEqualTo(1);
        assertThat(sessions.findById(secondSession.id()).orElseThrow().isActive(Instant.now())).isFalse();
        assertThat(sessions.revoke(firstSession.id(), Instant.now())).isTrue();
        assertThat(sessions.listActiveByUser(user.id(), Instant.now())).isEmpty();
    }

    @Test
    void persistsAdminAccountsRbacTotpRecoveryCodesAndSessions() {
        JooqAdminAccountRepository admins = new JooqAdminAccountRepository(db.dsl());
        JooqAdminSessionRepository adminSessions = new JooqAdminSessionRepository(db.dsl());

        AdminAccount superAdmin = admins.create(new NewAdminAccount(
                "root@example.com", "hash-1", "Root Admin", AdminRole.SUPER_ADMIN));
        AdminAccount auditor = admins.create(new NewAdminAccount(
                "audit@example.com", "hash-2", "Auditor", AdminRole.AUDITOR));
        assertThat(admins.findByEmail("root@example.com")).isPresent();
        assertThat(admins.countAll()).isEqualTo(2L);
        assertThat(admins.listAll("audit", 10, 0)).hasSize(1);

        AdminAccount promoted = admins.updateAdmin(auditor.id(), "Lead Admin", AdminRole.ADMIN, AccountStatus.ACTIVE)
                .orElseThrow();
        assertThat(promoted.role()).isEqualTo(AdminRole.ADMIN);

        admins.savePendingTotpSecret(superAdmin.id(), "enc-pending");
        assertThat(admins.findById(superAdmin.id()).orElseThrow().totpPendingSecretEnc()).isEqualTo("enc-pending");
        admins.enableTotp(superAdmin.id(), "enc-secret", List.of("hash-code-1", "hash-code-2"));
        AdminAccount withTotp = admins.findById(superAdmin.id()).orElseThrow();
        assertThat(withTotp.totpEnabled()).isTrue();
        assertThat(withTotp.totpPendingSecretEnc()).isNull();
        assertThat(admins.consumeRecoveryCode(superAdmin.id(), "hash-code-1")).isTrue();
        assertThat(admins.consumeRecoveryCode(superAdmin.id(), "hash-code-1")).isFalse();
        admins.disableTotp(superAdmin.id());
        assertThat(admins.findById(superAdmin.id()).orElseThrow().totpEnabled()).isFalse();

        Instant now = Instant.now();
        AdminSession firstSession = adminSessions.create(
                superAdmin.id(), "Chrome", "127.0.0.1", "Mozilla/5.0", now.plusSeconds(3600));
        AdminSession secondSession = adminSessions.create(
                superAdmin.id(), "Firefox", "127.0.0.2", "Mozilla/5.0", now.plusSeconds(3600));
        assertThat(adminSessions.listActiveByAdmin(superAdmin.id(), now)).hasSize(2);

        adminSessions.touchLastSeen(firstSession.id(), now.plusSeconds(60));
        adminSessions.revokeOthers(superAdmin.id(), firstSession.id(), now);
        assertThat(adminSessions.listActiveByAdmin(superAdmin.id(), now))
                .extracting(AdminSession::id)
                .containsExactly(firstSession.id());
        adminSessions.revoke(firstSession.id(), now);
        assertThat(adminSessions.listActiveByAdmin(superAdmin.id(), now)).isEmpty();
        assertThat(adminSessions.findById(secondSession.id()).orElseThrow().isActive(now)).isFalse();
    }
}
