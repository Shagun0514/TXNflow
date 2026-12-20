package com.txnflow.dto;

import com.txnflow.model.FinancialTransaction;

import java.math.BigDecimal;
import java.time.Instant;

public record TransactionView(long transactionId, long senderAccountId, long receiverAccountId,
                              BigDecimal amount, String currency, String financialStatus,
                              Instant createdAt) {
    public static TransactionView from(FinancialTransaction transaction) {
        return new TransactionView(transaction.transactionId(), transaction.senderAccountId(),
                transaction.receiverAccountId(), transaction.amount(), transaction.currency(),
                transaction.financialStatus(), transaction.createdAt());
    }
}
