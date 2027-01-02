package com.astats.budget.account.security;

import com.astats.budget.account.internal.AuditLog;
import com.astats.budget.shared.CurrentUser;
import com.astats.budget.shared.web.ProblemWriter;
import jakarta.servlet.DispatcherType;
import java.time.Clock;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.LogoutConfigurer;
import org.springframework.security.config.annotation.web.configurers.RequestCacheConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Backend-for-frontend security (AD7, BUILD_PLAN §6.2): sign-in through the identity provider, a
 * session cookie for the browser, CSRF tokens, and problem details instead of redirects for API calls.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AccessProperties.class)
// The `migrate` profile runs without a web server: there is nothing to secure, and HttpSecurity
// does not exist there.
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class SecurityConfig {

    /** Actuator listens only on the private management port, which no proxy or load balancer routes. */
    @Bean
    @Order(1)
    SecurityFilterChain managementSecurityFilterChain(HttpSecurity http) throws Exception {
        return http.securityMatcher(EndpointRequest.toAnyEndpoint())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(RequestCacheConfigurer::disable)
                .csrf(csrf -> csrf.spa())
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                .build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain applicationSecurityFilterChain(
            HttpSecurity http,
            OidcSignIn signIn,
            AccessProperties properties,
            ProblemWriter problems,
            CurrentUser currentUser,
            AuditLog audit,
            Clock clock)
            throws Exception {
        return http.authorizeHttpRequests(requests -> requests
                        // The container forwards errors to ProblemErrorController in a second dispatch.
                        .dispatcherTypeMatchers(DispatcherType.ERROR)
                        .permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/info")
                        .permitAll() // public in the contract (security: [])
                        .requestMatchers("/api/**")
                        .authenticated()
                        // The sign-in paths are answered by filters before this one. Nothing else exists.
                        .anyRequest()
                        .denyAll())
                .oauth2Login(login -> login
                        // Never rendered (see the entry point). Setting it keeps Spring Security from
                        // generating a login page, for which it would contact the provider at startup.
                        .loginPage("/login")
                        .userInfoEndpoint(userInfo -> userInfo.oidcUserService(signIn))
                        .successHandler(signIn)
                        .failureHandler(signIn)
                        .withObjectPostProcessor(whenSignInCannotStart(signIn)))
                // Signing out is POST /api/v1/auth/logout (AuthController).
                .logout(LogoutConfigurer::disable)
                .csrf(csrf -> csrf.spa()
                        .csrfTokenRepository(csrfCookie())
                        .csrfTokenRequestHandler(new HeaderCsrfTokenRequestHandler()))
                // API calls are never replayed after sign-in, and saving them would create sessions.
                .requestCache(RequestCacheConfigurer::disable)
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(unauthenticated(problems))
                        .accessDeniedHandler(accessDenied(problems)))
                .addFilterBefore(
                        new AbsoluteTimeoutFilter(properties, clock, currentUser, audit),
                        SecurityContextHolderFilter.class)
                .addFilterAfter(new UserLogFilter(currentUser), SecurityContextHolderFilter.class)
                .addFilterAfter(
                        new RateLimitFilter(properties.rateLimit(), clock, currentUser, problems),
                        AuthorizationFilter.class)
                .build();
    }

    /**
     * The filter that sends the browser to the provider has its own failure handler, which
     * {@code oauth2Login} doesn't expose. By default a person would see a bare 500 when the provider is
     * down.
     */
    private static ObjectPostProcessor<OAuth2AuthorizationRequestRedirectFilter> whenSignInCannotStart(
            OidcSignIn signIn) {
        return new ObjectPostProcessor<>() {
            @Override
            public <T extends OAuth2AuthorizationRequestRedirectFilter> T postProcess(T filter) {
                filter.setAuthenticationFailureHandler(signIn);
                return filter;
            }
        };
    }

    /** Readable by JavaScript on purpose: the SPA copies it into the {@code X-XSRF-TOKEN} header. */
    private static CookieCsrfTokenRepository csrfCookie() {
        CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        // TLS ends at the proxy, so the request itself never looks secure.
        repository.setCookieCustomizer(cookie -> cookie.secure(true).sameSite("Lax"));
        return repository;
    }

    /** 401 instead of a redirect: a {@code fetch} can't follow one to the identity provider's page. */
    private static AuthenticationEntryPoint unauthenticated(ProblemWriter problems) {
        return (request, response, exception) ->
                problems.write(request, response, HttpStatus.UNAUTHORIZED, "unauthenticated");
    }

    private static AccessDeniedHandler accessDenied(ProblemWriter problems) {
        return (request, response, exception) -> problems.write(
                request,
                response,
                HttpStatus.FORBIDDEN,
                exception instanceof CsrfException ? "invalid-csrf-token" : "forbidden");
    }

    /**
     * Spring Session's transactions must not go through the JPA transaction manager: that asks for the
     * current user when a transaction begins (ADR 0008), the current user comes from the session, and
     * the session is what is being loaded, which would recurse for ever. Found by its name.
     *
     * <p>The two managers don't know each other. Within a JPA transaction, this one would take the same
     * connection and commit the other's work. A session is also used when a response begins, so a streamed one
     * must begin before its transaction (ADR 0020).
     */
    @Bean
    TransactionOperations springSessionTransactionOperations(DataSource dataSource) {
        TransactionTemplate transaction = new TransactionTemplate(new JdbcTransactionManager(dataSource));
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return new TransactionOperations() {
            @Override
            public <T extends @Nullable Object> T execute(TransactionCallback<T> action) {
                if (TransactionSynchronizationManager.isActualTransactionActive()) {
                    throw new IllegalStateException("a session can't be used within another transaction");
                }
                return transaction.execute(action);
            }
        };
    }
}
