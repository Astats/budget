package com.astats.budget.transfer.web;

import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/**
 * Answers that are files, sent while they are written (ADR 0020). Each holds a database connection until the client has
 * received it, so only a few run at once; otherwise slow clients could take all connections (ADR 0024).
 */
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class Downloads {

    static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private static final String RETRY_AFTER_SECONDS = "10";

    private final Semaphore places;
    private final Duration maxWait;

    Downloads(
            @Value("${budget.exports.max-concurrent}") int maxConcurrent,
            @Value("${budget.exports.max-wait}") Duration maxWait) {
        this.places = new Semaphore(maxConcurrent, true);
        this.maxWait = maxWait;
    }

    /** @param fileName must not contain anything from the user */
    ResponseEntity<StreamingResponseBody> of(MediaType type, String fileName, StreamingResponseBody content) {
        HttpServletResponse response = currentResponse();
        return ResponseEntity.ok()
                .contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fileName + "\"")
                .body(out -> {
                    // Here and not before: this code runs to its end, whatever happens to the request. The waiting
                    // thread is a virtual one and holds no connection, so it costs nothing.
                    takePlace();
                    try {
                        // Begins the response, and with it Spring Session saves the session. That must not happen
                        // within the transaction that reads the rows (ADR 0020). Spring ignores out.flush().
                        response.flushBuffer();
                        content.writeTo(out);
                    } finally {
                        places.release();
                    }
                });
    }

    /** The response hasn't begun yet, so a failure is still an ordinary 503. */
    private void takePlace() {
        try {
            if (places.tryAcquire(maxWait.toNanos(), TimeUnit.NANOSECONDS)) {
                return;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        var busy = new ErrorResponseException(HttpStatus.SERVICE_UNAVAILABLE);
        busy.getHeaders().set(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS);
        throw busy;
    }

    /** Asked for here because the body is written by another thread, which has no current request. */
    private static HttpServletResponse currentResponse() {
        ServletRequestAttributes attributes =
                (ServletRequestAttributes) RequestContextHolder.currentRequestAttributes();
        return Objects.requireNonNull(attributes.getResponse());
    }
}
