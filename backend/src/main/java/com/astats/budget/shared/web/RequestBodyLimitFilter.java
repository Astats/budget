package com.astats.budget.shared.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.server.ContentTooLargeException;

/**
 * Refuses request bodies over 64 KB, or 20 MB for an account export (BUILD_PLAN §4.3); Tomcat only limits form posts. Runs after Spring
 * Security, so an anonymous request gets its 401 first.
 */
@Component // no @Order: last, after Spring Security
class RequestBodyLimitFilter extends OncePerRequestFilter {

    private static final int MAX_BYTES = 64 * 1024;

    private static final String RESTORE_PATH = "/api/v1/account/restore";
    private static final int MAX_RESTORE_BYTES = 20 * 1024 * 1024;

    /** Takes only a file, whose size {@code spring.servlet.multipart} limits. */
    private static final String UPLOAD_PATH = "/api/v1/imports";

    private final ProblemWriter problems;

    RequestBodyLimitFilter(ProblemWriter problems) {
        this.problems = problems;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return UPLOAD_PATH.equals(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        int limit = RESTORE_PATH.equals(request.getRequestURI()) ? MAX_RESTORE_BYTES : MAX_BYTES;
        if (request.getContentLengthLong() > limit) {
            problems.write(request, response, HttpStatus.CONTENT_TOO_LARGE, "payload-too-large");
            return;
        }
        chain.doFilter(new LimitedRequest(request, limit), response);
    }

    /** A chunked request doesn't announce its length, so its bytes are counted while they are read. */
    private static final class LimitedRequest extends HttpServletRequestWrapper {

        private final int limit;

        LimitedRequest(HttpServletRequest request, int limit) {
            super(request);
            this.limit = limit;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            return new LimitedInputStream(super.getInputStream(), limit);
        }
    }

    private static final class LimitedInputStream extends ServletInputStream {

        private final ServletInputStream body;
        private final int limit;
        private long count;

        LimitedInputStream(ServletInputStream body, int limit) {
            this.body = body;
            this.limit = limit;
        }

        @Override
        public int read() throws IOException {
            int value = body.read();
            if (value >= 0) {
                count(1);
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int read = body.read(buffer, offset, length);
            if (read > 0) {
                count(read);
            }
            return read;
        }

        /** The exception becomes a 413 in {@link ProblemDetailsAdvice}. */
        private void count(int read) {
            count += read;
            if (count > limit) {
                throw new ContentTooLargeException(null);
            }
        }

        @Override
        public boolean isFinished() {
            return body.isFinished();
        }

        @Override
        public boolean isReady() {
            return body.isReady();
        }

        @Override
        public void setReadListener(ReadListener listener) {
            body.setReadListener(listener);
        }
    }
}
