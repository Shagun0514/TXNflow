package com.txnflow.exception;

public class AccountInactiveException extends TxnFlowException {
    public AccountInactiveException() { super("Account is not active"); }
}
