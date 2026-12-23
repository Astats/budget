package com.astats.budget.account.security;

import com.astats.budget.shared.AuthenticatedUser;
import java.io.Serializable;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

/**
 * The principal in the session. It is stored serialized in Postgres: after an incompatible change,
 * sessions created by the previous version can't be read.
 */
public record SignedInUser(UUID userId, OidcIdToken idToken) implements OidcUser, AuthenticatedUser, Serializable {

    private static final long serialVersionUID = 1L;

    /** Our own id. Spring Session indexes sessions by it, which account deletion relies on. */
    @Override
    public String getName() {
        return userId.toString();
    }

    @Override
    public OidcIdToken getIdToken() {
        return idToken;
    }

    @Override
    public @Nullable OidcUserInfo getUserInfo() {
        return null; // the ID token has all we need, so the user info endpoint isn't called
    }

    @Override
    public Map<String, Object> getClaims() {
        return idToken.getClaims();
    }

    @Override
    public Map<String, Object> getAttributes() {
        return idToken.getClaims();
    }

    /** Everyone may do the same things, each with their own data. */
    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_USER"));
    }

    /** The default would print the token's claims, such as the e-mail address, into logs. */
    @Override
    public String toString() {
        return "SignedInUser[" + userId + "]";
    }
}
