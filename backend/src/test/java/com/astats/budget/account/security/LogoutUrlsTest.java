package com.astats.budget.account.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.astats.budget.account.security.AccessProperties.LogoutStyle;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;

class LogoutUrlsTest {

    @Test
    @DisplayName("OpenID Connect: the end_session_endpoint from the provider's metadata")
    void openIdConnect() {
        assertThat(logoutUrl(LogoutStyle.OIDC))
                .isEqualTo("https://idp.test/realms/budget/logout?client_id=budget-web"
                        + "&post_logout_redirect_uri=https%3A%2F%2Fbudget.test%2Fsigned-out");
    }

    @Test
    @DisplayName("Cognito: /logout on the login domain, with its own parameter name")
    void cognito() {
        assertThat(logoutUrl(LogoutStyle.COGNITO))
                .isEqualTo("https://login.idp.test/logout?client_id=budget-web"
                        + "&logout_uri=https%3A%2F%2Fbudget.test%2Fsigned-out");
    }

    private static String logoutUrl(LogoutStyle style) {
        var registrations =
                new InMemoryClientRegistrationRepository(TestAccess.registration(style, "https://login.idp.test/jwks"));
        return new LogoutUrls(registrations, TestAccess.properties(style))
                .logoutUrl()
                .toString();
    }
}
