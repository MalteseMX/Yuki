package app.maltese.yuki.agent.billing;

import app.maltese.yuki.common.crypto.TokenEstimator;
import app.maltese.yuki.domain.billing.CreditReservation;
import app.maltese.yuki.domain.billing.CreditService;
import app.maltese.yuki.domain.llm.LlmClient;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.llm.LlmRequest;
import app.maltese.yuki.domain.llm.LlmResponse;
import app.maltese.yuki.domain.llm.LlmStreamListener;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@link LlmClient} decorator enforcing TCC credit reservation before billable upstream LLM calls,
 * exact micro-USD settlement upon completion, and immediate release on upstream failure.
 */
public final class BillingLlmClient implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(BillingLlmClient.class);

    private final LlmClient delegate;
    private final CreditService creditService;
    private final ObjectMapper mapper;

    public BillingLlmClient(LlmClient delegate, CreditService creditService, ObjectMapper mapper) {
        this.delegate = DomainPreconditions.requireNonNull(delegate, "delegate");
        this.creditService = DomainPreconditions.requireNonNull(creditService, "creditService");
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    @Override
    public LlmResponse streamResponse(LlmRequest request, LlmStreamListener listener) {
        DomainPreconditions.requireNonNull(request, "request");
        if (!request.billable()) {
            return delegate.streamResponse(request, listener);
        }
        if (request.userId() == null) {
            throw new IllegalArgumentException("billable LLM request requires userId");
        }

        long estimatedInput = estimateInputTokens(request);
        long estimatedOutput = request.maxOutputTokens() > 0
                ? Math.min(4096L, request.maxOutputTokens())
                : 1024L;

        String reserveKey = "llm:reserve:" + request.idempotencyKey();
        CreditReservation reservation = creditService.reserveForLlm(
                request.userId(),
                request.assistantId(),
                reserveKey,
                request.runId(),
                request.model(),
                estimatedInput,
                estimatedOutput);

        LlmResponse response;
        try {
            response = delegate.streamResponse(request, listener);
        } catch (RuntimeException ex) {
            try {
                creditService.releaseReservation(reservation.id());
            } catch (RuntimeException releaseEx) {
                log.error("Failed to release credit reservation {} after LLM failure", reservation.id(), releaseEx);
            }
            throw ex;
        }

        Map<String, Object> usageLine = new LinkedHashMap<>();
        usageLine.put("meter", "llm_tokens");
        usageLine.put("quantity", response.usage().totalTokens());
        usageLine.put("unitSize", 1_000_000L);
        usageLine.put("usdMicrosPerUnit", 0L);
        usageLine.put("usdMicros", creditService.calculateActualCost(request.model(), response.usage()).micros());
        usageLine.put("dimensions", Map.of(
                "modelId", request.model(),
                "responseId", response.responseId() == null ? "" : response.responseId(),
                "inputTokens", response.usage().inputTokens(),
                "cachedInputTokens", response.usage().cachedTokens(),
                "outputTokens", response.usage().outputTokens()));
        String usageLinesJson = mapper.writeValueAsString(List.of(usageLine));

        creditService.settleLlm(
                reservation.id(),
                "llm:settle:" + request.idempotencyKey(),
                request.billingSource(),
                request.model(),
                response.usage(),
                usageLinesJson);
        return response;
    }

    private static long estimateInputTokens(LlmRequest req) {
        long sum = TokenEstimator.estimateText(req.instructions());
        for (LlmInputItem item : req.input()) {
            for (var p : item.content()) {
                sum += TokenEstimator.estimateText(p.text());
            }
            sum += TokenEstimator.estimateText(item.arguments());
            sum += TokenEstimator.estimateText(item.output());
        }
        return Math.max(1L, sum);
    }
}
