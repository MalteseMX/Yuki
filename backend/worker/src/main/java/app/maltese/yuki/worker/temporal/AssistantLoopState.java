package app.maltese.yuki.worker.temporal;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Serializable Temporal workflow state carried across 80-step {@code ContinueAsNew} boundaries.
 */
public class AssistantLoopState {

    public static final int DEFAULT_STEPS_BEFORE_CONTINUE_AS_NEW = 80;
    public static final long DEFAULT_IDLE_HIBERNATION_SECONDS = 15L * 60L;

    public String userId;
    public String assistantId;
    public String activeRunId;
    public String activeTriggerType;
    public String activeGoal;
    public String activeScheduleNotice;
    public int stepNo;
    public int toolCallsExecuted;
    public List<AssistantMessageSignal> pendingRuns = new ArrayList<>();
    public List<String> pendingSteering = new ArrayList<>();
    public List<String> cancelledPendingRunIds = new ArrayList<>();
    public Map<String, ApprovalDecisionSignal> pendingApprovalDecisions = new LinkedHashMap<>();
    public String cancelRequestedRunId;
    public boolean compactRequested;
    public int stepsBeforeContinueAsNew = DEFAULT_STEPS_BEFORE_CONTINUE_AS_NEW;
    public long idleHibernationSeconds = DEFAULT_IDLE_HIBERNATION_SECONDS;

    public AssistantLoopState() {
    }

    public static AssistantLoopState initial(String userId, String assistantId) {
        AssistantLoopState state = new AssistantLoopState();
        state.userId = userId;
        state.assistantId = assistantId;
        return state;
    }
}
