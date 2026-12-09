package app.maltese.yuki.worker.temporal;

/**
 * Signal payload delivered to {@link AssistantLoopWorkflow} when a user message,
 * scheduled trigger, or webhook payload arrives for an Assistant.
 */
public class AssistantMessageSignal {

    public String eventId;
    public String runId;
    public String messageId;
    public String text;
    public String triggerType;
    public String scheduleNotice;
    public int coalesceMs;

    public AssistantMessageSignal() {
    }

    public AssistantMessageSignal(
            String eventId,
            String runId,
            String messageId,
            String text,
            String triggerType,
            String scheduleNotice,
            int coalesceMs) {
        this.eventId = eventId;
        this.runId = runId;
        this.messageId = messageId;
        this.text = text;
        this.triggerType = triggerType;
        this.scheduleNotice = scheduleNotice;
        this.coalesceMs = Math.max(0, coalesceMs);
    }
}
