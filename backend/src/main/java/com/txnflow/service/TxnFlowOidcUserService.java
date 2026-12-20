package com.txnflow.service;

import com.txnflow.model.TxnFlowOidcUser;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Service;
import org.springframework.security.core.GrantedAuthority;

import java.util.ArrayList;
import java.util.List;

@Service
public class TxnFlowOidcUserService extends OidcUserService {
    private final OidcIdentityService identities;
    private final KeycloakOperatorRoleMapper roleMapper;

    public TxnFlowOidcUserService(OidcIdentityService identities, KeycloakOperatorRoleMapper roleMapper) {
        this.identities = identities;
        this.roleMapper = roleMapper;
    }

    @Override
    public OidcUser loadUser(OidcUserRequest request) {
        OidcUser oidcUser = super.loadUser(request);
        long userId = identities.resolve(oidcUser.getIssuer().toString(), oidcUser.getSubject());
        List<GrantedAuthority> authorities = new ArrayList<>();
        authorities.addAll(oidcUser.getAuthorities());
        authorities.addAll(roleMapper.mapOperatorAuthority(oidcUser));
        authorities.addAll(roleMapper.mapProvisionerAuthority(oidcUser));
        return new TxnFlowOidcUser(userId, oidcUser, authorities);
    }
}
