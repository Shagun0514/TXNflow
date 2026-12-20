package com.txnflow.exception;

public class InvalidIdempotencyKeyException extends TxnFlowException {
    public InvalidIdempotencyKeyException() { super("A non-empty idempotency key of at most 128 characters is required"); }
}
