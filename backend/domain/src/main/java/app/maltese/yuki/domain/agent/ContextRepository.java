package app.maltese.yuki.domain.agent;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ContextRepository {

    Optional<ContextCheckpoint> findCheckpoint(UUID assistantId, int epoch);

    ContextCheckpoint saveCheckpoint(NewContextCheckpoint checkpoint);

    List<ContextItem> appendItems(List<NewContextItem> items);

    List<ContextItem> listEpochItems(UUID assistantId, int epoch);

    int sumEpochTokens(UUID assistantId, int epoch);
}
