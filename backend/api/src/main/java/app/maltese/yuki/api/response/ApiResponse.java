package app.maltese.yuki.api.response;

import app.maltese.yuki.api.error.FieldError;

import java.util.List;

public record ApiResponse<T>(String requestId, T data, ApiError error) {

    public record ApiError(String code, String message, List<FieldError> fields) {
    }

    public static <T> ApiResponse<T> ok(String requestId, T data) {
        return new ApiResponse<>(requestId, data, null);
    }

    public static ApiResponse<Void> error(String requestId, String code, String message, List<FieldError> fields) {
        return new ApiResponse<>(requestId, null, new ApiError(code, message, fields == null ? List.of() : fields));
    }
}
