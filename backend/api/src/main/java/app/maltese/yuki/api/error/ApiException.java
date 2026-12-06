package app.maltese.yuki.api.error;

import java.util.List;

public final class ApiException extends RuntimeException {

    private final ErrorCode code;
    private final List<FieldError> fields;

    public ApiException(ErrorCode code, String message) {
        this(code, message, List.of());
    }

    public ApiException(ErrorCode code, String message, List<FieldError> fields) {
        super(message);
        this.code = code;
        this.fields = fields == null ? List.of() : List.copyOf(fields);
    }

    public ErrorCode code() {
        return code;
    }

    public List<FieldError> fields() {
        return fields;
    }
}
