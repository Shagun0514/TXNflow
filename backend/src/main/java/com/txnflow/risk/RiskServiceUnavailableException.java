package com.txnflow.risk;

public class RiskServiceUnavailableException extends RuntimeException {
    private final Long transactionId;
    private final boolean retryable;

    public RiskServiceUnavailableException() {
        this(null);
    }

    public RiskServiceUnavailableException(Long transactionId) {
        this(transactionId, true);
    }

    public RiskServiceUnavailableException(Long transactionId, boolean retryable) {
        super(retryable ? "Risk assessment is unavailable; the transfer remains pending" :
                "Risk assessment retries are exhausted; the transfer remains pending");
        this.transactionId = transactionId;
        this.retryable = retryable;
    }

    public Long transactionId() { return transactionId; }
    public boolean retryable() { return retryable; }
}
