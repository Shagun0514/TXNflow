package com.txnflow.exception;

public class IdentityProvisioningAuthorizationException extends RuntimeException {
    private final boolean configured;

    public IdentityProvisioningAuthorizationException(boolean configured) {
        super(configured ? "Identity provisioning authorization required" : "Identity provisioning is not configured");
        this.configured = configured;
    }

    public boolean isConfigured() { return configured; }
}
