package app.maltese.yuki.api.billing;

import app.maltese.yuki.domain.billing.CreditService;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.audit.NewAuditEvent;
import app.maltese.yuki.domain.billing.CreditAccount;
import app.maltese.yuki.domain.billing.CreditAccountStatus;
import app.maltese.yuki.domain.billing.CreditLedgerEntry;
import app.maltese.yuki.domain.billing.CreditLedgerKind;
import app.maltese.yuki.domain.billing.CreditRepository;
import app.maltese.yuki.domain.billing.CreditSourceType;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.shared.Money;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CreditBillingServiceTest {

    @Test
    void aggregatesConsolidatedLlmTokensAndLegacyMetersAndRecordsAdminAdjustAudit() {
        UUID userId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        CreditService creditService = mock(CreditService.class);
        CreditRepository creditRepository = mock(CreditRepository.class);
        AuditEventRepository auditRepo = mock(AuditEventRepository.class);
        ObjectMapper mapper = new ObjectMapper();

        CreditAccount account = new CreditAccount(
                userId, Money.ofMicros(5_000_000), Money.ofMicros(0),
                CreditAccountStatus.ACTIVE, "", null, Instant.parse("2026-12-10T00:00:00Z"));
        when(creditService.getOrCreateAccount(userId)).thenReturn(account);

        CreditLedgerEntry consolidatedLlm = new CreditLedgerEntry(
                20L, userId, null, null, "k1", CreditLedgerKind.USAGE, CreditSourceType.LLM,
                "gpt-5.4", "llm", "run", "r1", null, true,
                Money.ofMicros(-12_000), Money.ofMicros(4_988_000),
                new JsonObject("""
                        [{"meter":"llm_tokens","quantity":1500,"dimensions":{"inputTokens":1000,"cachedInputTokens":200,"outputTokens":300}}]
                        """),
                Instant.parse("2026-12-05T10:00:00Z"));
        CreditLedgerEntry legacyMeters = new CreditLedgerEntry(
                10L, userId, null, null, "k2", CreditLedgerKind.USAGE, CreditSourceType.SEARCH,
                "tavily", "tools", "run", "r2", null, true,
                Money.ofMicros(-3_000), Money.ofMicros(4_997_000),
                new JsonObject("""
                        [{"meter":"search_calls","quantity":2},{"meter":"sandbox_seconds","quantity":45},{"meter":"llm_tokens","quantity":500}]
                        """),
                Instant.parse("2026-12-05T12:00:00Z"));
        when(creditRepository.listLedger(eq(userId), eq(null), eq(null), eq(200)))
                .thenReturn(List.of(consolidatedLlm, legacyMeters));

        CreditBillingService service = new CreditBillingService(creditService, creditRepository, auditRepo, mapper);
        CreditController.CreditMonthlySummaryView summary = service.getMonthlySummary(userId, "2026-12", 0);

        assertThat(summary.totals().spendUsdMicros()).isEqualTo(15_000L);
        assertThat(summary.totals().totalTokens()).isEqualTo(2_000L);
        assertThat(summary.totals().inputTokens()).isEqualTo(1_000L);
        assertThat(summary.totals().cachedInputTokens()).isEqualTo(200L);
        assertThat(summary.totals().outputTokens()).isEqualTo(300L);
        assertThat(summary.totals().sandboxSeconds()).isEqualTo(45L);
        assertThat(summary.totals().searchCalls()).isEqualTo(2L);

        when(creditService.adjust(eq(userId), eq("idem-1"), eq(CreditLedgerKind.GRANT),
                eq("promo"), eq(Money.ofMicros(1_000_000)), eq("[]"))).thenReturn(account);
        service.adminAdjust(adminId, userId, "idem-1", 1_000_000L, "promo");

        ArgumentCaptor<NewAuditEvent> auditCaptor = ArgumentCaptor.forClass(NewAuditEvent.class);
        verify(auditRepo).record(auditCaptor.capture());
        assertThat(auditCaptor.getValue().action()).isEqualTo("credit_adjust");
        assertThat(auditCaptor.getValue().actorId()).isEqualTo(adminId.toString());
    }
}
