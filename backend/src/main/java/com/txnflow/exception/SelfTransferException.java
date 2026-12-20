package com.txnflow.exception;

public class SelfTransferException extends TxnFlowException {
    public SelfTransferException() { super("Sender and receiver accounts must be different"); }
}
