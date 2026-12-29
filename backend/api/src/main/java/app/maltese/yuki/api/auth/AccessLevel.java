package app.maltese.yuki.api.auth;

/**
 * Declarative authentication and RBAC levels enforced by {@link AuthInterceptor}.
 */
public enum AccessLevel {
    /** Explicitly public endpoint (bypasses default {@code /api/v1/admin/**} guard, e.g. admin login). */
    PUBLIC,
    /** Any authenticated user or admin bearer session. */
    USER,
    /** Any authenticated admin role ({@code super_admin}, {@code admin}, {@code auditor}). */
    ADMIN_READ,
    /** Admin with write privileges ({@code super_admin}, {@code admin}); rejects read-only {@code auditor}. */
    ADMIN_WRITE,
    /** Strictly {@code super_admin}. */
    SUPER_ADMIN
}
