package com.astats.budget.account.security;

import com.astats.budget.shared.CurrentUser;
import com.astats.budget.shared.web.ProblemWriter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Limits how often a signed-in user may call the API (BUILD_PLAN §6.1). Runs after authorization, so
 * the user is known and rejected requests cost nothing. Requests without a user pass: the few public
 * operations are cheap, and only the edge can limit by IP address.
 */
class RateLimitFilter extends OncePerRequestFilter {

    /** Expensive uploads (Steps 3.2 and 3.3), limited in addition to the general limit. */
    private static final Set<String> TRANSFER_PATHS = Set.of("/api/v1/imports", "/api/v1/account/restore");

    private final CurrentUser currentUser;
    private final ProblemWriter problems;
    private final RateLimiter requests;
    private final RateLimiter transfers;

    RateLimitFilter(AccessProperties.RateLimit limits, Clock clock, CurrentUser currentUser, ProblemWriter problems) {
        this.currentUser = currentUser;
        this.problems = problems;
        this.requests = new RateLimiter(limits.requestsPerMinute(), Duration.ofMinutes(1), clock);
        this.transfers = new RateLimiter(limits.transfersPerHour(), Duration.ofHours(1), clock);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Optional<UUID> userId = currentUser.id();
        long wait = userId.map(id -> secondsToWait(id, request)).orElse(0L);
        if (wait > 0) {
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(wait));
            problems.write(request, response, HttpStatus.TOO_MANY_REQUESTS, "rate-limited");
            return;
        }
        chain.doFilter(request, response);
    }

    private long secondsToWait(UUID userId, HttpServletRequest request) {
        long wait = requests.secondsToWait(userId);
        if (wait == 0 && isTransfer(request)) {
            return transfers.secondsToWait(userId);
        }
        return wait;
    }

    private static boolean isTransfer(HttpServletRequest request) {
        return HttpMethod.POST.matches(request.getMethod()) && TRANSFER_PATHS.contains(request.getRequestURI());
    }
}
