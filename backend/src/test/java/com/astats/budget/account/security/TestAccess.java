package com.astats.budget.account.security;

import com.astats.budget.account.security.AccessProperties.LogoutStyle;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;

/** Settings and a provider as its discovery document would describe it. */
final class TestAccess {

    static final String ISSUER = "https://idp.test/realms/budget";

    private TestAccess() {}

    static AccessProperties properties(LogoutStyle style) {
        return new AccessProperties(
                "https://budget.test",
                new AccessProperties.Oidc("idp", URI.create(ISSUER), "budget-web", "test-only", style),
                new AccessProperties.Session(Duration.ofHours(12)),
                new AccessProperties.RateLimit(300, 10));
    }

    static ClientRegistration registration(LogoutStyle style, String jwksUri) {
        ClientRegistration.Builder provider = ClientRegistration.withRegistrationId("any")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .issuerUri(ISSUER)
                .authorizationUri("https://login.idp.test/oauth2/authorize")
                .tokenUri("https://login.idp.test/oauth2/token")
                .jwkSetUri(jwksUri)
                .providerConfigurationMetadata(Map.of("end_session_endpoint", ISSUER + "/logout"));
        return OidcClientConfiguration.withClientSettings(provider, properties(style))
                .build();
    }
}
