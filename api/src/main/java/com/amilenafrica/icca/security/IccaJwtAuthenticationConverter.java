package com.amilenafrica.icca.security;

import com.amilenafrica.icca.rbac.RbacService;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Converts a Keycloak access token into platform authorities. Realm roles in the token are mapped to platform
 * roles (app_role.keycloak_role); roles assigned in the platform are added; the union gives the permissions.
 * Authorities: ROLE_&lt;role&gt; and PERM_&lt;permission&gt;.
 */
@Component
public class IccaJwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    private final RbacService rbac;

    public IccaJwtAuthenticationConverter(RbacService rbac) { this.rbac = rbac; }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        CurrentUser user = rbac.resolve(jwt);
        if (user == null) throw new DisabledException("User is disabled");
        List<GrantedAuthority> authorities = new ArrayList<>();
        user.roles().forEach(r -> authorities.add(new SimpleGrantedAuthority("ROLE_" + r)));
        user.permissions().forEach(p -> authorities.add(new SimpleGrantedAuthority("PERM_" + p)));
        return new IccaAuthentication(jwt, authorities, user);
    }
}
