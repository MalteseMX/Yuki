package app.maltese.yuki.worker.observability;

import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityMethod;
import io.temporal.activity.ActivityOptions;
import io.temporal.client.WorkflowClientOptions;
import io.temporal.client.WorkflowOptions;
import io.temporal.testing.TestEnvironmentOptions;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.Worker;
import io.temporal.workflow.Workflow;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OtelTemporalContextPropagatorTest {

    @WorkflowInterface
    public interface TraceProbeWorkflow {
        @WorkflowMethod
        String probe();
    }

    @ActivityInterface
    public interface TraceProbeActivity {
        @ActivityMethod
        String readTraceparent();
    }

    public static final class TraceProbeWorkflowImpl implements TraceProbeWorkflow {
        private final TraceProbeActivity activity = Workflow.newActivityStub(
                TraceProbeActivity.class,
                ActivityOptions.newBuilder().setStartToCloseTimeout(Duration.ofSeconds(5)).build());

        @Override
        public String probe() {
            return activity.readTraceparent();
        }
    }

    public static final class TraceProbeActivityImpl implements TraceProbeActivity {
        @Override
        public String readTraceparent() {
            return OtelTemporalContextPropagator.currentTraceparent(null);
        }
    }

    @Test
    void carriesW3cTraceparentAcrossWorkflowAndActivityBoundary() {
        OtelTemporalContextPropagator propagator = new OtelTemporalContextPropagator(null);
        try (TestWorkflowEnvironment env = TestWorkflowEnvironment.newInstance(
                TestEnvironmentOptions.newBuilder()
                        .setWorkflowClientOptions(WorkflowClientOptions.newBuilder()
                                .setContextPropagators(List.of(propagator))
                                .build())
                        .build())) {
            Worker worker = env.newWorker("trace-probe-q");
            worker.registerWorkflowImplementationTypes(TraceProbeWorkflowImpl.class);
            worker.registerActivitiesImplementations(new TraceProbeActivityImpl());
            env.start();

            String traceId = "0af7651916cd43dd8448eb211c80319c";
            String traceparent = "00-" + traceId + "-b7ad6b7169203331-01";
            OtelTemporalContextPropagator.setThreadTrace(traceId, traceparent);
            try {
                TraceProbeWorkflow workflow = env.getWorkflowClient().newWorkflowStub(
                        TraceProbeWorkflow.class,
                        WorkflowOptions.newBuilder().setTaskQueue("trace-probe-q").build());
                assertThat(workflow.probe()).isEqualTo(traceparent);
            } finally {
                OtelTemporalContextPropagator.clearThreadTrace();
            }
        }
    }
}
