package app.maltese.yuki.api.auth;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.common.crypto.TotpCodec;
import app.maltese.yuki.domain.account.AdminAccount;
import app.maltese.yuki.domain.account.AdminAccountRepository;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

/**
 * Encapsulates admin TOTP secret encryption/decryption, enrollment, disabling, and recovery-code
 * verification so {@link AuthService} stays focused on session lifecycle and account auth.
 */
final class AdminTotpManager {

    private final AdminAccountRepository admins;
    private final PasswordHasher passwordHasher;
    private final JwtService jwtService;
    private final CredentialCipher cipher;
    private final Clock clock;

    AdminTotpManager(
            AdminAccountRepository admins,
            PasswordHasher passwordHasher,
            JwtService jwtService,
            CredentialCipher cipher,
            Clock clock) {
        this.admins = admins;
        this.passwordHasher = passwordHasher;
        this.jwtService = jwtService;
        this.cipher = cipher;
        this.clock = clock;
    }

    AuthService.TotpSetupView setup(UUID adminId) {
        AdminAccount admin = admins.findById(adminId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "admin account not found"));
        if (admin.totpEnabled()) {
            throw new ApiException(ErrorCode.CONFLICT, "totp is already enabled");
        }
        String secret = TotpCodec.generateSecretBase32();
        admins.savePendingTotpSecret(adminId, encryptSecret(secret));
        return new AuthService.TotpSetupView(secret, TotpCodec.buildOtpAuthUri("Yuki Admin", admin.email(), secret));
    }

    List<String> enable(UUID adminId, String code) {
        AdminAccount admin = admins.findById(adminId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "admin account not found"));
        if (admin.totpPendingSecretEnc() == null || admin.totpPendingSecretEnc().isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "totp setup has not been initiated");
        }
        String secret = decryptSecret(admin.totpPendingSecretEnc());
        if (!TotpCodec.verifyCode(secret, code, clock.instant())) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "invalid 6-digit verification code");
        }
        List<String> recoveryCodes = TotpCodec.generateRecoveryCodes(8);
        List<String> hashes = recoveryCodes.stream()
                .map(c -> jwtService.sha256Hex(TotpCodec.normalizeRecoveryCode(c)))
                .toList();
        admins.enableTotp(adminId, encryptSecret(secret), hashes);
        return recoveryCodes;
    }

    void disable(UUID adminId, String password, String code) {
        AdminAccount admin = admins.findById(adminId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "admin account not found"));
        if (!admin.totpEnabled()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "totp is not enabled");
        }
        if (password == null || !passwordHasher.verify(password, admin.passwordHash())) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "invalid password");
        }
        if (!verifyTotpOrRecovery(admin, code)) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "invalid verification code");
        }
        admins.disableTotp(adminId);
    }

    boolean verifyTotpOrRecovery(AdminAccount admin, String rawCode) {
        if (rawCode == null || rawCode.isBlank()) {
            return false;
        }
        if (admin.totpSecretEnc() != null && !admin.totpSecretEnc().isBlank()) {
            String secret = decryptSecret(admin.totpSecretEnc());
            if (TotpCodec.verifyCode(secret, rawCode, clock.instant())) {
                return true;
            }
        }
        String normalizedRecovery = TotpCodec.normalizeRecoveryCode(rawCode);
        if (normalizedRecovery.length() == 8) {
            return admins.consumeRecoveryCode(admin.id(), jwtService.sha256Hex(normalizedRecovery));
        }
        return false;
    }

    private String encryptSecret(String raw) {
        if (cipher == null) {
            return raw;
        }
        EncryptedSecret enc = cipher.encrypt(raw);
        return enc.keyVersion() + ":" + enc.ciphertext();
    }

    private String decryptSecret(String stored) {
        if (stored == null || stored.isBlank() || cipher == null) {
            return stored;
        }
        int sep = stored.indexOf(':');
        if (sep > 0) {
            return cipher.decrypt(new EncryptedSecret(stored.substring(sep + 1), stored.substring(0, sep)));
        }
        return cipher.decrypt(new EncryptedSecret(stored, "v1"));
    }
}
