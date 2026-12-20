"""Strict versioned risk request and response contracts."""

from __future__ import annotations

import math
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator

SCHEMA_VERSION = "txnflow.risk.v1"


class RiskFeatures(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True, strict=True)

    log_amount_inr: float = Field(gt=0)
    amount_to_history_median: float = Field(gt=0)
    amount_robust_zscore: float = Field(ge=-10, le=10)
    transactions_last_1h: int = Field(ge=0)
    transactions_last_24h: int = Field(ge=0)
    beneficiary_transactions_last_24h: int = Field(ge=0)
    distinct_beneficiaries_last_24h: int = Field(ge=0)
    failed_attempts_last_24h: int = Field(ge=0)
    minutes_since_previous_transaction: float = Field(ge=0, le=10080)
    account_age_days: float = Field(ge=0)
    hour_sin: float = Field(ge=-1, le=1)
    hour_cos: float = Field(ge=-1, le=1)
    is_night: Literal[0, 1]
    is_weekend: Literal[0, 1]
    beneficiary_is_new: Literal[0, 1]
    device_is_new: Literal[0, 1]

    @field_validator("log_amount_inr", "amount_to_history_median", "amount_robust_zscore",
                     "minutes_since_previous_transaction", "account_age_days", "hour_sin", "hour_cos")
    @classmethod
    def finite_float(cls, value: float) -> float:
        if not math.isfinite(value):
            raise ValueError("feature values must be finite")
        return value

    def ordered_values(self) -> list[float | int]:
        return [value for value in self.model_dump().values()]


class RiskScoreRequest(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True, strict=True)

    schema_version: Literal[SCHEMA_VERSION] = Field(alias="schemaVersion")
    transaction_id: int = Field(alias="transactionId", gt=0)
    features: RiskFeatures


class RiskScoreResponse(BaseModel):
    model_config = ConfigDict(extra="forbid")

    schema_version: Literal[SCHEMA_VERSION] = Field(alias="schemaVersion")
    assessment_status: Literal["ASSESSED"] = Field(alias="assessmentStatus")
    model_score: float = Field(alias="modelScore", ge=0, le=1)
    risk_level: Literal["LOW", "MEDIUM", "HIGH"] = Field(alias="riskLevel")
    policy_decision: Literal["PROCEED", "REVIEW"] = Field(alias="policyDecision")
    model_version: str = Field(alias="modelVersion", min_length=1, max_length=160)
    signals: list[str]
    score_interpretation: Literal["UNCALIBRATED_MODEL_SCORE"] = Field(alias="scoreInterpretation")
