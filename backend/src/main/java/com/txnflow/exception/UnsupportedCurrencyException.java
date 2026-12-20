package com.txnflow.exception;

public class UnsupportedCurrencyException extends TxnFlowException {
    public UnsupportedCurrencyException() { super("Only INR is supported for this simulator operation"); }
}
