package app.maltese.yuki.api.auth;

import java.util.Locale;
import java.util.Set;

/**
 * Email normalization (to thwart Gmail dot/plus-alias farming) and disposable domain filtering
 * for registration anti-abuse.
 */
final class EmailHygiene {

    private static final Set<String> DISPOSABLE_DOMAINS = Set.of(
            "10minutemail.com",
            "10minutemail.net",
            "10minutemail.org",
            "20minutemail.com",
            "burnermail.io",
            "dispostable.com",
            "dropmail.me",
            "emailondeck.com",
            "fakeinbox.com",
            "getairmail.com",
            "getnada.com",
            "guerrillamail.biz",
            "guerrillamail.com",
            "guerrillamail.de",
            "guerrillamail.info",
            "guerrillamail.net",
            "guerrillamail.org",
            "guerrillamailblock.com",
            "harakirimail.com",
            "inboxbear.com",
            "linshi-email.com",
            "linshiyouxiang.net",
            "mailcatch.com",
            "maildrop.cc",
            "mailinator.com",
            "mailinator.net",
            "mailnesia.com",
            "mintemail.com",
            "moakt.cc",
            "moakt.co",
            "moakt.com",
            "mohmal.com",
            "mytemp.email",
            "nada.email",
            "sharklasers.com",
            "snapmail.cc",
            "spam4.me",
            "spamgourmet.com",
            "temp-mail.io",
            "temp-mail.org",
            "tempmail.com",
            "tempmail.dev",
            "tempmail.net",
            "tempmailo.com",
            "throwawaymail.com",
            "tmpmail.net",
            "tmpmail.org",
            "trashmail.com",
            "trashmail.de",
            "trashmail.net",
            "trashmail.org",
            "yopmail.com",
            "yopmail.fr",
            "yopmail.net"
    );

    private EmailHygiene() {
    }

    /**
     * Canonicalizes an email address for anti-abuse rate limiting:
     * lowercases, strips {@code +tag} subaddressing, and collapses dots in Gmail local parts.
     */
    static String normalizeForRateLimit(String rawEmail) {
        if (rawEmail == null) {
            return "";
        }
        String trimmed = rawEmail.trim().toLowerCase(Locale.ROOT);
        int at = trimmed.lastIndexOf('@');
        if (at <= 0 || at == trimmed.length() - 1) {
            return trimmed;
        }
        String local = trimmed.substring(0, at);
        String domain = trimmed.substring(at + 1);
        int plus = local.indexOf('+');
        if (plus > 0) {
            local = local.substring(0, plus);
        }
        if ("gmail.com".equals(domain) || "googlemail.com".equals(domain)) {
            local = local.replace(".", "");
            domain = "gmail.com";
        }
        return local + "@" + domain;
    }

    /**
     * Returns {@code true} if the email domain (or any parent domain) is a known throwaway/disposable provider.
     */
    static boolean isDisposableEmail(String rawEmail) {
        if (rawEmail == null) {
            return false;
        }
        String trimmed = rawEmail.trim().toLowerCase(Locale.ROOT);
        int at = trimmed.lastIndexOf('@');
        if (at <= 0 || at == trimmed.length() - 1) {
            return false;
        }
        String domain = trimmed.substring(at + 1);
        if (DISPOSABLE_DOMAINS.contains(domain)) {
            return true;
        }
        int dot = domain.indexOf('.');
        while (dot > 0 && dot < domain.length() - 1) {
            domain = domain.substring(dot + 1);
            if (DISPOSABLE_DOMAINS.contains(domain)) {
                return true;
            }
            dot = domain.indexOf('.');
        }
        return false;
    }
}
