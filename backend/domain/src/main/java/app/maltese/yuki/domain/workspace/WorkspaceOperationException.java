package app.maltese.yuki.domain.workspace;

import app.maltese.yuki.domain.shared.DomainPreconditions;

/**
 * Typed domain exception for workspace filesystem/repository operations so callers can map errors
 * without brittle exception-message string matching.
 *
 * <p>Extends {@link IllegalStateException} to preserve compatibility with existing callers/tests.
 */
public final class WorkspaceOperationException extends IllegalStateException {

    public enum Reason {
        NOT_FOUND,
        CONFLICT,
        VALIDATION_ERROR
    }

    private final Reason reason;

    public WorkspaceOperationException(Reason reason, String message) {
        super(message);
        this.reason = DomainPreconditions.requireNonNull(reason, "reason");
    }

    public Reason reason() {
        return reason;
    }

    public static WorkspaceOperationException notFound(String message) {
        return new WorkspaceOperationException(Reason.NOT_FOUND, message);
    }

    public static WorkspaceOperationException conflict(String message) {
        return new WorkspaceOperationException(Reason.CONFLICT, message);
    }

    public static WorkspaceOperationException validation(String message) {
        return new WorkspaceOperationException(Reason.VALIDATION_ERROR, message);
    }
}
