package app.maltese.yuki.worker.temporal;

public class StepActivityOutput {

    public String outcome;
    public int stepNo;
    public int epoch;
    public int toolCallsExecuted;
    public String errorCode;
    public String errorMessage;

    public StepActivityOutput() {
    }

    public StepActivityOutput(
            String outcome,
            int stepNo,
            int epoch,
            int toolCallsExecuted,
            String errorCode,
            String errorMessage) {
        this.outcome = outcome;
        this.stepNo = stepNo;
        this.epoch = epoch;
        this.toolCallsExecuted = toolCallsExecuted;
        this.errorCode = errorCode;
        this.errorMessage = errorMessage;
    }
}
