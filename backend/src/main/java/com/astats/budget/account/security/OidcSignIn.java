package com.astats.budget.account.security;

import static java.util.Objects.requireNonNull;

import com.astats.budget.account.AuditEvent;
import com.astats.budget.account.internal.AuditLog;
import com.astats.budget.account.internal.SignInService;
import com.astats.budget.account.internal.SignInService.Identity;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

/** Our part of {@code oauth2Login}: what happens once the identity provider has answered. */
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class OidcSignIn
        implements OAuth2UserService<OidcUserRequest, OidcUser>,
                AuthenticationSuccessHandler,
                AuthenticationFailureHandler {

    /** The SPA shows a "sign-in failed" message for this query parameter. */
    static final String FAILURE_PATH = "/?sign-in=failed";

    private static final Logger log = LoggerFactory.getLogger(OidcSignIn.class);
    private static final Pattern ERROR_CODE = Pattern.compile("[a-z_]{1,64}");

    private final SignInService signIn;
    private final AuditLog audit;
    private final AccessProperties properties;
    private final Counter successes;
    private final Counter failures;

    OidcSignIn(SignInService signIn, AuditLog audit, AccessProperties properties, MeterRegistry meters) {
        this.signIn = signIn;
        this.audit = audit;
        this.properties = properties;
        this.successes = Counter.builder("budget.login.success")
                .description("Completed sign-ins")
                .register(meters);
        // Without the reason: a client can choose it, and every value would be a new time series.
        this.failures = Counter.builder("budget.login.failure")
                .description("Failed sign-ins")
                .register(meters);
    }

    /** Called after Spring Security has validated the ID token (signature, issuer, audience, expiry, nonce). */
    @Override
    public OidcUser loadUser(OidcUserRequest request) {
        OidcIdToken token = request.getIdToken();
        String verifiedEmail = Boolean.TRUE.equals(token.getEmailVerified()) ? token.getEmail() : null;
        Identity identity = new Identity(
                requireNonNull(token.getIssuer(), "iss").toString(),
                requireNonNull(token.getSubject(), "sub"),
                verifiedEmail,
                token.getFullName());
        return new SignedInUser(signIn.signIn(identity), token);
    }

    @Override
    public void onAuthenticationSuccess(
            HttpServletRequest request, HttpServletResponse response, Authentication authentication)
            throws IOException {
        successes.increment();
        response.sendRedirect(properties.url("/"));
    }

    @Override
    public void onAuthenticationFailure(
            HttpServletRequest request, HttpServletResponse response, AuthenticationException exception)
            throws IOException {
        String reason = reason(exception);
        failures.increment();
        // The cause's type tells "provider unreachable" from "bad callback"; its message may echo input.
        log.warn(
                "Sign-in failed: {} ({})",
                reason,
                NestedExceptionUtils.getMostSpecificCause(exception).getClass().getName());
        audit.recordWithoutUser(AuditEvent.LOGIN_FAILURE, Map.of("reason", reason));
        response.sendRedirect(properties.url(FAILURE_PATH));
    }

    /** The code can come from the callback's {@code error} parameter, so anything unusual is dropped. */
    static String reason(AuthenticationException exception) {
        if (exception instanceof OAuth2AuthenticationException oauth2) {
            String code = oauth2.getError().getErrorCode();
            if (ERROR_CODE.matcher(code).matches()) {
                return code;
            }
        }
        return "other";
    }
}
