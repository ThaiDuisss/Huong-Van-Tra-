package org.hvtra.commonservice.common_core.exception;

import feign.FeignException;
import feign.RetryableException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.hvtra.commonservice.common_core.domain.constants.ErrorEnum;
import org.hvtra.commonservice.common_core.domain.constants.HeaderConstants;
import org.hvtra.commonservice.common_core.domain.response.ApiResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
@Slf4j

public abstract class BaseGlobalExceptionHandler {
    @ExceptionHandler(AppException.class)
    public ResponseEntity<ApiResponse<Object>> handleNotFoundException(AppException exception) {
        returnError(exception);
        ApiResponse<Object> response = ApiResponse.builder()
                .status("error")
                .code(exception.getCode())
                .message(exception.getMessage())
                .data(null)
                .build();
        return ResponseEntity.status(httpStatusOf(exception)).body(response);
    }

    /** Lỗi thiếu quyền (FORBIDDEN / ACCESS_DENIED) trả HTTP 403; các mã nghiệp vụ khác giữ 400 như cũ. */
    private static HttpStatus httpStatusOf(AppException exception) {
        int code = exception.getCode();
        if (code == ErrorEnum.FORBIDDEN.getCode() || code == ErrorEnum.ACCESS_DENIED.getCode()) {
            return HttpStatus.FORBIDDEN;
        }
        return HttpStatus.BAD_REQUEST;
    }
    /** Thiếu quyền (SecurityUtils.requirePermission / kiểm tra role): 403, không phải 500. */
    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAccessDenied(
            org.springframework.security.access.AccessDeniedException exception
    ) {
        log.warn("Access denied: {}", exception.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(new ErrorResponse("FORBIDDEN", exception.getMessage(), HttpStatus.FORBIDDEN.value()));
    }

    @ExceptionHandler(BaseException.class)
    public ResponseEntity<ErrorResponse> handleBaseException(
            BaseException exception,
            HttpServletRequest request
    ) {
        ErrorResponse response = new ErrorResponse(
                exception.getCode(),
                exception.getMessage(),
                exception.getStatus().value()
        );
        log.error("Error occurred at {}: {} - {}", Instant.now(), exception.getCode(), exception.getMessage());

        return ResponseEntity
                .status(exception.getStatus())
                .body(response);
    }

    /**
     * Spring's own {@link ResponseStatusException} already carries the status a controller meant to
     * answer with (401 on a rejected webhook key, 404 on a foreign resource, ...). Without this
     * handler it falls through to {@link #handleUnexpectedException} and the caller sees 500.
     */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ErrorResponse> handleResponseStatusException(ResponseStatusException exception) {
        HttpStatus status = HttpStatus.resolve(exception.getStatusCode().value());
        if (status == null) {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }
        String reason = StringUtils.hasText(exception.getReason())
                ? exception.getReason()
                : status.getReasonPhrase();
        log.warn("Request rejected with {} at {}: {}", status.value(), Instant.now(), reason);
        return ResponseEntity
                .status(status)
                .body(new ErrorResponse(status.name(), reason, status.value()));
    }

    /** Gọi sai HTTP method (vd. PUT/DELETE lên API chỉ đọc): 405 kèm header Allow, không phải 500. */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleMethodNotSupported(HttpRequestMethodNotSupportedException exception) {
        log.warn("Method not allowed: {}", exception.getMessage());
        HttpHeaders headers = new HttpHeaders();
        Set<HttpMethod> supported = exception.getSupportedHttpMethods();
        if (supported != null && !supported.isEmpty()) {
            headers.setAllow(supported);
        }
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .headers(headers)
                .body(new ErrorResponse("METHOD_NOT_ALLOWED", "Phương thức không được hỗ trợ",
                        HttpStatus.METHOD_NOT_ALLOWED.value()));
    }

    /** Đường dẫn không tồn tại: 404, không phải 500. */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> handleNoResource(NoResourceFoundException exception) {
        log.warn("No resource: {}", exception.getMessage());
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ErrorResponse("NOT_FOUND", "Không tìm thấy đường dẫn", HttpStatus.NOT_FOUND.value()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpectedException(
            Exception exception,
            HttpServletRequest request
    ) {
        ErrorResponse response = new ErrorResponse(
                "INTERNAL_SERVER_ERROR",
                "Đã xảy ra lỗi hệ thống",
                HttpStatus.INTERNAL_SERVER_ERROR.value()
        );
        log.error("Unexpected error occurred at {}: {}", Instant.now(), exception.getMessage(), exception);
        return ResponseEntity
                .status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(response);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleUnreadableMessage(
            HttpMessageNotReadableException exception,
            HttpServletRequest request
    ) {
        ErrorResponse response = new ErrorResponse(
                "BAD_REQUEST",
                "Request body không hợp lệ hoặc UUID sai định dạng",
                HttpStatus.BAD_REQUEST.value()
        );
        log.error("Bad request body at {}: {}", Instant.now(), exception.getMessage());

        return ResponseEntity.badRequest().body(response);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ErrorResponse> handleMissingParameter(
            MissingServletRequestParameterException exception,
            HttpServletRequest request
    ) {
        ErrorResponse response = new ErrorResponse(
                "BAD_REQUEST",
                "Thiếu tham số bắt buộc: " + exception.getParameterName(),
                HttpStatus.BAD_REQUEST.value()
        );
        log.warn("Missing request parameter at {}: {}", Instant.now(), exception.getMessage());

        return ResponseEntity.badRequest().body(response);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleTypeMismatch(
            MethodArgumentTypeMismatchException exception,
            HttpServletRequest request
    ) {
        String message = exception.getRequiredType() == UUID.class
                ? exception.getName() + " sai định dạng UUID"
                : exception.getName() + " không đúng định dạng";
        ErrorResponse response = new ErrorResponse(
                "BAD_REQUEST",
                message,
                HttpStatus.BAD_REQUEST.value()
        );
        log.error("Argument type mismatch at {}: {}", Instant.now(), exception.getMessage());

        return ResponseEntity.badRequest().body(response);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ErrorResponse> handleConstraintViolation(
            ConstraintViolationException exception,
            HttpServletRequest request
    ) {
        String message = exception.getConstraintViolations()
                .stream()
                .map(violation -> violation.getPropertyPath() + ": " + violation.getMessage())
                .collect(Collectors.joining(", "));

        ErrorResponse response = new ErrorResponse(
                "VALIDATION_ERROR",
                message,
                HttpStatus.BAD_REQUEST.value()
        );
        log.error("Constraint violation at {}: {}", Instant.now(), message, exception);

        return ResponseEntity.badRequest().body(response);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(
            MethodArgumentNotValidException exception,
            HttpServletRequest request
    ) {
        String message = exception.getBindingResult()
                .getFieldErrors()
                .stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .collect(Collectors.joining(", "));

        ErrorResponse response = new ErrorResponse(
                "VALIDATION_ERROR",
                message,
                HttpStatus.BAD_REQUEST.value()
        );
        log.error("Validation error at {}: {}", Instant.now(), message, exception);

        return ResponseEntity.badRequest().body(response);
    }
    @ExceptionHandler(FeignClientException.class)
    public ResponseEntity<ErrorResponse> handleFeignClientException(
            FeignClientException ex,
            HttpServletRequest request
    ) {
        int downstreamStatus = ex.getStatus();
        HttpStatus status = HttpStatus.resolve(downstreamStatus);

        if (status == null) {
            status = HttpStatus.BAD_GATEWAY;
        }

        /*
         * Nếu service khác lỗi 5xx, không nên trả nguyên 500 của nó.
         * Service hiện tại nên báo 502 Bad Gateway,
         * nghĩa là lỗi đến từ service phụ thuộc.
         */
        boolean downstreamAuthFailure = downstreamStatus == HttpStatus.UNAUTHORIZED.value()
                || downstreamStatus == HttpStatus.FORBIDDEN.value();

        if (downstreamAuthFailure || status.is5xxServerError()) {
            status = HttpStatus.BAD_GATEWAY;
        }

        String code = downstreamAuthFailure
                ? "REMOTE_SERVICE_AUTH_ERROR"
                : "REMOTE_SERVICE_ERROR";
        String message = downstreamAuthFailure
                ? "Downstream service authentication failed"
                : (ex.getMessage() != null ? ex.getMessage() : "Upstream service error");
        String requestId = request.getHeader(HeaderConstants.HEADER_CORRELATION_ID);

        ErrorResponse response = new ErrorResponse(
                code,
                message,
                status.value()
        );

        log.error(
                "Feign client error at {}: downstreamStatus={} responseStatus={} path={} requestId={} message={}",
                Instant.now(),
                downstreamStatus,
                status.value(),
                request.getRequestURI(),
                StringUtils.hasText(requestId) ? requestId : "missing",
                message,
                ex
        );

        ResponseEntity.BodyBuilder responseBuilder = ResponseEntity.status(status);
        if (StringUtils.hasText(requestId)) {
            responseBuilder.header(HeaderConstants.HEADER_CORRELATION_ID, requestId);
        }
        return responseBuilder.body(response);
    }

    @ExceptionHandler(RetryableException.class)
    public ResponseEntity<?> handleRetryableException(
            RetryableException ex,
            HttpServletRequest request
    ) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(
                Map.<String, Object>of(
                        "timestamp", LocalDateTime.now(),
                        "status", HttpStatus.SERVICE_UNAVAILABLE.value(),
                        "error", "Service Unavailable",
                        "message", "Remote service is unavailable or timeout",
                        "path", request.getRequestURI()
                )
        );
    }

    /**
     * Phòng trường hợp FeignException bị lọt ra ngoài.
     */
    @ExceptionHandler(FeignException.class)
    public ResponseEntity<?> handleFeignException(
            FeignException ex,
            HttpServletRequest request
    ) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(
                Map.<String, Object>of(
                        "timestamp", LocalDateTime.now(),
                        "status", HttpStatus.BAD_GATEWAY.value(),
                        "error", "Bad Gateway",
                        "message", ex.getMessage(),
                        "path", request.getRequestURI()
                )
        );
    }
    public void returnError(Exception e) {
        log.error("AppException: {}", e.getMessage());
    }

    @ExceptionHandler(ResourceAlreadyExistsException.class)
    public ResponseEntity<ErrorResponse> handleResourceAlreadyExistsException(
            ResourceAlreadyExistsException exception,
            HttpServletRequest request
    ) {
        ErrorResponse response = new ErrorResponse(
                "RESOURCE_ALREADY_EXISTS",
                exception.getMessage(),
                HttpStatus.BAD_REQUEST.value()
        );

        log.error(
                "Resource already exists at {}: path={} message={}",
                Instant.now(),
                request.getRequestURI(),
                exception.getMessage()
        );

        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(response);
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ErrorResponse> handleBusinessException(
            BusinessException exception,
            HttpServletRequest request
    ) {
        ErrorResponse response = new ErrorResponse(
                exception.getCode(),
                exception.getMessage(),
                exception.getStatus().value()
        );

        log.error(
                "Business exception at {}: path={} code={} message={}",
                Instant.now(),
                request.getRequestURI(),
                exception.getCode(),
                exception.getMessage()
        );

        return ResponseEntity
                .status(exception.getStatus())
                .body(response);
    }
}
