package app.maltese.yuki.execution.ptc;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.tool.NewToolCall;
import app.maltese.yuki.domain.tool.ProgramStepRepository;
import app.maltese.yuki.domain.tool.ReviewDecisionType;
import app.maltese.yuki.domain.tool.ToolCallRecord;
import app.maltese.yuki.domain.tool.ToolCallRepository;
import app.maltese.yuki.domain.tool.ToolCallStatus;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolResult;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Optional;
import java.util.UUID;

/**
 * Deterministic PTC execution journal combining {@code agent_program_steps} and UUIDv5-keyed
 * {@code tool_calls} child reservations to prevent duplicate side effects on replay and mark
 * mid-flight crashed invocations as {@code outcome_unknown}.
 */
public final class ProgramJournal {

    private static final UUID NAMESPACE_PTC = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8");

    public enum ReservationStatus {
        EXECUTE_NOW,
        REPLAY_CACHED,
        OUTCOME_UNKNOWN
    }

    public record Reservation(
            ReservationStatus status,
            UUID childToolCallId,
            ToolResult replayResult,
            String reason
    ) {
        public static Reservation executeNow(UUID id) {
            return new Reservation(ReservationStatus.EXECUTE_NOW, id, null, "");
        }

        public static Reservation replay(UUID id, ToolResult result) {
            return new Reservation(ReservationStatus.REPLAY_CACHED, id, result, "Replayed from PTC journal");
        }

        public static Reservation outcomeUnknown(UUID id, String reason) {
            return new Reservation(ReservationStatus.OUTCOME_UNKNOWN, id, ToolResult.failed(reason), reason);
        }
    }

    private final ProgramStepRepository stepRepository;
    private final ToolCallRepository toolCallRepository;

    public ProgramJournal(ProgramStepRepository stepRepository, ToolCallRepository toolCallRepository) {
        this.stepRepository = stepRepository;
        this.toolCallRepository = toolCallRepository;
    }

    public void recordPlan(UUID runId, int stepNo, String planJson) {
        if (stepRepository != null && stepNo > 0) {
            stepRepository.savePlan(runId, stepNo, planJson);
        }
    }

    public void recordResult(UUID runId, int stepNo, String resultJson) {
        if (stepRepository != null && stepNo > 0) {
            stepRepository.saveResult(runId, stepNo, resultJson);
        }
    }

    /**
     * Deterministically derives an RFC 4122 UUIDv5 from {@code (parentToolCallId, programCallIndex)}.
     */
    public static UUID deterministicChildCallId(UUID parentToolCallId, int programCallIndex) {
        DomainPreconditions.requireNonNull(parentToolCallId, "parentToolCallId");
        DomainPreconditions.requirePositive(programCallIndex, "programCallIndex");
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            ByteBuffer ns = ByteBuffer.allocate(16);
            ns.putLong(NAMESPACE_PTC.getMostSignificantBits());
            ns.putLong(NAMESPACE_PTC.getLeastSignificantBits());
            sha1.update(ns.array());
            sha1.update((parentToolCallId + ":" + programCallIndex).getBytes(StandardCharsets.UTF_8));
            byte[] hash = sha1.digest();
            hash[6] = (byte) ((hash[6] & 0x0f) | 0x50); // version 5
            hash[8] = (byte) ((hash[8] & 0x3f) | 0x80); // IETF variant
            ByteBuffer out = ByteBuffer.wrap(hash, 0, 16);
            return new UUID(out.getLong(), out.getLong());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 unavailable", e);
        }
    }

    public Reservation reserveToolCall(
            ToolExecContext parentContext,
            int programCallIndex,
            String toolName,
            String argumentsJson) {
        DomainPreconditions.requireNonNull(parentContext, "parentContext");
        UUID childId = deterministicChildCallId(parentContext.toolCallId(), programCallIndex);
        if (toolCallRepository == null) {
            return Reservation.executeNow(childId);
        }

        NewToolCall newCall = new NewToolCall(
                childId,
                parentContext.userId(),
                parentContext.assistantId(),
                parentContext.runId(),
                parentContext.epoch(),
                parentContext.stepNo(),
                parentContext.toolCallId(),
                programCallIndex,
                "",
                toolName,
                argumentsJson);

        boolean reserved = toolCallRepository.insertIfAbsent(newCall);
        if (reserved) {
            return Reservation.executeNow(childId);
        }

        Optional<ToolCallRecord> existingOpt = toolCallRepository.findById(childId);
        if (existingOpt.isEmpty()) {
            return Reservation.outcomeUnknown(childId,
                    "PTC child call " + programCallIndex + " conflict without visible record (outcome_unknown)");
        }
        ToolCallRecord existing = existingOpt.get();
        return switch (existing.status()) {
            case SUCCEEDED -> Reservation.replay(childId, ToolResult.ok(existing.outputContent()));
            case FAILED, BLOCKED_BY_REVIEWER -> Reservation.replay(childId, ToolResult.failed(existing.outputContent()));
            case RUNNING -> {
                String msg = "PTC child tool call #" + programCallIndex + " (" + existing.toolName()
                        + ") crashed mid-flight; marked outcome_unknown to prevent duplicate side effects.";
                toolCallRepository.markOutcomeUnknown(childId, msg);
                yield Reservation.outcomeUnknown(childId, msg);
            }
            case OUTCOME_UNKNOWN -> Reservation.outcomeUnknown(
                    childId,
                    existing.outputContent().isBlank()
                            ? "PTC child tool call #" + programCallIndex + " has outcome_unknown and cannot be replayed."
                            : existing.outputContent());
        };
    }

    public void completeChildCall(UUID childId, ToolResult result, long durationMs) {
        if (toolCallRepository == null || childId == null) {
            return;
        }
        ToolCallStatus status = result.error() ? ToolCallStatus.FAILED : ToolCallStatus.SUCCEEDED;
        toolCallRepository.complete(
                childId,
                status,
                ReviewDecisionType.SKIPPED,
                "",
                result.output(),
                (int) Math.max(0L, durationMs));
    }
}
