package com.astats.budget.account.security;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Who may sign in where, for how long, and how often they may call (docs/architecture.md §7). Checked
 * at startup, so a missing variable stops the app instead of the first sign-in.
 *
 * @param publicBaseUrl origin the browser sees, without a trailing slash. Redirects are built from it
 *     and never from the request's {@code Host} header, which a client controls.
 */
@ConfigurationProperties("budget")
@Validated
record AccessProperties(
        @NotNull @Pattern(regexp = "https?://[^/]+") String publicBaseUrl,
        @NotNull @Valid Oidc oidc,
        @NotNull @Valid Session session,
        @NotNull @Valid RateLimit rateLimit) {

    /** @param registrationId part of the callback URL registered at the identity provider */
    record Oidc(
            @NotBlank String registrationId,
            @NotNull URI issuerUri,
            @NotBlank String clientId,
            @NotBlank String clientSecret,
            @NotNull LogoutStyle logoutStyle) {

        @Override
        public String toString() {
            return "Oidc[registrationId=" + registrationId + ", issuerUri=" + issuerUri + "]"; // no secret
        }
    }

    /** The idle timeout is Spring Session's own setting ({@code spring.session.timeout}). */
    record Session(@NotNull Duration absoluteTimeout) {}

    /** @param transfersPerHour imports and restores, which are expensive */
    record RateLimit(
            @Positive int requestsPerMinute, @Positive int transfersPerHour) {}

    enum LogoutStyle {
        /** RP-initiated logout as standardised by OpenID Connect (Keycloak). */
        OIDC,
        /** Amazon Cognito's own {@code /logout} endpoint. */
        COGNITO
    }

    String url(String path) {
        return publicBaseUrl + path;
    }
}
