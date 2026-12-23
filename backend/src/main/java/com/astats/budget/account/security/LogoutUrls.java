package com.astats.budget.account.security;

import java.net.URI;
import java.util.Objects;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

/** Where the browser goes to end the identity provider's own session after ours. */
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class LogoutUrls {

    /** Must be registered at the identity provider as an allowed URL after logout. */
    static final String SIGNED_OUT_PATH = "/signed-out";

    private final ClientRegistrationRepository registrations;
    private final AccessProperties properties;

    LogoutUrls(ClientRegistrationRepository registrations, AccessProperties properties) {
        this.registrations = registrations;
        this.properties = properties;
    }

    /**
     * Without an {@code id_token_hint}: this URL goes to the browser, which must never see a token
     * (AD7), and an ID token in a URL would end up in histories and logs. The price is that Keycloak
     * asks the user to confirm (ADR 0009).
     */
    public URI logoutUrl() {
        String id = properties.oidc().registrationId();
        ClientRegistration registration =
                Objects.requireNonNull(registrations.findByRegistrationId(id), "client registration");
        return switch (properties.oidc().logoutStyle()) {
            case OIDC -> openIdConnect(registration);
            case COGNITO -> cognito(registration);
        };
    }

    private URI openIdConnect(ClientRegistration registration) {
        Object endpoint =
                registration.getProviderDetails().getConfigurationMetadata().get("end_session_endpoint");
        return url(
                Objects.requireNonNull(endpoint, "end_session_endpoint").toString(),
                registration,
                "post_logout_redirect_uri");
    }

    /** Cognito publishes no logout endpoint; it is next to {@code /oauth2/authorize} on the login domain. */
    private URI cognito(ClientRegistration registration) {
        String endpoint = UriComponentsBuilder.fromUriString(Objects.requireNonNull(
                        registration.getProviderDetails().getAuthorizationUri(), "authorization_endpoint"))
                .replacePath("/logout")
                .replaceQuery(null)
                .toUriString();
        return url(endpoint, registration, "logout_uri");
    }

    private URI url(String endpoint, ClientRegistration registration, String returnParameter) {
        return UriComponentsBuilder.fromUriString(endpoint)
                .queryParam("client_id", "{clientId}")
                .queryParam(returnParameter, "{returnTo}")
                .encode()
                .buildAndExpand(registration.getClientId(), properties.url(SIGNED_OUT_PATH))
                .toUri();
    }
}
