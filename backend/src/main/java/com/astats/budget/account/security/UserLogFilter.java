package com.astats.budget.account.security;

import com.astats.budget.shared.CurrentUser;
import com.astats.budget.shared.web.RequestIdFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Adds the signed-in user's internal id to the log lines of a request. {@link RequestIdFilter} removes it: the last
 * line of a request is written after Spring Security's filters have ended.
 */
class UserLogFilter extends OncePerRequestFilter {

    private final CurrentUser currentUser;

    UserLogFilter(CurrentUser currentUser) {
        this.currentUser = currentUser;
    }

    /** An export ends in a second dispatch, in another thread. */
    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        currentUser.id().ifPresent(id -> MDC.put(RequestIdFilter.USER_MDC_KEY, id.toString()));
        chain.doFilter(request, response);
    }
}
