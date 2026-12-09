package app.maltese.yuki.api.billing;

import app.maltese.yuki.agent.billing.CreditService;
import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.domain.billing.CreditAccount;
import app.maltese.yuki.domain.billing.CreditLedgerEntry;
import app.maltese.yuki.domain.billing.CreditLedgerKind;
import app.maltese.yuki.domain.billing.CreditRepository;
import app.maltese.yuki.domain.billing.CreditSourceType;
import app.maltese.yuki.domain.shared.Money;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public final class CreditController {

    private final AuthService authService;
    private final CreditService creditService;
    private final CreditRepository creditRepository;
    private final ObjectMapper mapper;

    public CreditController(
            AuthService authService,
            CreditService creditService,
            CreditRepository creditRepository,
            ObjectMapper mapper) {
        this.authService = authService;
        this.creditService = creditService;
        this.creditRepository = creditRepository;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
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
    public CreditAccountView getMyAccount(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        CreditAccount account = creditService.getOrCreateAccount(principal.subjectId());
        return CreditAccountView.from(account);
    }

    @GetMapping("/credits/ledger")
    public Map<String, List<CreditLedgerEntryView>> listLedger(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "beforeId", required = false) Long beforeId,
            @RequestParam(value = "limit", defaultValue = "30") int limit) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        CreditSourceType sourceFilter = parseSourceFilter(category);
        int boundedLimit = Math.max(1, Math.min(200, limit));
        List<CreditLedgerEntryView> items = creditRepository
                .listLedger(principal.subjectId(), sourceFilter, beforeId, boundedLimit)
                .stream()
                .map(e -> CreditLedgerEntryView.from(e, mapper))
                .toList();
        return Map.of("items", items);
    }

    @GetMapping("/credits/summary")
    public CreditMonthlySummaryView getSummary(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestParam(value = "month", required = false) String monthRaw,
            @RequestParam(value = "tzOffset", defaultValue = "0") int tzOffsetMinutes) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        ZoneOffset offset = ZoneOffset.ofTotalSeconds(Math.max(-14 * 3600, Math.min(14 * 3600, tzOffsetMinutes * 60)));
        YearMonth ym = (monthRaw == null || monthRaw.isBlank())
                ? YearMonth.now(offset)
                : YearMonth.parse(monthRaw.trim());

        CreditAccount account = creditService.getOrCreateAccount(principal.subjectId());
        List<CreditLedgerEntry> entries = creditRepository.listLedger(principal.subjectId(), null, null, 500);

        Map<LocalDate, long[]> buckets = new LinkedHashMap<>();
        for (int day = 1; day <= ym.lengthOfMonth(); day++) {
            buckets.put(ym.atDay(day), new long[7]);
        }

        long[] totals = new long[7];
        for (CreditLedgerEntry entry : entries) {
            if (entry.kind() != CreditLedgerKind.USAGE || entry.delta().micros() >= 0) {
                continue;
            }
            LocalDate localDate = entry.createdAt().atOffset(offset).toLocalDate();
            long[] dayAcc = buckets.get(localDate);
            if (dayAcc == null) {
                continue;
            }
            long spend = -entry.delta().micros();
            dayAcc[0] += spend;
            totals[0] += spend;

            try {
                JsonNode lines = mapper.readTree(entry.usageLinesJson().raw());
                if (lines.isArray()) {
                    for (JsonNode line : lines) {
                        String meter = line.has("meter") ? line.get("meter").asString() : "";
                        long qty = line.has("quantity") ? line.get("quantity").asLong() : 0L;
                        switch (meter) {
                            case "input_tokens" -> {
                                dayAcc[2] += qty;
                                dayAcc[1] += qty;
                                totals[2] += qty;
                                totals[1] += qty;
                            }
                            case "cached_input_tokens" -> {
                                dayAcc[3] += qty;
                                dayAcc[1] += qty;
                                totals[3] += qty;
                                totals[1] += qty;
                            }
                            case "output_tokens" -> {
                                dayAcc[4] += qty;
                                dayAcc[1] += qty;
                                totals[4] += qty;
                                totals[1] += qty;
                            }
                            case "sandbox_seconds" -> {
                                dayAcc[5] += qty;
                                totals[5] += qty;
                            }
                            case "search_calls" -> {
                                dayAcc[6] += qty;
                                totals[6] += qty;
                            }
                            default -> {
                            }
                        }
                    }
                }
            } catch (RuntimeException ignored) {
            }
        }

        List<CreditDailyBucket> days = new ArrayList<>(buckets.size());
        for (Map.Entry<LocalDate, long[]> e : buckets.entrySet()) {
            long[] a = e.getValue();
            days.add(new CreditDailyBucket(e.getKey().toString(), a[0], a[1], a[2], a[3], a[4], a[5], a[6]));
        }

        return new CreditMonthlySummaryView(
                ym.toString(),
                CreditAccountView.from(account),
                new CreditMonthlySummaryTotals(totals[0], totals[1], totals[2], totals[3], totals[4], totals[5], totals[6]),
                days);
    }

    @PostMapping("/admin/credits/{userId}/adjust")
    public CreditAccountView adminAdjust(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID userId,
            @Valid @RequestBody AdjustCreditRequest body) {
        AuthPrincipal admin = authService.requireAdmin(authHeader);
        String reason = (body.reason() == null || body.reason().isBlank())
                ? "admin adjustment by " + admin.subjectId()
                : body.reason().trim();
        CreditLedgerKind kind = body.deltaUsdMicros() >= 0 ? CreditLedgerKind.GRANT : CreditLedgerKind.ADJUSTMENT;
        CreditAccount updated = creditService.adjust(
                userId,
                body.idempotencyKey(),
                kind,
                reason,
                Money.ofMicros(body.deltaUsdMicros()),
                "[]");
        return CreditAccountView.from(updated);
    }

    private static CreditSourceType parseSourceFilter(String category) {
        if (category == null || category.isBlank()) {
            return null;
        }
        String norm = category.trim().toLowerCase(Locale.ROOT);
        try {
            return CreditSourceType.fromWire(norm);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
