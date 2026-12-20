package com.txnflow.risk;

import java.math.BigDecimal;

/** Shared pure policy helpers for bounded, transient-only risk recovery. */
public final class RiskAssessmentPolicy {
    private RiskAssessmentPolicy() { }

    public static boolean retryable(Throwable failure) {
        return failure != null && failure.getClass() == RiskServiceUnavailableException.class;
    }

    public static long retryDelayMillis(int attempt, long baseDelayMillis) {
        if (attempt < 1 || baseDelayMillis < 1) throw new IllegalArgumentException("Invalid retry parameters");
        int shift = Math.min(attempt - 1, 20);
        return Math.min(60_000L, baseDelayMillis * (1L << shift));
    }

    public static String statusForScore(BigDecimal score, double highThreshold) {
        return score.doubleValue() >= highThreshold ? "PENDING_REVIEW" : "ASSESSED";
    }
}
