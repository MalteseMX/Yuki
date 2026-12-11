package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.tool.ProgramStep;
import app.maltese.yuki.domain.tool.ProgramStepRepository;
import app.maltese.yuki.persistence.jooq.tables.records.AgentProgramStepsRecord;
import org.jooq.DSLContext;
import org.jooq.JSONB;

import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.AgentProgramSteps.AGENT_PROGRAM_STEPS;

public final class JooqProgramStepRepository implements ProgramStepRepository {

    private final DSLContext dsl;

    public JooqProgramStepRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public void savePlan(UUID runId, int stepNo, String planJson) {
        DomainPreconditions.requireNonNull(runId, "runId");
        DomainPreconditions.requirePositive(stepNo, "stepNo");
        JSONB jsonb = JooqSupport.toJsonb(planJson, "{}");
        dsl.insertInto(AGENT_PROGRAM_STEPS)
                .set(AGENT_PROGRAM_STEPS.RUN_ID, runId)
                .set(AGENT_PROGRAM_STEPS.STEP_NO, stepNo)
                .set(AGENT_PROGRAM_STEPS.PLAN, jsonb)
                .set(AGENT_PROGRAM_STEPS.RESULT, (JSONB) null)
                .onConflict(AGENT_PROGRAM_STEPS.RUN_ID, AGENT_PROGRAM_STEPS.STEP_NO)
                .doUpdate()
                .set(AGENT_PROGRAM_STEPS.PLAN, jsonb)
                .set(AGENT_PROGRAM_STEPS.RESULT, (JSONB) null)
                .execute();
    }

    @Override
    public void saveResult(UUID runId, int stepNo, String resultJson) {
        DomainPreconditions.requireNonNull(runId, "runId");
        DomainPreconditions.requirePositive(stepNo, "stepNo");
        JSONB jsonb = JooqSupport.toJsonb(resultJson, "{}");
        dsl.insertInto(AGENT_PROGRAM_STEPS)
                .set(AGENT_PROGRAM_STEPS.RUN_ID, runId)
                .set(AGENT_PROGRAM_STEPS.STEP_NO, stepNo)
                .set(AGENT_PROGRAM_STEPS.PLAN, (JSONB) null)
                .set(AGENT_PROGRAM_STEPS.RESULT, jsonb)
                .onConflict(AGENT_PROGRAM_STEPS.RUN_ID, AGENT_PROGRAM_STEPS.STEP_NO)
                .doUpdate()
                .set(AGENT_PROGRAM_STEPS.PLAN, (JSONB) null)
                .set(AGENT_PROGRAM_STEPS.RESULT, jsonb)
                .execute();
    }

    @Override
    public Optional<ProgramStep> find(UUID runId, int stepNo) {
        DomainPreconditions.requireNonNull(runId, "runId");
        return dsl.selectFrom(AGENT_PROGRAM_STEPS)
                .where(AGENT_PROGRAM_STEPS.RUN_ID.eq(runId).and(AGENT_PROGRAM_STEPS.STEP_NO.eq(stepNo)))
                .fetchOptional(JooqProgramStepRepository::map);
    }

    private static ProgramStep map(AgentProgramStepsRecord r) {
        return new ProgramStep(
                r.getRunId(),
                r.getStepNo(),
                r.getPlan() == null ? null : r.getPlan().data(),
                r.getResult() == null ? null : r.getResult().data());
    }
}
