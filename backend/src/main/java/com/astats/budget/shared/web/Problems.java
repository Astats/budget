package com.astats.budget.shared.web;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;

/** Builds the contract's {@code Problem} bodies, and the codes for errors that have no specific one. */
final class Problems {

    static final String TYPE_PREFIX = "urn:budget:problem:";

    /**
     * Status → {@code code} for errors raised by Spring MVC or the servlet container. Explicit rather
     * than derived from reason phrases: codes are a contract promise, and phrases change (413 is
     * "Content Too Large" since RFC 9110).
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

    private Problems() {}

    static String codeFor(HttpStatusCode status) {
        String code = STATUS_CODES.get(status.value());
        if (code != null) {
            return code;
        }
        return status.is4xxClientError() ? "bad-request" : "internal-error";
    }

    static ProblemDetail problem(HttpStatusCode status, String code, HttpServletRequest request) {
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
