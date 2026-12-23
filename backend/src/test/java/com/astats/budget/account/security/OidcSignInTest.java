package com.astats.budget.account.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;

class OidcSignInTest {

    @DisplayName("only plain error codes reach the log and the audit log")
    @ParameterizedTest
    @CsvSource({"access_denied, access_denied", "alice@example.test, other", "'x\nforged log line', other"})
    void reason(String errorCode, String expected) {
        assertThat(OidcSignIn.reason(new OAuth2AuthenticationException(errorCode)))
                .isEqualTo(expected);
    }

    @Test
    void otherExceptions() {
        assertThat(OidcSignIn.reason(new BadCredentialsException("secret"))).isEqualTo("other");
    }

    @Test
    @DisplayName("the principal is named by our user id and doesn't print its claims")
    void principal() {
        UUID id = new UUID(0, 1);
        Instant now = Instant.EPOCH;
        var token = new OidcIdToken("raw", now, now.plusSeconds(1), Map.of("sub", "s", "email", "a@example.test"));
        var user = new SignedInUser(id, token);

        assertThat(user.getName()).isEqualTo(id.toString());
        assertThat(user.getClaims()).isEqualTo(user.getAttributes()).containsEntry("sub", "s");
        assertThat(user.getUserInfo()).isNull();
        assertThat(user.toString()).doesNotContain("raw", "example.test");
        assertThat(TestAccess.properties(AccessProperties.LogoutStyle.OIDC).toString())
                .doesNotContain("test-only");
    }
}
