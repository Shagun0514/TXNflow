package com.txnflow.exception;

public abstract class TxnFlowException extends RuntimeException {
    protected TxnFlowException(String message) { super(message); }
}
