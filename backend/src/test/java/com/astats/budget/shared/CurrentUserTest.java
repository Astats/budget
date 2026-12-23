package com.astats.budget.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

class CurrentUserTest {

    private final CurrentUser currentUser = new CurrentUser();
    private final UUID id = UUID.fromString("01900000-0000-7000-8000-000000000001");
    private final AuthenticatedUser principal = () -> id;

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("is the id of the authenticated principal")
    void signedIn() {
        signIn(UsernamePasswordAuthenticationToken.authenticated(principal, null, AuthorityUtils.NO_AUTHORITIES));
        assertThat(currentUser.id()).contains(id);
        assertThat(currentUser.requireId()).isEqualTo(id);
    }

    @Test
    @DisplayName("is empty without authentication, before it succeeds, and for foreign principals")
    void notSignedIn() {
        assertThat(currentUser.id()).isEmpty();
        assertThatThrownBy(currentUser::requireId).isInstanceOf(AuthenticationException.class);

        signIn(UsernamePasswordAuthenticationToken.unauthenticated(principal, null));
        assertThat(currentUser.id()).isEmpty();

        signIn(UsernamePasswordAuthenticationToken.authenticated("alice", null, AuthorityUtils.NO_AUTHORITIES));
        assertThat(currentUser.id()).isEmpty();
    }

    @Test
    @DisplayName("callAs replaces the user for the work only, whoever is signed in")
    void callAs() {
        UUID other = new UUID(0, 2);
        signIn(UsernamePasswordAuthenticationToken.authenticated(principal, null, AuthorityUtils.NO_AUTHORITIES));

        assertThat(currentUser.callAs(other, currentUser::requireId)).isEqualTo(other);
        assertThatThrownBy(() -> currentUser.callAs(other, () -> {
                    throw new IllegalStateException("work failed");
                }))
                .hasMessage("work failed");

        assertThat(currentUser.id()).contains(id);
    }

    private static void signIn(UsernamePasswordAuthenticationToken authentication) {
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }
}
