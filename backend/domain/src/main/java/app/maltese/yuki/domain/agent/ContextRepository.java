package app.maltese.yuki.domain.agent;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ContextRepository {

    Optional<ContextCheckpoint> findCheckpoint(UUID conversationId, int epoch);

    ContextCheckpoint saveCheckpoint(NewContextCheckpoint checkpoint);

    List<ContextItem> appendItems(List<NewContextItem> items);

    List<ContextItem> listEpochItems(UUID conversationId, int epoch);

    int sumEpochTokens(UUID conversationId, int epoch);
}
