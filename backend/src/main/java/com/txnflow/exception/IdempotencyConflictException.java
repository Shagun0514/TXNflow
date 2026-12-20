package com.txnflow.exception;

public class IdempotencyConflictException extends TxnFlowException {
    public IdempotencyConflictException() { super("Idempotency key was already used for a different request"); }
}
