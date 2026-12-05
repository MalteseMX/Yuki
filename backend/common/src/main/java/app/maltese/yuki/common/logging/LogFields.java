package app.maltese.yuki.common.logging;

/**
 * Standard MDC and structured log field names shared across Yuki services.
 */
public final class LogFields {

    public static final String REQUEST_ID = "request_id";
    public static final String TRACE_ID = "trace_id";
    public static final String USER_ID = "user_id";
    public static final String CONVERSATION_ID = "conversation_id";
    public static final String ROOT_RUN_ID = "root_run_id";
    public static final String RUN_ID = "run_id";
    public static final String AGENT_ROLE = "agent_role";
    public static final String STEP_NO = "step_no";

    private LogFields() {
    }
}
