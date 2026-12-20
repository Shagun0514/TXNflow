package com.txnflow.model;

public record TransferResult(FinancialTransaction transaction, boolean replayed) { }
