package app.maltese.yuki.api.billing;

import app.maltese.yuki.domain.billing.CreditService;
import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.audit.NewAuditEvent;
import app.maltese.yuki.domain.billing.CreditAccount;
import app.maltese.yuki.domain.billing.CreditLedgerEntry;
import app.maltese.yuki.domain.billing.CreditLedgerKind;
import app.maltese.yuki.domain.billing.CreditRepository;
import app.maltese.yuki.domain.billing.CreditSourceType;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.Money;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

/**
 * Application service for credit account queries, paginated ledger browsing, monthly usage
 * aggregation (supporting both consolidated {@code llm_tokens} and per-meter usage lines),
 * and audited admin adjustments.
 */
public final class CreditBillingService {

    private static final Logger log = LoggerFactory.getLogger(CreditBillingService.class);

    private static final int SUMMARY_PAGE_SIZE = 200;
    private static final int SUMMARY_MAX_PAGES = 50;

    private final CreditService creditService;
    private final CreditRepository creditRepository;
    private final AuditEventRepository auditEventRepository;
    private final ObjectMapper mapper;

    public CreditBillingService(
            CreditService creditService,
            CreditRepository creditRepository,
            AuditEventRepository auditEventRepository,
            ObjectMapper mapper) {
        this.creditService = DomainPreconditions.requireNonNull(creditService, "creditService");
        this.creditRepository = DomainPreconditions.requireNonNull(creditRepository, "creditRepository");
        this.auditEventRepository = auditEventRepository;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    public CreditController.CreditAccountView getAccount(UUID userId) {
        return CreditController.CreditAccountView.from(creditService.getOrCreateAccount(userId));
    }

    public List<CreditController.CreditLedgerEntryView> listLedger(
            UUID userId,
            String category,
            Long beforeId,
            int limit) {
        CreditSourceType sourceFilter = parseSourceFilter(category);
        int boundedLimit = Math.max(1, Math.min(200, limit));
        return creditRepository
                .listLedger(userId, sourceFilter, beforeId, boundedLimit)
                .stream()
                .map(entry -> CreditController.CreditLedgerEntryView.from(entry, mapper))
                .toList();
    }

    public CreditController.CreditMonthlySummaryView getMonthlySummary(
            UUID userId,
            String monthRaw,
            int tzOffsetMinutes) {
        ZoneOffset offset = ZoneOffset.ofTotalSeconds(
                Math.max(-14 * 3600, Math.min(14 * 3600, tzOffsetMinutes * 60)));
        YearMonth ym = (monthRaw == null || monthRaw.isBlank())
                ? YearMonth.now(offset)
                : YearMonth.parse(monthRaw.trim());

        Instant monthStart = ym.atDay(1).atStartOfDay(offset).toInstant();
        Instant monthEndExclusive = ym.plusMonths(1).atDay(1).atStartOfDay(offset).toInstant();

        CreditAccount account = creditService.getOrCreateAccount(userId);
        Map<LocalDate, UsageAccumulator> buckets = new LinkedHashMap<>();
        for (int day = 1; day <= ym.lengthOfMonth(); day++) {
            buckets.put(ym.atDay(day), new UsageAccumulator());
        }
        UsageAccumulator totals = new UsageAccumulator();

        Long beforeId = null;
        for (int page = 0; page < SUMMARY_MAX_PAGES; page++) {
            List<CreditLedgerEntry> entries = creditRepository.listLedger(userId, null, beforeId, SUMMARY_PAGE_SIZE);
            if (entries.isEmpty()) {
                break;
            }
            boolean reachedBeforeMonth = false;
            for (CreditLedgerEntry entry : entries) {
                Instant createdAt = entry.createdAt();
                if (createdAt.isBefore(monthStart)) {
                    reachedBeforeMonth = true;
                    break;
                }
                if (!createdAt.isBefore(monthEndExclusive)) {
                    continue;
                }
                if (entry.kind() != CreditLedgerKind.USAGE || entry.delta().micros() >= 0) {
                    continue;
                }
                LocalDate localDate = createdAt.atOffset(offset).toLocalDate();
                UsageAccumulator dayAcc = buckets.get(localDate);
                if (dayAcc == null) {
                    continue;
                }
                long spend = -entry.delta().micros();
                dayAcc.spendUsdMicros += spend;
                totals.spendUsdMicros += spend;
                accumulateUsageLines(entry.usageLinesJson().raw(), dayAcc, totals);
            }
            if (reachedBeforeMonth || entries.size() < SUMMARY_PAGE_SIZE) {
                break;
            }
            beforeId = entries.get(entries.size() - 1).id();
        }

        List<CreditController.CreditDailyBucket> days = new ArrayList<>(buckets.size());
        for (Map.Entry<LocalDate, UsageAccumulator> e : buckets.entrySet()) {
            days.add(e.getValue().toDailyBucket(e.getKey().toString()));
        }
        return new CreditController.CreditMonthlySummaryView(
                ym.toString(),
                CreditController.CreditAccountView.from(account),
                totals.toTotals(),
                days);
    }

    public CreditController.CreditAccountView adminAdjust(
            UUID adminId,
            UUID userId,
            String idempotencyKey,
            long deltaUsdMicros,
            String rawReason) {
        String reason = (rawReason == null || rawReason.isBlank())
                ? "admin adjustment by " + adminId
                : rawReason.trim();
        CreditLedgerKind kind = deltaUsdMicros >= 0 ? CreditLedgerKind.GRANT : CreditLedgerKind.ADJUSTMENT;
        CreditAccount updated = creditService.adjust(
                userId,
                idempotencyKey,
                kind,
                reason,
                Money.ofMicros(deltaUsdMicros),
                "[]");
        recordAdminAudit(adminId, userId, idempotencyKey, deltaUsdMicros, kind.wireValue(), reason);
        return CreditController.CreditAccountView.from(updated);
    }

    private void accumulateUsageLines(String rawJson, UsageAccumulator dayAcc, UsageAccumulator totals) {
        if (rawJson == null || rawJson.isBlank()) {
            return;
        }
        try {
            JsonNode lines = mapper.readTree(rawJson);
            if (!lines.isArray()) {
                return;
            }
            for (JsonNode line : lines) {
                String meter = line.has("meter") ? line.get("meter").asString() : "";
                long qty = line.has("quantity") ? line.get("quantity").asLong() : 0L;
                switch (meter) {
                    case "llm_tokens" -> {
                        JsonNode dims = line.get("dimensions");
                        long input = readLongField(dims, "inputTokens");
                        long cached = readLongField(dims, "cachedInputTokens");
                        long output = readLongField(dims, "outputTokens");
                        long effectiveTotal = qty > 0 ? qty : (input + output);
                        dayAcc.addLlmTokens(effectiveTotal, input, cached, output);
                        totals.addLlmTokens(effectiveTotal, input, cached, output);
                    }
                    case "input_tokens" -> {
                        dayAcc.addLlmTokens(qty, qty, 0L, 0L);
                        totals.addLlmTokens(qty, qty, 0L, 0L);
                    }
                    case "cached_input_tokens" -> {
                        dayAcc.addLlmTokens(qty, 0L, qty, 0L);
                        totals.addLlmTokens(qty, 0L, qty, 0L);
                    }
                    case "output_tokens" -> {
                        dayAcc.addLlmTokens(qty, 0L, 0L, qty);
                        totals.addLlmTokens(qty, 0L, 0L, qty);
                    }
                    case "sandbox_seconds" -> {
                        dayAcc.sandboxSeconds += qty;
                        totals.sandboxSeconds += qty;
                    }
                    case "search_calls" -> {
                        dayAcc.searchCalls += qty;
                        totals.searchCalls += qty;
                    }
                    default -> {
                    }
                }
            }
        } catch (RuntimeException ex) {
            log.warn("Failed to parse credit ledger usageLinesJson: {}", ex.getMessage());
        }
    }

    private static long readLongField(JsonNode node, String field) {
        if (node == null || !node.has(field) || !node.get(field).isNumber()) {
            return 0L;
        }
        return Math.max(0L, node.get(field).asLong());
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

    private void recordAdminAudit(
            UUID adminId, UUID userId, String idempotencyKey, long deltaUsdMicros, String kind, String reason) {
        if (auditEventRepository == null) {
            return;
        }
        try {
            auditEventRepository.record(new NewAuditEvent(
                    UuidV7.next(),
                    userId,
                    "admin",
                    adminId == null ? "" : adminId.toString(),
                    "admin_credits",
                    "credit_adjust",
                    "high",
                    "success",
                    "credit_account",
                    userId.toString(),
                    mapper.writeValueAsString(Map.of(
                            "idempotencyKey", idempotencyKey,
                            "deltaUsdMicros", deltaUsdMicros,
                            "kind", kind,
                            "reason", reason))));
        } catch (RuntimeException ex) {
            log.warn("Failed to record admin credit adjust audit userId={}: {}", userId, ex.getMessage());
        }
    }

    private static final class UsageAccumulator {
        long spendUsdMicros;
        long totalTokens;
        long inputTokens;
        long cachedInputTokens;
        long outputTokens;
        long sandboxSeconds;
        long searchCalls;

        void addLlmTokens(long total, long input, long cached, long output) {
            this.totalTokens += total;
            this.inputTokens += input;
            this.cachedInputTokens += cached;
            this.outputTokens += output;
        }

        CreditController.CreditDailyBucket toDailyBucket(String date) {
            return new CreditController.CreditDailyBucket(
                    date, spendUsdMicros, totalTokens, inputTokens, cachedInputTokens,
                    outputTokens, sandboxSeconds, searchCalls);
        }

        CreditController.CreditMonthlySummaryTotals toTotals() {
            return new CreditController.CreditMonthlySummaryTotals(
                    spendUsdMicros, totalTokens, inputTokens, cachedInputTokens,
                    outputTokens, sandboxSeconds, searchCalls);
        }
    }
}
