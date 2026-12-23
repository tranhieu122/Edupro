package com.hieu.edurepo.assistant.exception;

import com.hieu.edurepo.assistant.controller.AdminRubricReviewController;
import com.hieu.edurepo.assistant.controller.AssistantApiController;
import com.hieu.edurepo.assistant.controller.AssistantReindexConfirmationController;
import com.hieu.edurepo.assistant.controller.ReviewAssistController;
import com.hieu.edurepo.assistant.metadata.AiMetadataController;
import com.hieu.edurepo.assistant.mentor.LearningMentorController;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.upload.SmartDocumentUploadController;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import jakarta.validation.ConstraintViolationException;
import org.springframework.http.converter.HttpMessageNotReadableException;

/**
 * Global Exception Handler cho Chatbot Assistant API.
 * Chuyển đổi mọi ngoại lệ thành ProblemDetail JSON thống nhất.
 * Tuyệt đối không trả về stack trace cho client, ghi log rõ ràng ở phía server.
 */
@RestControllerAdvice(assignableTypes = {AssistantApiController.class, AssistantReindexConfirmationController.class, AdminRubricReviewController.class, ReviewAssistController.class, AiMetadataController.class, LearningMentorController.class, SmartDocumentUploadController.class, com.hieu.edurepo.assistant.collaboration.CollaborationController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AssistantExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(AssistantExceptionHandler.class);

    @ExceptionHandler(com.hieu.edurepo.moderation.ModerationRejectedException.class)
    public ResponseEntity<ProblemDetail> moderationRejected(com.hieu.edurepo.moderation.ModerationRejectedException ex) {
        int status = ex.getHttpStatus() > 0 ? ex.getHttpStatus() : 400;
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status), ex.getMessage());
        pd.setTitle(status == 429 ? "RATE_LIMITED" : "CONTENT_MODERATION_REJECTED");
        pd.setProperty("code", ex.getReasonCode());
        pd.setProperty("decision", ex.getDecision());
        pd.setProperty("retryAfterSeconds", ex.getRetryAfterSeconds());
        pd.setProperty("requestId", requestId());
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(status);
        if (ex.getRetryAfterSeconds() > 0) {
            builder.header("Retry-After", String.valueOf(ex.getRetryAfterSeconds()));
        }
        return builder.body(pd);
    }

    @ExceptionHandler(AsyncRequestNotUsableException.class)
    public ResponseEntity<Void> asyncClientDisconnected(AsyncRequestNotUsableException ex) {
        log.debug("SSE/async client disconnected cleanly: {}", ex.getMessage());
        return null;
    }

    public ResponseEntity<ProblemDetail> failure(AssistantFailure failure) {
        return failure(failure, null);
    }

    @ExceptionHandler(AssistantFailure.class)
    public ResponseEntity<ProblemDetail> failure(AssistantFailure failure, HttpServletResponse response) {
        if (isSseOrCommitted(response)) {
            log.debug("Skipping ProblemDetail response on committed/SSE stream: code={}", failure.code);
            return null;
        }
        if (failure.status >= 500 && "INTERNAL_ERROR".equals(failure.code))
            log.error("Assistant internal error requestId={} causeType={}", requestId(),
                    failure.getCause() == null ? "unknown" : failure.getCause().getClass().getSimpleName());
        boolean retryable = failure.status == 503 || failure.status == 504 || failure.status == 429;
        return problem(failure.status, failure.code, failure.getMessage(), retryable);
    }

    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> accessDenied(org.springframework.security.access.AccessDeniedException ex) {
        log.warn("Assistant access denied: type={}", ex.getClass().getSimpleName());
        return problem(403, "FORBIDDEN", "Không có quyền hoặc phiên bảo mật đã hết hạn. Hãy tải lại trang.", false);
    }

    @ExceptionHandler({
            MethodArgumentNotValidException.class,
            HandlerMethodValidationException.class,
            ConstraintViolationException.class,
            HttpMessageNotReadableException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class
    })
    public ResponseEntity<ProblemDetail> invalid(Exception ex) {
        log.warn("Assistant invalid request: type={}", ex.getClass().getSimpleName());
        return problem(400, "INVALID_REQUEST", "Thông tin gửi lên không hợp lệ.", false);
    }

    @ExceptionHandler(org.springframework.dao.DataAccessException.class)
    public ResponseEntity<ProblemDetail> databaseError(org.springframework.dao.DataAccessException ex) {
        String reqId = requestId();
        log.error("Database error during assistant operation [requestId={}]: ", reqId, ex);
        return problem(503, "DATABASE_ERROR", "Hệ thống cơ sở dữ liệu đang bận. Vui lòng thử lại sau.", true);
    }

    public ResponseEntity<ProblemDetail> unexpected(Exception ex) {
        return unexpected(ex, null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> unexpected(Exception ex, HttpServletResponse response) {
        if (isClientDisconnect(ex)) {
            log.debug("Client disconnected during assistant request: type={}", ex.getClass().getSimpleName());
            return null;
        }
        String reqId = requestId();
        if (isSseOrCommitted(response)) {
            log.warn("Assistant exception on committed/SSE response [requestId={}]: type={}",
                    reqId, ex.getClass().getSimpleName());
            return null;
        }
        log.error("Unexpected assistant exception [requestId={}]: ", reqId, ex);
        var body = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "Chatbot tạm thời chưa thể phản hồi. Vui lòng thử lại sau.");
        body.setProperty("success", false);
        body.setProperty("code", "ASSISTANT_UNAVAILABLE");
        body.setProperty("requestId", reqId);
        body.setProperty("retryable", true);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore()).body(body);
    }

    static boolean isClientDisconnect(Throwable ex) {
        Throwable cur = ex;
        for (int depth = 0; cur != null && depth < 8; depth++, cur = cur.getCause()) {
            if (cur instanceof AsyncRequestNotUsableException) return true;
            String name = cur.getClass().getSimpleName();
            if ("ClientAbortException".equals(name) || "EOFException".equals(name)) return true;
            if (cur instanceof IOException && cur.getMessage() != null) {
                String msg = cur.getMessage().toLowerCase(Locale.ROOT);
                if (msg.contains("aborted by the software") || msg.contains("broken pipe")
                        || msg.contains("connection reset") || msg.contains("closed by interrupt")) {
                    return true;
                }
            }
        }
        return false;
    }

    static boolean isSseOrCommitted(HttpServletResponse response) {
        if (response == null) return false;
        if (response.isCommitted()) return true;
        String ct = response.getContentType();
        return ct != null && ct.toLowerCase(Locale.ROOT).contains(MediaType.TEXT_EVENT_STREAM_VALUE);
    }

    private ResponseEntity<ProblemDetail> problem(int status, String code, String message, boolean retryable) {
        var body = ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(status), message);
        body.setProperty("success", false);
        body.setProperty("code", code);
        body.setProperty("requestId", requestId());
        body.setProperty("retryable", retryable);
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }

    private static String requestId() {
        String current = org.slf4j.MDC.get("requestId");
        return current == null ? UUID.randomUUID().toString() : current;
    }
}
