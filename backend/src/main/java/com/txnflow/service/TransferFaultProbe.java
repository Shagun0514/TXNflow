package com.txnflow.service;

/** Test seam for proving the financial transaction rolls back after a debit update. */
public interface TransferFaultProbe {
    void afterSenderDebit();
}
