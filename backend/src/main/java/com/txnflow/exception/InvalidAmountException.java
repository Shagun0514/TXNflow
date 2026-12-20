package com.txnflow.exception;

public class InvalidAmountException extends TxnFlowException {
    public InvalidAmountException() { super("Amount must be positive and fit DECIMAL(19,4)"); }
}
