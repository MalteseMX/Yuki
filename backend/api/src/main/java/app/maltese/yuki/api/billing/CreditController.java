package app.maltese.yuki.api.billing;

import app.maltese.yuki.api.auth.AccessLevel;
import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.RequireAuth;
import app.maltese.yuki.domain.billing.CreditAccount;
import app.maltese.yuki.domain.billing.CreditLedgerEntry;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public final class CreditController {

    private final CreditBillingService billingService;

    public CreditController(CreditBillingService billingService) {
        this.billingService = billingService;
    }

    public record CreditAccountView(
            UUID userId,
            long balanceUsdMicros,
            long reservedUsdMicros,
            long availableUsdMicros,
            String status,
            String frozenReason,
            Instant frozenAt,
            Instant updatedAt
    ) {
        public static CreditAccountView from(CreditAccount a) {
            return new CreditAccountView(
                    a.userId(),
                    a.balance().micros(),
                    a.reserved().micros(),
                    a.available().micros(),
                    a.status().wireValue(),
                    a.frozenReason(),
                    a.frozenAt(),
                    a.updatedAt());
        }
    }

    public record CreditLedgerEntryView(
            long id,
            UUID userId,
            long deltaUsdMicros,
            long balanceAfterUsdMicros,
            String kind,
            String reason,
            String referenceType,
            String referenceId,
            Long reversesEntryId,
            Instant createdAt,
            UUID assistantId,
            String sourceType,
            String productKey,
            JsonNode usageLines
    ) {
        static CreditLedgerEntryView from(CreditLedgerEntry e, ObjectMapper mapper) {
            JsonNode lines;
            try {
                lines = mapper.readTree(e.usageLinesJson().raw());
            } catch (RuntimeException ex) {
                lines = mapper.createArrayNode();
            }
            return new CreditLedgerEntryView(
                    e.id(),
                    e.userId(),
                    e.delta().micros(),
                    e.balanceAfter().micros(),
                    e.kind().wireValue(),
                    e.reason(),
                    e.referenceType(),
                    e.referenceId(),
                    e.reversesEntryId(),
                    e.createdAt(),
                    e.assistantId(),
                    e.sourceType().wireValue(),
                    e.productKey(),
                    lines);
        }
    }

    public record CreditDailyBucket(
            String date,
            long spendUsdMicros,
            long totalTokens,
            long inputTokens,
            long cachedInputTokens,
            long outputTokens,
            long sandboxSeconds,
            long searchCalls
    ) {
    }

    public record CreditMonthlySummaryTotals(
            long spendUsdMicros,
            long totalTokens,
            long inputTokens,
            long cachedInputTokens,
            long outputTokens,
            long sandboxSeconds,
            long searchCalls
    ) {
    }

    public record CreditMonthlySummaryView(
            String month,
            CreditAccountView account,
            CreditMonthlySummaryTotals totals,
            List<CreditDailyBucket> days
    ) {
    }

    public record AdjustCreditRequest(
            @NotBlank String idempotencyKey,
            long deltaUsdMicros,
            String reason
    ) {
    }

    @GetMapping("/credits/account")
    @RequireAuth(AccessLevel.USER)
    public CreditAccountView getMyAccount(AuthPrincipal principal) {
        return billingService.getAccount(principal.subjectId());
    }

    @GetMapping("/credits/ledger")
    @RequireAuth(AccessLevel.USER)
    public Map<String, List<CreditLedgerEntryView>> listLedger(
            AuthPrincipal principal,
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "beforeId", required = false) Long beforeId,
            @RequestParam(value = "limit", defaultValue = "30") int limit) {
        return Map.of("items", billingService.listLedger(principal.subjectId(), category, beforeId, limit));
    }

    @GetMapping("/credits/summary")
    @RequireAuth(AccessLevel.USER)
    public CreditMonthlySummaryView getSummary(
            AuthPrincipal principal,
            @RequestParam(value = "month", required = false) String monthRaw,
            @RequestParam(value = "tzOffset", defaultValue = "0") int tzOffsetMinutes) {
        return billingService.getMonthlySummary(principal.subjectId(), monthRaw, tzOffsetMinutes);
    }

    @PostMapping("/admin/credits/{userId}/adjust")
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public CreditAccountView adminAdjust(
            AuthPrincipal admin,
            @PathVariable UUID userId,
            @Valid @RequestBody AdjustCreditRequest body) {
        return billingService.adminAdjust(
                admin.subjectId(),
                userId,
                body.idempotencyKey(),
                body.deltaUsdMicros(),
                body.reason());
    }
}
