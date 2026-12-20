"""Artifact loading with fail-closed version and feature contract validation."""

from __future__ import annotations

import hashlib
import json
from dataclasses import dataclass
from pathlib import Path

import pandas as pd
import sklearn
import xgboost
from xgboost import XGBClassifier

FEATURE_COLUMNS = [
    "log_amount_inr", "amount_to_history_median", "amount_robust_zscore",
    "transactions_last_1h", "transactions_last_24h", "beneficiary_transactions_last_24h",
    "distinct_beneficiaries_last_24h", "failed_attempts_last_24h",
    "minutes_since_previous_transaction", "account_age_days", "hour_sin", "hour_cos",
    "is_night", "is_weekend", "beneficiary_is_new", "device_is_new",
]


class ArtifactLoadError(RuntimeError):
    """Required model or contract metadata is missing or incompatible."""


@dataclass(frozen=True)
class LoadedModel:
    classifier: XGBClassifier
    model_version: str
    artifact_sha256: str


def load_model_artifacts(model_path: Path, evaluation_report_path: Path) -> LoadedModel:
    try:
        model_path = model_path.resolve(strict=True)
        report = json.loads(evaluation_report_path.read_text(encoding="utf-8"))
        if report.get("experiment") != "txnflow-synthetic-baseline-v1":
            raise ArtifactLoadError("Unexpected model report version")
        if report.get("dataset", {}).get("features") != FEATURE_COLUMNS:
            raise ArtifactLoadError("Evaluation report feature order does not match the API contract")
        expected_xgboost = report.get("packages", {}).get("xgboost")
        if expected_xgboost != xgboost.__version__:
            raise ArtifactLoadError("XGBoost runtime version differs from the artifact report")
        expected_sklearn = report.get("packages", {}).get("scikit_learn")
        if expected_sklearn != sklearn.__version__:
            raise ArtifactLoadError("scikit-learn runtime version differs from the artifact report")
        model = XGBClassifier()
        model.load_model(model_path)
        if model.get_booster().feature_names != FEATURE_COLUMNS:
            raise ArtifactLoadError("Model feature names/order do not match the API contract")
        digest = hashlib.sha256(model_path.read_bytes()).hexdigest()
        return LoadedModel(model, f"{report['experiment']}+{digest[:12]}", digest)
    except ArtifactLoadError:
        raise
    except Exception as exc:
        raise ArtifactLoadError("Unable to load compatible risk model artifacts") from exc


def score_features(loaded: LoadedModel, features: dict[str, float | int]) -> float:
    ordered = {name: features[name] for name in FEATURE_COLUMNS}
    frame = pd.DataFrame([ordered], columns=FEATURE_COLUMNS)
    score = float(loaded.classifier.predict_proba(frame)[0, 1])
    if not 0.0 <= score <= 1.0:
        raise RuntimeError("Model returned a score outside its declared range")
    return score
