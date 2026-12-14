package app.maltese.yuki.domain.admin;

/**
 * Real-time operational counters queried from PostgreSQL for the admin overview dashboard.
 */
public record AdminOperationalStats(
        long totalUsers,
        long activeUsers,
        long suspendedUsers,
        long totalAssistants,
        long totalCreditBalanceMicros,
        long frozenCreditAccounts,
        long runningRuns,
        long forceStoppedRuns,
        long pendingApprovals
) {
    public static final AdminOperationalStats ZERO =
            new AdminOperationalStats(0, 0, 0, 0, 0, 0, 0, 0, 0);
}
