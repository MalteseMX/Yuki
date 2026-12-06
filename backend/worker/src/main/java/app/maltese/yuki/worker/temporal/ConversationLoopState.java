package app.maltese.yuki.worker.temporal;

import java.util.ArrayList;
import java.util.List;

/**
 * Serializable Temporal workflow state carried across 80-step {@code ContinueAsNew} boundaries.
 */
public class ConversationLoopState {

    public static final int DEFAULT_STEPS_BEFORE_CONTINUE_AS_NEW = 80;
    public static final long DEFAULT_IDLE_HIBERNATION_SECONDS = 15L * 60L;

    public String userId;
    public String conversationId;
    public String activeRunId;
    public String activeTriggerType;
    public String activeGoal;
    public String activeScheduleNotice;
    public int stepNo;
    public int toolCallsExecuted;
    public List<ConversationMessageSignal> pendingRuns = new ArrayList<>();
    public List<String> pendingSteering = new ArrayList<>();
    public List<String> cancelledPendingRunIds = new ArrayList<>();
    public String cancelRequestedRunId;
    public boolean compactRequested;
    public int stepsBeforeContinueAsNew = DEFAULT_STEPS_BEFORE_CONTINUE_AS_NEW;
    public long idleHibernationSeconds = DEFAULT_IDLE_HIBERNATION_SECONDS;

    public ConversationLoopState() {
    }

    public static ConversationLoopState initial(String userId, String conversationId) {
        ConversationLoopState state = new ConversationLoopState();
        state.userId = userId;
        state.conversationId = conversationId;
        return state;
    }
}
