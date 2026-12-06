package app.maltese.yuki.domain.agent;

import app.maltese.yuki.domain.shared.TokenUsage;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AgentRunRepository {

    AgentRun create(NewAgentRun run);

    Optional<AgentRun> findById(UUID userId, UUID runId);

    Optional<AgentRun> findActiveRootRun(UUID userId, UUID conversationId);

    List<AgentRun> listByRootRunId(UUID userId, UUID rootRunId);

    void recordStepProgress(UUID runId, int stepCount, TokenUsage deltaUsage);

    Optional<AgentRun> finish(UUID runId, AgentRunStatus status, String errorJson);
}
