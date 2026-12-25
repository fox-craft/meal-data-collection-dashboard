package com.amilenafrica.icca.security;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Collection;

/** JWT authentication carrying the resolved {@link CurrentUser}. */
public class IccaAuthentication extends JwtAuthenticationToken {
    private final CurrentUser user;

    public IccaAuthentication(Jwt jwt, Collection<? extends GrantedAuthority> authorities, CurrentUser user) {
        super(jwt, authorities, user.username());
        this.user = user;
    }

    public CurrentUser getUser() { return user; }
}
