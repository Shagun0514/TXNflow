package com.txnflow.risk;

public record RiskScoreRequest(String schemaVersion, long transactionId, RiskFeatureVector features) { }
