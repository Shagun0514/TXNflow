"""Decision-time feature allowlist and leakage safeguards."""

FEATURE_COLUMNS = [
    "log_amount_inr",
    "amount_to_history_median",
    "amount_robust_zscore",
    "transactions_last_1h",
    "transactions_last_24h",
    "beneficiary_transactions_last_24h",
    "distinct_beneficiaries_last_24h",
    "failed_attempts_last_24h",
    "minutes_since_previous_transaction",
    "account_age_days",
    "hour_sin",
    "hour_cos",
    "is_night",
    "is_weekend",
    "beneficiary_is_new",
    "device_is_new",
]

TARGET_COLUMN = "fraud_label"
GROUP_COLUMN = "account_id"
SPLIT_COLUMN = "split"

# These source/label fields are retained for audit and tests, never model inputs.
FORBIDDEN_FEATURES = {
    TARGET_COLUMN,
    "scenario_family",
    "account_id",
    "transaction_id",
    "beneficiary_token",
    "device_token",
    "event_outcome",
    "transaction_time_utc",
    "account_created_at_utc",
    SPLIT_COLUMN,
}


def validate_feature_columns(columns: list[str]) -> None:
    """Fail closed if feature selection accidentally includes a label or identifier."""
    overlap = set(columns) & FORBIDDEN_FEATURES
    if overlap:
        raise ValueError(f"Forbidden target/metadata columns selected as features: {sorted(overlap)}")
    if columns != FEATURE_COLUMNS:
        raise ValueError("Feature columns must match the documented decision-time allowlist")
