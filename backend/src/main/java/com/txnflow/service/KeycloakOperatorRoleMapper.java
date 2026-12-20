package com.txnflow.service;

import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Map;
import java.util.Set;

@Component
public class KeycloakOperatorRoleMapper {
    public static final String AUTHORITY = "txnflow-operator";
    public static final String PROVISIONER_AUTHORITY = "txnflow-provisioner";
    private static final String REALM_ACCESS = "realm_access";
    private static final String ROLES = "roles";

    public Set<GrantedAuthority> mapOperatorAuthority(OidcUser user) {
        return mapRealmAuthority(user, AUTHORITY);
    }

    public Set<GrantedAuthority> mapProvisionerAuthority(OidcUser user) {
        return mapRealmAuthority(user, PROVISIONER_AUTHORITY);
    }

    private Set<GrantedAuthority> mapRealmAuthority(OidcUser user, String authority) {
        Object claim = user.getIdToken().getClaims().get(REALM_ACCESS);
        if (claim == null) return Set.of();
        if (!(claim instanceof Map<?, ?> realmAccess)) {
            throw malformedRoleClaim();
        }

        Object roleClaim = realmAccess.get(ROLES);
        if (roleClaim == null) return Set.of();
        if (!(roleClaim instanceof Collection<?> roles)) {
            throw malformedRoleClaim();
        }

        boolean granted = false;
        for (Object role : roles) {
            if (!(role instanceof String roleName)) throw malformedRoleClaim();
            if (authority.equals(roleName)) granted = true;
        }
        return granted ? Set.of(new SimpleGrantedAuthority(authority)) : Set.of();
    }

    private static OAuth2AuthenticationException malformedRoleClaim() {
        return new OAuth2AuthenticationException(new OAuth2Error("invalid_token",
                "Keycloak realm role claim has an invalid format", null));
    }
}
