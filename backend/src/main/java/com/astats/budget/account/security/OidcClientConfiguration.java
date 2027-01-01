package com.astats.budget.account.security;

import io.micrometer.observation.ObservationRegistry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.ClientRegistrations;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.SupplierClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;

/** This application as a client of the identity provider: Keycloak locally, Cognito on AWS (AD8). */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class OidcClientConfiguration {

    static final String CALLBACK_PATH = "/login/oauth2/code/";

    /**
     * Reads the provider's endpoints from its discovery document at the first sign-in, not at startup:
     * the app starts, and existing sessions keep working, while the provider is down. A failed attempt
     * is repeated by the next sign-in.
     */
    @Bean
    ClientRegistrationRepository clientRegistrationRepository(
            AccessProperties properties, ObservationRegistry observations) {
        return new SupplierClientRegistrationRepository(() -> new InMemoryClientRegistrationRepository(
                ProviderCalls.observe("budget.oidc.discover", observations, () -> discover(properties))));
    }

    private static ClientRegistration discover(AccessProperties properties) {
        AccessProperties.Oidc oidc = properties.oidc();
        return withClientSettings(
                        ClientRegistrations.fromIssuerLocation(oidc.issuerUri().toString()), properties)
                .build();
    }

    static ClientRegistration.Builder withClientSettings(
            ClientRegistration.Builder provider, AccessProperties properties) {
        AccessProperties.Oidc oidc = properties.oidc();
        return provider.registrationId(oidc.registrationId())
                .clientId(oidc.clientId())
                .clientSecret(oidc.clientSecret())
                .scope("openid", "email", "profile")
                .redirectUri(properties.url(CALLBACK_PATH + oidc.registrationId()))
                // Spring Security's default since 7.0; explicit because BUILD_PLAN §6.2 requires it.
                .clientSettings(ClientRegistration.ClientSettings.builder()
                        .requireProofKey(true)
                        .build());
    }

    /**
     * Discards the access and refresh tokens: we never call an API with them, and what isn't stored
     * can't leak. The default would keep them in memory for ever, and the session-based alternative
     * would write them, and the client secret, to the database (ADR 0009).
     */
    @Bean
    OAuth2AuthorizedClientRepository authorizedClientRepository() {
        return new OAuth2AuthorizedClientRepository() {
            @Override
            @SuppressWarnings("TypeParameterUnusedInFormals") // reason: the interface declares it so
            public <T extends OAuth2AuthorizedClient> @Nullable T loadAuthorizedClient(
                    String clientRegistrationId, Authentication principal, HttpServletRequest request) {
                return null;
            }

            @Override
            public void saveAuthorizedClient(
                    OAuth2AuthorizedClient authorizedClient,
                    Authentication principal,
                    HttpServletRequest request,
                    HttpServletResponse response) {
                // discarded, see above
            }

            @Override
            public void removeAuthorizedClient(
                    String clientRegistrationId,
                    Authentication principal,
                    HttpServletRequest request,
                    HttpServletResponse response) {
                // nothing was stored
            }
        };
    }
}
