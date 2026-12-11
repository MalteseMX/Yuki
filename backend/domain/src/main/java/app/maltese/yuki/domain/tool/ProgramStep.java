package app.maltese.yuki.domain.tool;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.UUID;

/**
 * Journal row for {@code agent_program_steps} tracking PTC program plan vs terminal result.
 */
public record ProgramStep(
        UUID runId,
        int stepNo,
        String planJson,
        String resultJson
) {

    public ProgramStep {
        DomainPreconditions.requireNonNull(runId, "runId");
        DomainPreconditions.requirePositive(stepNo, "stepNo");
        if ((planJson == null) == (resultJson == null)) {
            throw new IllegalArgumentException("Exactly one of planJson or resultJson must be non-null");
        }
    }
}
