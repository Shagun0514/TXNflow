package com.txnflow.model;

import java.math.BigDecimal;
import java.time.Instant;

public record FinancialTransaction(long transactionId, long senderAccountId, long receiverAccountId,
                                   BigDecimal amount, String currency, String financialStatus,
                                   String riskStatus, BigDecimal riskScore, String riskLevel,
                                   String riskReason, Instant createdAt) { }
