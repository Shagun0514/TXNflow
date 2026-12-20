package com.txnflow.risk;

import com.fasterxml.jackson.annotation.JsonProperty;

public record RiskFeatureVector(
        @JsonProperty("log_amount_inr") double logAmountInr,
        @JsonProperty("amount_to_history_median") double amountToHistoryMedian,
        @JsonProperty("amount_robust_zscore") double amountRobustZscore,
        @JsonProperty("transactions_last_1h") int transactionsLast1h,
        @JsonProperty("transactions_last_24h") int transactionsLast24h,
        @JsonProperty("beneficiary_transactions_last_24h") int beneficiaryTransactionsLast24h,
        @JsonProperty("distinct_beneficiaries_last_24h") int distinctBeneficiariesLast24h,
        @JsonProperty("failed_attempts_last_24h") int failedAttemptsLast24h,
        @JsonProperty("minutes_since_previous_transaction") double minutesSincePreviousTransaction,
        @JsonProperty("account_age_days") double accountAgeDays,
        @JsonProperty("hour_sin") double hourSin,
        @JsonProperty("hour_cos") double hourCos,
        @JsonProperty("is_night") int isNight,
        @JsonProperty("is_weekend") int isWeekend,
        @JsonProperty("beneficiary_is_new") int beneficiaryIsNew,
        @JsonProperty("device_is_new") int deviceIsNew) { }
