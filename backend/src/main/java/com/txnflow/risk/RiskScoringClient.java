package com.txnflow.risk;

public interface RiskScoringClient {
    RiskScoreResponse assess(RiskScoreRequest request);
}
