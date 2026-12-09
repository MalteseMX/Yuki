package app.maltese.yuki.worker.temporal;

import java.util.ArrayList;
import java.util.List;

public class StepActivityInput {

    public String userId;
    public String assistantId;
    public String rootRunId;
    public String runId;
    public int depth;
    public String agentRole;
    public int stepNo;
    public List<String> steeringMessages = new ArrayList<>();
    public String scheduleNotice;
    public String recentGoal;
    public int startingToolCallIndex;

    public StepActivityInput() {
    }
}
