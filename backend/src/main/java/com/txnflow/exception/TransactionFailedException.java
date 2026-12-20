package com.txnflow.exception;

public class TransactionFailedException extends TxnFlowException {
    public TransactionFailedException() { super("Transaction could not be completed; retry with the same idempotency key"); }
    public TransactionFailedException(Throwable cause) {
        super("Transaction could not be completed; retry with the same idempotency key");
        initCause(cause);
    }
}
