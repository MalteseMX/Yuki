package app.maltese.yuki.api.exception;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.api.error.FieldError;
import app.maltese.yuki.api.response.ApiResponse;
import app.maltese.yuki.api.web.RequestId;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.List;

@RestControllerAdvice
public final class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiResponse<Void>> handleApi(ApiException ex, HttpServletRequest request) {
        return ResponseEntity.status(ex.code().status())
                .body(ApiResponse.error(RequestId.from(request), ex.code().name(), ex.getMessage(), ex.fields()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidation(
            MethodArgumentNotValidException ex, HttpServletRequest request) {
        List<FieldError> fields = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> new FieldError(fe.getField(), fe.getDefaultMessage()))
                .toList();
        return ResponseEntity.status(ErrorCode.VALIDATION_ERROR.status())
                .body(ApiResponse.error(
                        RequestId.from(request),
                        ErrorCode.VALIDATION_ERROR.name(),
                        "validation failed",
                        fields));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponse<Void>> handleIllegalArg(
            IllegalArgumentException ex, HttpServletRequest request) {
        return ResponseEntity.status(ErrorCode.VALIDATION_ERROR.status())
                .body(ApiResponse.error(
                        RequestId.from(request),
                        ErrorCode.VALIDATION_ERROR.name(),
                        ex.getMessage(),
                        List.of()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception ex, HttpServletRequest request) {
        log.error("Unhandled API exception", ex);
        return ResponseEntity.status(ErrorCode.INTERNAL_ERROR.status())
                .body(ApiResponse.error(
                        RequestId.from(request),
                        ErrorCode.INTERNAL_ERROR.name(),
                        "internal server error",
                        List.of()));
    }
}
