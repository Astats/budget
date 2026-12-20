package com.astats.budget.account.security;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.CsrfConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Skeleton security: Actuator endpoints are open (they listen only on the private management port,
 * which no proxy or load balancer routes), public API operations are open, and everything else is
 * denied until Step 1.3 adds the OIDC login and the session-based API chain. Denying by default
 * means a forgotten rule fails closed.
 */
@Configuration(proxyBeanMethods = false)
// The `migrate` profile runs without a web server: there is nothing to secure, and HttpSecurity
// does not exist there.
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class SecurityConfig {

    @Bean
    @Order(1)
    SecurityFilterChain managementSecurityFilterChain(HttpSecurity http) throws Exception {
        return statelessWithoutSessions(http)
                .securityMatcher(EndpointRequest.toAnyEndpoint())
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                .build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain applicationSecurityFilterChain(HttpSecurity http) throws Exception {
        return statelessWithoutSessions(http)
                .authorizeHttpRequests(requests -> requests.requestMatchers(HttpMethod.GET, "/api/v1/info")
                        .permitAll() // public in the contract (security: [])
                        .anyRequest()
                        .denyAll())
                .build();
    }

    /**
     * No HTTP sessions yet: by default Spring Security saves a denied request (to replay it after
     * login) and the CSRF token in the session, which would create a JDBC session before Step 1.3
     * creates its tables.
     */
    private static HttpSecurity statelessWithoutSessions(HttpSecurity http) throws Exception {
        return http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                // SPA mode (BUILD_PLAN §6.2): the token lives in the XSRF-TOKEN cookie and comes back
                // in the X-XSRF-TOKEN header. The default repository would keep it in the HTTP session.
                .csrf(CsrfConfigurer::spa);
    }
}
