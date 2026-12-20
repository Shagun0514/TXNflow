package com.txnflow.exception;

public class AccountNotFoundException extends TxnFlowException {
    public AccountNotFoundException() { super("Account not found"); }
}
