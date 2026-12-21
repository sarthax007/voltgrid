package com.ev.charging.bff.controller;

import com.ev.charging.bff.client.DownstreamServiceException;
import com.ev.charging.bff.security.TraceIdFilter;
import com.ev.charging.shared.model.ErrorBody;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Slf4j
@RestControllerAdvice
public class BffExceptionHandler {

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ErrorBody> handleResponseStatus(
            ResponseStatusException ex,
            HttpServletRequest request) {
        String traceId = traceId(request);
        String msg = ex.getReason() != null ? ex.getReason() : ex.getMessage();
        String code = HttpStatus.resolve(ex.getStatusCode().value()) != null
                ? HttpStatus.resolve(ex.getStatusCode().value()).name()
                : "BFF_ERROR";
        return ResponseEntity.status(ex.getStatusCode())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorBody(code, msg, traceId));
    }

    @ExceptionHandler(DownstreamServiceException.class)
    public ResponseEntity<ErrorBody> handleDownstream(
            DownstreamServiceException ex,
            HttpServletRequest request) {
        String traceId = traceId(request);
        // Never leak internal service names or host details externally on 5xx errors
        if (ex.getStatus().is5xxServerError()) {
            log.warn("Upstream failure masked for traceId={} service={} status={}",
                    traceId, ex.getService(), ex.getStatus().value());
            return ResponseEntity.status(ex.getStatus())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ErrorBody(
                            "SERVICE_UNAVAILABLE",
                            "Service temporarily unavailable; please retry shortly",
                            traceId));
        }
        return ResponseEntity.status(ex.getStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorBody(ex.getCode(), ex.getMessage(), traceId));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorBody> handleValidation(
            MethodArgumentNotValidException ex,
            HttpServletRequest request) {
        String traceId = traceId(request);
        String msg = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                .findFirst()
                .orElse("Request validation failed");
        return ResponseEntity.badRequest()
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorBody("VALIDATION_ERROR", msg, traceId));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ErrorBody> handleMissingParam(
            MissingServletRequestParameterException ex,
            HttpServletRequest request) {
        return ResponseEntity.badRequest()
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorBody("MISSING_PARAMETER", ex.getMessage(), traceId(request)));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorBody> handleUnexpected(
            Exception ex,
            HttpServletRequest request) {
        String traceId = traceId(request);
        log.error("Unhandled BFF error traceId={}: {}", traceId, ex.getMessage(), ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorBody("INTERNAL_ERROR", "Unexpected gateway error", traceId));
    }

    private static String traceId(HttpServletRequest request) {
        Object attr = request.getAttribute(TraceIdFilter.TRACE_ID_ATTR);
        if (attr instanceof String s && !s.isBlank()) {
            return s;
        }
        String header = request.getHeader(TraceIdFilter.TRACE_ID_HEADER);
        return (header != null && !header.isBlank()) ? header.trim() : UUID.randomUUID().toString();
    }
}
