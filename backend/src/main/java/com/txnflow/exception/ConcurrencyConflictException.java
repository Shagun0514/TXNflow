package com.txnflow.exception;

public class ConcurrencyConflictException extends TxnFlowException {
    public ConcurrencyConflictException() { super("Transaction state changed; retry with the same idempotency key"); }
}
