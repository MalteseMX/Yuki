package app.maltese.yuki.worker.temporal;

/**
 * Signal payload delivered to {@link ConversationLoopWorkflow} when a user message or scheduled prompt arrives.
 */
public class ConversationMessageSignal {

    public String eventId;
    public String runId;
    public String messageId;
    public String text;
    public String triggerType;
    public String scheduleNotice;

    public ConversationMessageSignal() {
    }

    public ConversationMessageSignal(
            String eventId,
            String runId,
            String messageId,
            String text,
            String triggerType,
            String scheduleNotice) {
        this.eventId = eventId;
        this.runId = runId;
        this.messageId = messageId;
        this.text = text;
        this.triggerType = triggerType;
        this.scheduleNotice = scheduleNotice;
    }
}
