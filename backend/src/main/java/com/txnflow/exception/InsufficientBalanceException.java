package com.txnflow.exception;

public class InsufficientBalanceException extends TxnFlowException {
    public InsufficientBalanceException() { super("Insufficient available balance"); }
}
