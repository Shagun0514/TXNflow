"""Predeclared multi-signal rules; a large amount alone is intentionally insufficient."""

import pandas as pd


def rule_predictions(features: pd.DataFrame) -> pd.Series:
    new_beneficiary = features["beneficiary_is_new"].eq(1)
    velocity = features["transactions_last_1h"].ge(3) & new_beneficiary
    behavioral_spike = (
        features["amount_to_history_median"].ge(2.5)
        & features["amount_robust_zscore"].ge(2.0)
        & new_beneficiary
        & (features["is_night"].eq(1) | features["transactions_last_1h"].ge(1))
    )
    retry_abuse = features["failed_attempts_last_24h"].ge(2) & new_beneficiary
    new_device_night = (
        features["device_is_new"].eq(1)
        & features["is_night"].eq(1)
        & features["amount_to_history_median"].ge(2.5)
    )
    repeated_beneficiary_velocity = (
        features["transactions_last_24h"].ge(2)
        & features["beneficiary_transactions_last_24h"].ge(1)
        & features["transactions_last_1h"].ge(1)
    )
    return (velocity | behavioral_spike | retry_abuse | new_device_night
            | repeated_beneficiary_velocity).astype(int)
