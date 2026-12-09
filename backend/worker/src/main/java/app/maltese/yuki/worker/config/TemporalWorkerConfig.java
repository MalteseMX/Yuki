package app.maltese.yuki.worker.config;

import app.maltese.yuki.worker.dispatch.AssistantWorkflowDispatcher;
import app.maltese.yuki.worker.dispatch.TemporalAssistantDispatcher;
import app.maltese.yuki.worker.temporal.AssistantLoopActivities;
import app.maltese.yuki.worker.temporal.AssistantLoopWorkflowImpl;
import app.maltese.yuki.worker.temporal.AssistantWorkflowIds;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowClientOptions;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import io.temporal.worker.Worker;
import io.temporal.worker.WorkerFactory;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnProperty(name = "yuki.temporal.enabled", havingValue = "true", matchIfMissing = true)
public class TemporalWorkerConfig {

    private static final Logger log = LoggerFactory.getLogger(TemporalWorkerConfig.class);

    private WorkerFactory workerFactory;
    private WorkflowServiceStubs serviceStubs;

    @Bean
    public WorkflowServiceStubs workflowServiceStubs(
            @Value("${yuki.temporal.address:localhost:7233}") String address) {
        this.serviceStubs = WorkflowServiceStubs.newServiceStubs(
                WorkflowServiceStubsOptions.newBuilder().setTarget(address).build());
        return this.serviceStubs;
    }

    @Bean
    public WorkflowClient workflowClient(
            WorkflowServiceStubs stubs,
            @Value("${yuki.temporal.namespace:default}") String namespace) {
        return WorkflowClient.newInstance(
                stubs,
                WorkflowClientOptions.newBuilder().setNamespace(namespace).build());
    }

    @Bean
    public WorkerFactory temporalWorkerFactory(
            WorkflowClient client,
            AssistantLoopActivities activities,
            @Value("${yuki.temporal.auto-start:true}") boolean autoStart) {
        this.workerFactory = WorkerFactory.newInstance(client);
        Worker worker = workerFactory.newWorker(AssistantWorkflowIds.TASK_QUEUE);
        worker.registerWorkflowImplementationTypes(AssistantLoopWorkflowImpl.class);
        worker.registerActivitiesImplementations(activities);
        if (autoStart) {
            workerFactory.start();
            log.info("Temporal Worker started on task queue {}", AssistantWorkflowIds.TASK_QUEUE);
        }
        return this.workerFactory;
    }

    @Bean
    public AssistantWorkflowDispatcher assistantWorkflowDispatcher(WorkflowClient client) {
        return new TemporalAssistantDispatcher(client);
    }

    @PreDestroy
    public void shutdown() {
        if (workerFactory != null) {
            workerFactory.shutdown();
        }
        if (serviceStubs != null) {
            serviceStubs.shutdown();
        }
    }
}
