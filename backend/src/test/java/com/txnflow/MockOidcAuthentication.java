package com.txnflow;

import com.txnflow.model.TxnFlowOidcUser;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.List;
import java.util.Map;

final class MockOidcAuthentication {
    private MockOidcAuthentication() { }

    static RequestPostProcessor user(long userId) {
        return org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                .authentication(authentication(userId, false));
    }

    static RequestPostProcessor operator(long userId) {
        return org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                .authentication(authentication(userId, true));
    }

    static RequestPostProcessor provisioner(long userId) {
        return org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                .authentication(authentication(userId, false, true));
    }

    static TxnFlowOidcUser principal(long userId, boolean operator) {
        return principal(userId, operator, false);
    }

    static TxnFlowOidcUser principal(long userId, boolean operator, boolean provisioner) {
        Instant now = Instant.now();
        var idToken = new OidcIdToken("test-token", now, now.plusSeconds(300), Map.of(
                "iss", "http://issuer.example/realm", "sub", "test-subject-" + userId,
                "aud", List.of("txnflow-bff")));
        var delegate = new DefaultOidcUser(List.of(new SimpleGrantedAuthority("ROLE_USER")), idToken);
        var authorities = new java.util.ArrayList<GrantedAuthority>();
        authorities.addAll(delegate.getAuthorities());
        if (operator) authorities.add(new SimpleGrantedAuthority("txnflow-operator"));
        if (provisioner) authorities.add(new SimpleGrantedAuthority("txnflow-provisioner"));
        return new TxnFlowOidcUser(userId, delegate, authorities);
    }

    static UsernamePasswordAuthenticationToken authentication(long userId, boolean operator) {
        return authentication(userId, operator, false);
    }

    static UsernamePasswordAuthenticationToken authentication(long userId, boolean operator, boolean provisioner) {
        var principal = principal(userId, operator, provisioner);
        return new UsernamePasswordAuthenticationToken(principal, "N/A", principal.getAuthorities());
    }
}
