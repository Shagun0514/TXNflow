package com.txnflow.risk;

import java.math.BigDecimal;
import java.util.List;

public record RiskScoreResponse(String schemaVersion, String assessmentStatus, BigDecimal modelScore,
                                String riskLevel, String policyDecision, String modelVersion,
                                List<String> signals, String scoreInterpretation) { }
