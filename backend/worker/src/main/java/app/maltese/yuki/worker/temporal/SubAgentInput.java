package app.maltese.yuki.worker.temporal;

import java.util.ArrayList;
import java.util.List;

public class SubAgentInput {

    public String userId;
    public String assistantId;
    public String rootRunId;
    public String parentRunId;
    public int parentEpoch;
    public String taskId;
    public String goal;
    public String systemPrompt;
    public List<String> allowedTools = new ArrayList<>();
    public int maxSteps = 6;

    public SubAgentInput() {
    }
}
