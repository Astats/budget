package com.astats.budget.account.security;

import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;

/**
 * Accepts the CSRF token only from the header. Spring Security's own handlers also look for a form field, and for
 * that Tomcat would read a whole upload into memory before anybody knows who sends it.
 *
 * <p>The token is compared as it is, without Spring's XOR mask: that hides tokens in pages, and ours is only ever
 * in a cookie.
 */
class HeaderCsrfTokenRequestHandler extends CsrfTokenRequestAttributeHandler {

    HeaderCsrfTokenRequestHandler() {
        // Loads the token for every request, so that every browser gets the cookie.
        setCsrfRequestAttributeName(null);
    }

    @Override
    public @Nullable String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken csrfToken) {
        return request.getHeader(csrfToken.getHeaderName());
    }
}
