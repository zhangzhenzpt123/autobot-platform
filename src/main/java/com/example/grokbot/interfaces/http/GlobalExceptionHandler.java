package com.example.grokbot.interfaces.http;

import com.example.grokbot.common.error.ApprovalRequiredException;
import com.example.grokbot.common.error.ConflictException;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.error.PlatformException;
import com.example.grokbot.common.error.PolicyDeniedException;
import com.example.grokbot.common.error.RuntimeExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.support.WebExchangeBindException;
import org.springframework.web.server.ResponseStatusException;

/** Maps domain errors to RFC 7807 problem responses with stable codes. */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(NotFoundException.class)
    public ProblemDetail notFound(NotFoundException ex) {
        return problem(HttpStatus.NOT_FOUND, ex);
    }

    @ExceptionHandler(ConflictException.class)
    public ProblemDetail conflict(ConflictException ex) {
        return problem(HttpStatus.CONFLICT, ex);
    }

    @ExceptionHandler(InvalidRequestException.class)
    public ProblemDetail invalid(InvalidRequestException ex) {
        return problem(HttpStatus.BAD_REQUEST, ex);
    }

    @ExceptionHandler(WebExchangeBindException.class)
    public ProblemDetail validation(WebExchangeBindException ex) {
        ProblemDetail detail = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST);
        detail.setTitle("Validation failed");
        detail.setDetail(ex.getReason() == null ? "Request body is invalid" : ex.getReason());
        detail.setProperty("code", "INVALID_REQUEST");
        return detail;
    }

    @ExceptionHandler(PolicyDeniedException.class)
    public ProblemDetail denied(PolicyDeniedException ex) {
        return problem(HttpStatus.FORBIDDEN, ex);
    }

    @ExceptionHandler(ApprovalRequiredException.class)
    public ProblemDetail approvalRequired(ApprovalRequiredException ex) {
        return problem(HttpStatus.CONFLICT, ex);
    }

    @ExceptionHandler(RuntimeExecutionException.class)
    public ProblemDetail runtime(RuntimeExecutionException ex) {
        log.error("Runtime failure", ex);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, ex);
    }

    @ExceptionHandler(PlatformException.class)
    public ProblemDetail platform(PlatformException ex) {
        return problem(HttpStatus.BAD_REQUEST, ex);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ProblemDetail responseStatus(ResponseStatusException ex) {
        ProblemDetail detail = ProblemDetail.forStatus(ex.getStatusCode());
        detail.setTitle(ex.getReason() == null ? "Request failed" : ex.getReason());
        detail.setProperty("code", "REQUEST_FAILED");
        return detail;
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail unexpected(Exception ex) {
        log.error("Unhandled exception", ex);
        ProblemDetail detail = ProblemDetail.forStatus(HttpStatus.INTERNAL_SERVER_ERROR);
        detail.setTitle("Internal server error");
        detail.setDetail(ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
        detail.setProperty("code", "INTERNAL_ERROR");
        return detail;
    }

    private ProblemDetail problem(HttpStatus status, PlatformException ex) {
        ProblemDetail detail = ProblemDetail.forStatus(status);
        detail.setTitle(ex.code());
        detail.setDetail(ex.getMessage());
        detail.setProperty("code", ex.code());
        if (!ex.details().isEmpty()) {
            detail.setProperty("details", ex.details());
        }
        return detail;
    }
}
