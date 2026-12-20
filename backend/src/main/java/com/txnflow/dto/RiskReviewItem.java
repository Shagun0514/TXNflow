package com.txnflow.dto;

import java.time.Instant;

public record RiskReviewItem(long transactionId, long senderAccountId, long receiverAccountId,
                             String amount, String currency, String financialStatus, String riskStatus,
                             java.math.BigDecimal riskScore, String riskLevel, String riskReason,
                             Instant createdAt) { }
