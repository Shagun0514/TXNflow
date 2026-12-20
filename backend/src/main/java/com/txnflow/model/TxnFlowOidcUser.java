package com.txnflow.model;

import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.core.GrantedAuthority;

import java.util.Collection;

public final class TxnFlowOidcUser extends DefaultOidcUser {
    private final long userId;

    public TxnFlowOidcUser(long userId, OidcUser oidcUser,
                           Collection<? extends GrantedAuthority> authorities) {
        super(authorities, oidcUser.getIdToken(), oidcUser.getUserInfo());
        this.userId = userId;
    }

    public long userId() { return userId; }
}
