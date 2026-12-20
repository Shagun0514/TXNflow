package com.txnflow.service;

import com.txnflow.exception.ResourceNotFoundException;
import com.txnflow.repository.UserIdentityRepository;
import com.txnflow.repository.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.stereotype.Service;

@Service
public class OidcIdentityService {
    private final UserIdentityRepository identities;
    private final UserRepository users;
    private final String configuredIssuer;

    public OidcIdentityService(UserIdentityRepository identities, UserRepository users,
                               @Value("${txnflow.oidc.issuer-uri}") String configuredIssuer) {
        this.identities = identities;
        this.users = users;
        this.configuredIssuer = configuredIssuer.replaceAll("/+$", "");
    }

    public long resolve(String issuer, String subject) {
        if (issuer == null || subject == null || !configuredIssuer.equals(issuer)) throw unknownIdentity();
        return identities.findUserId(issuer, subject).orElseThrow(OidcIdentityService::unknownIdentity);
    }

    public void provision(long userId, String issuer, String subject) {
        if (!configuredIssuer.equals(issuer) || subject == null || subject.isBlank() || subject.length() > 255)
            throw new IllegalArgumentException("Issuer and subject are invalid");
        if (users.findById(userId).isEmpty()) throw new ResourceNotFoundException("User not found");
        try {
            identities.create(userId, issuer, subject);
        } catch (DuplicateKeyException ex) {
            throw new IllegalArgumentException("Identity is already mapped");
        }
    }

    private static OAuth2AuthenticationException unknownIdentity() {
        return new OAuth2AuthenticationException(new OAuth2Error("access_denied",
                "OIDC identity is not provisioned", null));
    }
}
