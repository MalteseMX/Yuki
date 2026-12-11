package app.maltese.yuki.domain.tool;

import java.util.Optional;
import java.util.UUID;

public interface ProgramStepRepository {

    void savePlan(UUID runId, int stepNo, String planJson);

    void saveResult(UUID runId, int stepNo, String resultJson);

    Optional<ProgramStep> find(UUID runId, int stepNo);
}
