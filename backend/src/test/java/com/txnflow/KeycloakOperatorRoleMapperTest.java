package com.txnflow;

import com.txnflow.service.KeycloakOperatorRoleMapper;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KeycloakOperatorRoleMapperTest {
    private final KeycloakOperatorRoleMapper mapper = new KeycloakOperatorRoleMapper();

    @Test
    void exactRealmRoleMapsToDedicatedOperatorAuthority() {
        var mapped = mapper.mapOperatorAuthority(user(Map.of("realm_access", Map.of("roles",
                List.of("default-roles-txnflow-local", "txnflow-operator")))));

        assertThat(mapped).containsExactly(new SimpleGrantedAuthority("txnflow-operator"));
    }

    @Test
    void exactRealmRoleMapsProvisionerWithoutGrantingOperator() {
        var oidcUser = user(Map.of("realm_access", Map.of("roles", List.of("txnflow-provisioner"))));

        assertThat(mapper.mapProvisionerAuthority(oidcUser))
                .containsExactly(new SimpleGrantedAuthority("txnflow-provisioner"));
        assertThat(mapper.mapOperatorAuthority(oidcUser)).isEmpty();
    }

    @Test
    void operatorRoleDoesNotGrantProvisionerAuthority() {
        var oidcUser = user(Map.of("realm_access", Map.of("roles", List.of("txnflow-operator"))));

        assertThat(mapper.mapOperatorAuthority(oidcUser))
                .containsExactly(new SimpleGrantedAuthority("txnflow-operator"));
        assertThat(mapper.mapProvisionerAuthority(oidcUser)).isEmpty();
    }

    @Test
    void customerAndSimilarRoleNamesReceiveNeitherAuthority() {
        var oidcUser = user(Map.of("realm_access", Map.of("roles", List.of(
                "customer", "prefix-txnflow-operator", "txnflow-provisioner-extra"))));

        assertThat(mapper.mapOperatorAuthority(oidcUser)).isEmpty();
        assertThat(mapper.mapProvisionerAuthority(oidcUser)).isEmpty();
    }

    @Test
    void missingRoleClaimDoesNotGrantOperatorAuthority() {
        assertThat(mapper.mapOperatorAuthority(user(Map.of()))).isEmpty();
        assertThat(mapper.mapOperatorAuthority(user(Map.of("realm_access", Map.of())))).isEmpty();
        assertThat(mapper.mapOperatorAuthority(user(Map.of("realm_access", Map.of("roles", List.of("customer"))))))
                .isEmpty();
    }

    @Test
    void topLevelAndClientResourceRolesAreNotTrustedForOperatorAccess() {
        var claims = Map.of("roles", List.of("txnflow-operator"),
                "resource_access", Map.of("txnflow-bff", Map.of("roles", List.of("txnflow-operator"))));

        assertThat(mapper.mapOperatorAuthority(user(claims))).isEmpty();
    }

    @Test
    void userInfoRoleClaimCannotGrantOperatorAuthority() {
        Instant now = Instant.now();
        var token = new OidcIdToken("test-token", now, now.plusSeconds(300), Map.of(
                "iss", "http://127.0.0.1:8081/realms/txnflow-local", "sub", "test-subject",
                "aud", List.of("txnflow-bff")));
        var userInfo = new OidcUserInfo(Map.of("sub", "test-subject", "realm_access",
                Map.of("roles", List.of("txnflow-operator"))));
        var user = new DefaultOidcUser(List.of(new SimpleGrantedAuthority("OIDC_USER")), token, userInfo);

        assertThat(mapper.mapOperatorAuthority(user)).isEmpty();
    }

    @Test
    void malformedRealmRoleClaimIsRejected() {
        assertThatThrownBy(() -> mapper.mapOperatorAuthority(user(Map.of("realm_access", List.of("txnflow-operator")))))
                .isInstanceOf(OAuth2AuthenticationException.class);
        assertThatThrownBy(() -> mapper.mapOperatorAuthority(user(Map.of("realm_access",
                Map.of("roles", List.of("txnflow-operator", 7))))))
                .isInstanceOf(OAuth2AuthenticationException.class);
    }

    private static DefaultOidcUser user(Map<String, Object> extraClaims) {
        var claims = new java.util.HashMap<String, Object>();
        claims.put("iss", "http://127.0.0.1:8081/realms/txnflow-local");
        claims.put("sub", "test-subject");
        claims.put("aud", List.of("txnflow-bff"));
        claims.putAll(extraClaims);
        Instant now = Instant.now();
        var token = new OidcIdToken("test-token", now, now.plusSeconds(300), claims);
        return new DefaultOidcUser(List.of(new SimpleGrantedAuthority("OIDC_USER")), token);
    }
}
