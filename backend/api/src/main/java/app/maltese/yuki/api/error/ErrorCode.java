package app.maltese.yuki.api.error;

import org.springframework.http.HttpStatus;

public enum ErrorCode {
    VALIDATION_ERROR(HttpStatus.BAD_REQUEST, "validation_error"),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "unauthorized"),
    FORBIDDEN(HttpStatus.FORBIDDEN, "forbidden"),
    NOT_FOUND(HttpStatus.NOT_FOUND, "not_found"),
    CONFLICT(HttpStatus.CONFLICT, "conflict"),
    PAYLOAD_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "payload_too_large"),
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "rate_limited"),
    INSUFFICIENT_CREDITS(HttpStatus.PAYMENT_REQUIRED, "insufficient_credits"),
    CREDIT_ACCOUNT_FROZEN(HttpStatus.FORBIDDEN, "credit_account_frozen"),
    DESKTOP_DISABLED(HttpStatus.NOT_IMPLEMENTED, "desktop_disabled"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "internal_error");

    private final HttpStatus status;
    private final String wireCode;

    ErrorCode(HttpStatus status, String wireCode) {
        this.status = status;
        this.wireCode = wireCode;
    }

    public HttpStatus status() {
        return status;
    }

    public String wireCode() {
        return wireCode;
    }
}
