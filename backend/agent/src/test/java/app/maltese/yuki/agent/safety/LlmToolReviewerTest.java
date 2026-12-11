package app.maltese.yuki.agent.safety;

import app.maltese.yuki.domain.llm.LlmClient;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.llm.LlmRequest;
import app.maltese.yuki.domain.llm.LlmResponse;
import app.maltese.yuki.domain.shared.TokenUsage;
import app.maltese.yuki.domain.tool.ReviewDecisionType;
import app.maltese.yuki.domain.tool.RiskLevel;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolReviewer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LlmToolReviewerTest {

    private ToolExecContext sampleContext() {
        UUID runId = UUID.randomUUID();
        return new ToolExecContext(
                UUID.randomUUID(), UUID.randomUUID(), runId, runId,
                0, 1, 1, UUID.randomUUID(), "main", "Check my subscription settings");
    }

    @Test
    void reviewerEscalatesSensitiveOperationsAndIsolatesContext() {
        LlmClient llm = mock(LlmClient.class);
        when(llm.streamResponse(any(), any())).thenReturn(new LlmResponse(
                "resp_1",
                List.of(LlmInputItem.assistantText("msg_1", """
                        {"decision":"escalate_to_user","riskLevel":"critical","reason":"Irreversible account deletion","userSummary":"Delete your account permanently on example.com"}
                        """)),
                TokenUsage.ZERO, 10L, 50L));

        LlmToolReviewer reviewer = new LlmToolReviewer(llm, "gpt-4.1-mini", new ObjectMapper());
        ToolReviewer.ReviewDecision decision = reviewer.review(
                sampleContext(), "mcp__browser__click", "{\"button\":\"Delete Account\"}");

        assertThat(decision.decision()).isEqualTo(ReviewDecisionType.ESCALATE_TO_USER);
        assertThat(decision.escalateToUser()).isTrue();
        assertThat(decision.riskLevel()).isEqualTo(RiskLevel.CRITICAL);
        assertThat(decision.userSummary()).contains("Delete your account");

        ArgumentCaptor<LlmRequest> reqCap = ArgumentCaptor.forClass(LlmRequest.class);
        verify(llm).streamResponse(reqCap.capture(), any());
        assertThat(reqCap.getValue().input()).hasSize(1);
        assertThat(reqCap.getValue().tools()).isEmpty();
        assertThat(reqCap.getValue().billable()).isFalse();
    }

    @Test
    void reviewerFailsClosedOnMalformedOutputOrUpstreamException() {
        LlmClient llm = mock(LlmClient.class);
        when(llm.streamResponse(any(), any()))
                .thenReturn(new LlmResponse("r2",
                        List.of(LlmInputItem.assistantText("msg_2", "not valid json")), TokenUsage.ZERO, 5L, 20L))
                .thenThrow(new RuntimeException("upstream timeout"));

        LlmToolReviewer reviewer = new LlmToolReviewer(llm, "gpt-4.1-mini", new ObjectMapper());

        ToolReviewer.ReviewDecision malformed = reviewer.review(sampleContext(), "run_code", "{}");
        assertThat(malformed.allow()).isFalse();
        assertThat(malformed.decision()).isEqualTo(ReviewDecisionType.DENY);

        ToolReviewer.ReviewDecision failed = reviewer.review(sampleContext(), "run_code", "{}");
        assertThat(failed.allow()).isFalse();
        assertThat(failed.reason()).contains("fail-closed");
    }
}
