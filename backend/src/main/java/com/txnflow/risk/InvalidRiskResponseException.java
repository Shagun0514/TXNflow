package com.txnflow.risk;

/** A fail-closed contract error; unlike transport/service availability errors it is not retried. */
public final class InvalidRiskResponseException extends RiskServiceUnavailableException {
    public InvalidRiskResponseException() { super(); }
}
