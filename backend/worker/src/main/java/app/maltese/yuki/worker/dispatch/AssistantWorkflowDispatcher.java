package app.maltese.yuki.worker.dispatch;

import app.maltese.yuki.worker.temporal.ApprovalDecisionSignal;
import app.maltese.yuki.worker.temporal.AssistantMessageSignal;

import java.util.UUID;

/**
 * Seam between Kafka dispatch consumer and Temporal workflow client for {@code assistant-loop:{uid}:{assistantId}}.
 */
public interface AssistantWorkflowDispatcher {

    void signalWithStartMessage(UUID userId, UUID assistantId, AssistantMessageSignal signal);

    void signalCancel(UUID userId, UUID assistantId, UUID runId);

    void signalCompact(UUID userId, UUID assistantId);

    void signalApprovalDecision(UUID userId, UUID assistantId, ApprovalDecisionSignal decision);

    default void signalSteering(UUID userId, UUID assistantId, String text) {
    }
}
