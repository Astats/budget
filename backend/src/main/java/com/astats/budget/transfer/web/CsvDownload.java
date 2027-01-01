package com.astats.budget.transfer.web;

import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/** An answer that is a CSV file, sent while it is written (ADR 0020). */
final class CsvDownload {

    private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private CsvDownload() {}

    /** @param fileName must not contain anything from the user */
    static ResponseEntity<StreamingResponseBody> of(String fileName, StreamingResponseBody content) {
        HttpServletResponse response = currentResponse();
        return ResponseEntity.ok()
                .contentType(CSV)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fileName + "\"")
                .body(out -> {
                    // Begins the response, and with it Spring Session saves the session. That must not happen
                    // within the transaction that reads the rows (ADR 0020). Spring ignores out.flush().
                    response.flushBuffer();
                    content.writeTo(out);
                });
    }

    /** Asked for here because the body is written by another thread, which has no current request. */
    private static HttpServletResponse currentResponse() {
        ServletRequestAttributes attributes =
                (ServletRequestAttributes) RequestContextHolder.currentRequestAttributes();
        return Objects.requireNonNull(attributes.getResponse());
    }
}
