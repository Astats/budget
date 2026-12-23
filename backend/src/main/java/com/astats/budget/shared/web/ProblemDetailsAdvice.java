package com.astats.budget.shared.web;

import com.astats.budget.shared.ConflictException;
import com.astats.budget.shared.DomainException;
import com.astats.budget.shared.NotFoundException;
import com.astats.budget.shared.PreconditionFailedException;
import com.astats.budget.shared.PreconditionRequiredException;
import com.astats.budget.shared.UnprocessableEntityException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

/**
 * Turns every exception from a controller into an RFC 9457 problem (AD12, contract schema
 * {@code Problem}): {@code type} = {@code urn:budget:problem:<code>}, the status's reason phrase as
 * {@code title}, a stable {@code code}, the {@code requestId}, and {@code errors[]} for field
 * validation.
 *
 * <p>Security (T10, SEC-A10): bodies are built only from codes, field paths and status phrases.
 * Exception messages (which can contain SQL, class names, file paths or the client's own input) and
 * stack traces never reach the client; unexpected exceptions are logged with their stack trace and
 * answered with a generic 500.
 *
 * <p>Spring MVC's own exceptions all pass through {@link #handleExceptionInternal}, which replaces
 * Spring's default body (whose {@code detail} sometimes echoes input) with ours.
 */
@RestControllerAdvice
class ProblemDetailsAdvice extends ResponseEntityExceptionHandler {

    static final String TYPE_PREFIX = "urn:budget:problem:";
    static final String VALIDATION_FAILED = "validation-failed";

    private static final Logger log = LoggerFactory.getLogger(ProblemDetailsAdvice.class);

    /** Constraint annotation (Spring's last error code) → contract {@code FieldError.code}. */
    private static final Map<String, String> CONSTRAINT_CODES = Map.ofEntries(
            Map.entry("NotNull", "required"),
            Map.entry("NotBlank", "required"),
            Map.entry("NotEmpty", "required"),
            Map.entry("Min", "too-small"),
            Map.entry("DecimalMin", "too-small"),
            Map.entry("Positive", "too-small"),
            Map.entry("PositiveOrZero", "too-small"),
            Map.entry("Max", "too-large"),
            Map.entry("DecimalMax", "too-large"),
            Map.entry("Size", "invalid-size"),
            Map.entry("Pattern", "invalid-format"),
            Map.entry("Email", "invalid-format"),
            Map.entry("typeMismatch", "invalid-type"));

    /**
     * Status → {@code code} for errors raised by Spring MVC itself. Explicit rather than derived from
     * reason phrases: codes are a contract promise, and phrases change (413 is "Content Too Large"
     * since RFC 9110).
     */
    private static final Map<Integer, String> STATUS_CODES = Map.ofEntries(
            Map.entry(400, "bad-request"),
            Map.entry(404, "not-found"),
            Map.entry(405, "method-not-allowed"),
            Map.entry(406, "not-acceptable"),
            Map.entry(413, "payload-too-large"),
            Map.entry(415, "unsupported-media-type"),
            Map.entry(500, "internal-error"),
            Map.entry(503, "service-unavailable"));

    @ExceptionHandler(DomainException.class)
    ResponseEntity<ProblemDetail> handleDomain(DomainException ex, HttpServletRequest request) {
        HttpStatus status = switch (ex) {
            case NotFoundException e -> HttpStatus.NOT_FOUND;
            case ConflictException e -> HttpStatus.CONFLICT;
            case PreconditionFailedException e -> HttpStatus.PRECONDITION_FAILED;
            case PreconditionRequiredException e -> HttpStatus.PRECONDITION_REQUIRED;
            case UnprocessableEntityException e -> HttpStatus.UNPROCESSABLE_CONTENT;
        };
        log.debug("{} {}", status.value(), ex.code());
        return ResponseEntity.status(status).body(problem(status, ex.code(), request));
    }

    /** Anything unexpected: logged in full, answered with nothing but "internal-error". */
    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> handleUnexpected(Exception ex, HttpServletRequest request) throws Exception {
        if (ex instanceof AccessDeniedException || ex instanceof AuthenticationException) {
            throw ex; // Spring Security's ExceptionTranslationFilter turns these into 401/403
        }
        log.error("Unhandled exception", ex);
        HttpStatus status = HttpStatus.INTERNAL_SERVER_ERROR;
        return ResponseEntity.status(status).body(problem(status, "internal-error", request));
    }

    /** All Spring MVC exceptions (and {@code ErrorResponseException}s) end up here. */
    @Override
    protected @Nullable ResponseEntity<Object> handleExceptionInternal(
            Exception ex, @Nullable Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        HttpServletRequest servletRequest = Objects.requireNonNull(
                ((NativeWebRequest) request).getNativeRequest(HttpServletRequest.class), "servlet request");
        List<Map<String, String>> errors = fieldErrors(ex);
        String code = errors.isEmpty() ? codeFor(ex, status) : VALIDATION_FAILED;
        HttpStatusCode effectiveStatus = errors.isEmpty() ? status : HttpStatus.BAD_REQUEST;
        ProblemDetail problem = problem(effectiveStatus, code, servletRequest);
        if (!errors.isEmpty()) {
            problem.setProperty("errors", errors);
        }
        if (effectiveStatus.is5xxServerError()) {
            log.error("{} {}", effectiveStatus.value(), code, ex);
        } else {
            log.debug("{} {}: {}", effectiveStatus.value(), code, ex.toString());
        }
        return super.handleExceptionInternal(ex, problem, headers, effectiveStatus, request);
    }

    private static String codeFor(Exception ex, HttpStatusCode status) {
        if (ex instanceof HttpMessageNotReadableException) {
            return "malformed-json";
        }
        String code = STATUS_CODES.get(status.value());
        if (code != null) {
            return code;
        }
        return status.is4xxClientError() ? "bad-request" : "internal-error";
    }

    /** {@code errors[]} entries for validation and binding failures; empty for anything else. */
    private static List<Map<String, String>> fieldErrors(Exception ex) {
        List<Map<String, String>> errors = new ArrayList<>();
        switch (ex) {
            case BindingResult result -> addBindingErrors(result, errors);
            case HandlerMethodValidationException e ->
                e.getParameterValidationResults().forEach(result -> {
                    String parameter = Objects.requireNonNullElse(
                            result.getMethodParameter().getParameterName(), "");
                    result.getResolvableErrors()
                            .forEach(error -> errors.add(fieldError(parameter, constraintCode(error))));
                });
            case MissingServletRequestParameterException e -> errors.add(fieldError(e.getParameterName(), "required"));
            case MissingRequestHeaderException e -> errors.add(fieldError(e.getHeaderName(), "required"));
            case TypeMismatchException e ->
                errors.add(fieldError(Objects.requireNonNullElse(e.getPropertyName(), ""), "invalid-type"));
            case HttpMessageNotReadableException e -> addJsonErrors(e, errors);
            default -> {
                // not a field-level problem
            }
        }
        return errors;
    }

    private static void addBindingErrors(BindingResult result, List<Map<String, String>> errors) {
        result.getFieldErrors().forEach(error -> errors.add(fieldError(error.getField(), constraintCode(error))));
    }

    /**
     * Jackson failures that concern one property become field errors; syntax errors and a body of
     * the wrong shape stay {@code malformed-json}. Unknown properties are rejected (AD12): this also
     * blocks mass assignment of fields a client must not set.
     */
    private static void addJsonErrors(HttpMessageNotReadableException ex, List<Map<String, String>> errors) {
        if (!(ex.getCause() instanceof JacksonException jackson)) {
            return;
        }
        String path = jsonPath(jackson.getPath());
        if (path.isEmpty()) {
            return;
        }
        switch (jackson) {
            case UnrecognizedPropertyException e -> errors.add(fieldError(path, "unknown-property"));
            case MismatchedInputException e -> errors.add(fieldError(path, "invalid-type"));
            default -> {
                // syntax error at a known position: still malformed JSON
            }
        }
    }

    /** {@code items[2].date}, as the contract's {@code FieldError.field} describes. */
    static String jsonPath(List<JacksonException.Reference> references) {
        StringBuilder path = new StringBuilder();
        for (JacksonException.Reference reference : references) {
            String name = reference.getPropertyName();
            if (name != null) {
                if (!path.isEmpty()) {
                    path.append('.');
                }
                path.append(name);
            } else if (reference.getIndex() >= 0) {
                path.append('[').append(reference.getIndex()).append(']');
            }
        }
        return path.toString();
    }

    private static String constraintCode(MessageSourceResolvable error) {
        String[] codes = error.getCodes();
        if (codes == null || codes.length == 0) {
            return "invalid";
        }
        return CONSTRAINT_CODES.getOrDefault(codes[codes.length - 1], "invalid");
    }

    private static Map<String, String> fieldError(String field, String code) {
        return Map.of("field", field, "code", code);
    }

    private static ProblemDetail problem(HttpStatusCode status, String code, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatus(status);
        problem.setType(URI.create(TYPE_PREFIX + code));
        HttpStatus known = HttpStatus.resolve(status.value());
        problem.setTitle(known == null ? "Error" : known.getReasonPhrase());
        problem.setProperty("code", code);
        String requestId = RequestIdFilter.requestId(request);
        if (requestId != null) {
            problem.setProperty("requestId", requestId);
        }
        return problem;
    }
}
