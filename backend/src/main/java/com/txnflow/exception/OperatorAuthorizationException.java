package com.txnflow.exception;

public class OperatorAuthorizationException extends TxnFlowException {
    private final boolean configured;
    public OperatorAuthorizationException(boolean configured) {
        super(configured ? "Operator authorization required" : "Operator adjustments are not configured");
        this.configured = configured;
    }
    public boolean isConfigured() { return configured; }
}
