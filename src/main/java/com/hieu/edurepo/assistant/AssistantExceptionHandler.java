package com.hieu.edurepo.assistant;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import jakarta.validation.ConstraintViolationException;
import org.springframework.http.converter.HttpMessageNotReadableException;

/**
 * Global Exception Handler cho Chatbot Assistant API.
 * Chuyển đổi mọi ngoại lệ thành ProblemDetail JSON thống nhất.
 * Tuyệt đối không trả về stack trace cho client, ghi log rõ ràng ở phía server.
 */
@RestControllerAdvice(assignableTypes = AssistantApiController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AssistantExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(AssistantExceptionHandler.class);

    @ExceptionHandler(AssistantFailure.class)
    public ResponseEntity<ProblemDetail> failure(AssistantFailure failure) {
        log.warn("Assistant business failure: status={}, code={}, message={}",
                failure.status, failure.code, failure.getMessage());
        boolean retryable = failure.status == 503 || failure.status == 504 || failure.status == 429;
        return problem(failure.status, failure.code, failure.getMessage(), retryable);
    }

    @ExceptionHandler({
            MethodArgumentNotValidException.class,
            HandlerMethodValidationException.class,
            ConstraintViolationException.class,
            HttpMessageNotReadableException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class
    })
    public ResponseEntity<ProblemDetail> invalid(Exception ex) {
        log.warn("Assistant invalid request: {}", ex.getMessage());
        return problem(400, "INVALID_REQUEST", "Thông tin gửi lên không hợp lệ.", false);
    }

    @ExceptionHandler(org.springframework.dao.DataAccessException.class)
    public ResponseEntity<ProblemDetail> databaseError(org.springframework.dao.DataAccessException ex) {
        String reqId = UUID.randomUUID().toString();
        log.error("Database error during assistant operation [requestId={}]: ", reqId, ex);
        return problem(503, "DATABASE_ERROR", "Hệ thống cơ sở dữ liệu đang bận. Vui lòng thử lại sau.", true);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> unexpected(Exception ex) {
        String reqId = UUID.randomUUID().toString();
        log.error("Unexpected assistant exception [requestId={}]: ", reqId, ex);
        var body = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "Chatbot tạm thời chưa thể phản hồi. Vui lòng thử lại sau.");
        body.setProperty("success", false);
        body.setProperty("code", "ASSISTANT_UNAVAILABLE");
        body.setProperty("requestId", reqId);
        body.setProperty("retryable", true);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore()).body(body);
    }

    private ResponseEntity<ProblemDetail> problem(int status, String code, String message, boolean retryable) {
        var body = ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(status), message);
        body.setProperty("success", false);
        body.setProperty("code", code);
        body.setProperty("requestId", UUID.randomUUID().toString());
        body.setProperty("retryable", retryable);
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }
}
