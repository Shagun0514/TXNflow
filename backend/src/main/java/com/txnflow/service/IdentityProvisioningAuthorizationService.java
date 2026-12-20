package com.txnflow.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import com.txnflow.exception.IdentityProvisioningAuthorizationException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Service
public class IdentityProvisioningAuthorizationService {
    private final String configuredToken;

    public IdentityProvisioningAuthorizationService(
            @Value("${txnflow.identity-provisioning-token:}") String configuredToken) {
        this.configuredToken = configuredToken;
    }

    public void requireProvisioningToken(String presentedToken) {
        if (configuredToken.isBlank() || presentedToken == null || !MessageDigest.isEqual(
                configuredToken.getBytes(StandardCharsets.UTF_8), presentedToken.getBytes(StandardCharsets.UTF_8)))
            throw new IdentityProvisioningAuthorizationException(!configuredToken.isBlank());
    }
}
