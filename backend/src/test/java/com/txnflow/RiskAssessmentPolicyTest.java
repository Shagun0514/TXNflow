package com.txnflow;

import com.txnflow.risk.InvalidRiskResponseException;
import com.txnflow.risk.RiskAssessmentPolicy;
import com.txnflow.risk.RiskServiceUnavailableException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RiskAssessmentPolicyTest {
    @Test
    void onlyTransientServiceUnavailableFailuresAreRetried() {
        assertThat(RiskAssessmentPolicy.retryable(new RiskServiceUnavailableException())).isTrue();
        assertThat(RiskAssessmentPolicy.retryable(new InvalidRiskResponseException())).isFalse();
        assertThat(RiskAssessmentPolicy.retryable(new IllegalArgumentException())).isFalse();
    }

    @Test
    void retryDelayGrowsExponentiallyAndIsBounded() {
        assertThat(RiskAssessmentPolicy.retryDelayMillis(1, 100)).isEqualTo(100);
        assertThat(RiskAssessmentPolicy.retryDelayMillis(2, 100)).isEqualTo(200);
        assertThat(RiskAssessmentPolicy.retryDelayMillis(3, 100)).isEqualTo(400);
        assertThat(RiskAssessmentPolicy.retryDelayMillis(40, 100)).isEqualTo(60_000);
        assertThatThrownBy(() -> RiskAssessmentPolicy.retryDelayMillis(0, 100))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void highScoreRequiresHumanReviewWithoutMarkingFinancialFailure() {
        assertThat(RiskAssessmentPolicy.statusForScore(new BigDecimal("0.91"), 0.90))
                .isEqualTo("PENDING_REVIEW");
        assertThat(RiskAssessmentPolicy.statusForScore(new BigDecimal("0.70"), 0.90))
                .isEqualTo("ASSESSED");
    }
}
