"""Domain-shift and feature-ablation audit for the saved Phase 5A baselines."""

from __future__ import annotations

import hashlib
import json
import platform
from pathlib import Path

import joblib
import numpy as np
import pandas as pd
import sklearn
import xgboost
from sklearn.inspection import permutation_importance
from sklearn.metrics import average_precision_score
from xgboost import XGBClassifier

from txnflow_ml.evaluation import choose_f1_threshold, evaluate_binary
from txnflow_ml.features import FEATURE_COLUMNS, GROUP_COLUMN, SPLIT_COLUMN, TARGET_COLUMN
from txnflow_ml.generator import generate_dataset
from txnflow_ml.rules import rule_predictions


def _audit_config(base_config: dict, audit: dict, section: str, seed: int) -> dict:
    result = json.loads(json.dumps(base_config))
    result["seed"] = seed
    result["dataset"].update(audit[section])
    result["dataset"]["as_of_utc"] = "2025-06-01T00:00:00+00:00"
    return result


def _rename_accounts(frame: pd.DataFrame, prefix: str) -> pd.DataFrame:
    output = frame.copy()
    output[GROUP_COLUMN] = prefix + output[GROUP_COLUMN].astype(str)
    return output


def _score_all(frame: pd.DataFrame, model, isolation, thresholds: dict) -> dict:
    x = frame[FEATURE_COLUMNS]
    y = frame[TARGET_COLUMN].astype(int)
    return {
        "rules": evaluate_binary(y, rule_predictions(x), thresholds["rules"]),
        "xgboost": evaluate_binary(y, model.predict_proba(x)[:, 1], thresholds["xgboost"]),
        "isolation_forest": evaluate_binary(
            y, -isolation.decision_function(x), thresholds["isolation_forest"]
        ),
    }


def _univariate_signal_audit(frame: pd.DataFrame) -> list[dict]:
    y = frame[TARGET_COLUMN].to_numpy(dtype=int)
    records = []
    for feature in FEATURE_COLUMNS:
        values = frame[feature].to_numpy(dtype=float)
        pos_mean = float(values[y == 1].mean()) if np.any(y == 1) else None
        neg_mean = float(values[y == 0].mean()) if np.any(y == 0) else None
        positive_ap = float(average_precision_score(y, values)) if len(np.unique(y)) == 2 else None
        negative_ap = float(average_precision_score(y, -values)) if len(np.unique(y)) == 2 else None
        records.append({
            "feature": feature,
            "positive_mean": pos_mean,
            "negative_mean": neg_mean,
            "best_univariate_average_precision": max(positive_ap or 0.0, negative_ap or 0.0),
        })
    return sorted(records, key=lambda row: row["best_univariate_average_precision"], reverse=True)


def _fit_reduced_models(train: pd.DataFrame, validation: pd.DataFrame, test: pd.DataFrame,
                        config: dict, feature_sets: dict[str, list[str]]) -> dict:
    records = {}
    for ablation_name, removed in feature_sets.items():
        columns = [feature for feature in FEATURE_COLUMNS if feature not in removed]
        positives = int(train[TARGET_COLUMN].sum())
        negatives = int(len(train) - positives)
        model = XGBClassifier(
            **config["xgboost"], objective="binary:logistic", eval_metric="logloss",
            scale_pos_weight=negatives / max(positives, 1),
            random_state=int(config["seed"]), n_jobs=1, tree_method="hist",
        )
        model.fit(train[columns], train[TARGET_COLUMN].astype(int))
        validation_scores = model.predict_proba(validation[columns])[:, 1]
        threshold = choose_f1_threshold(validation[TARGET_COLUMN], validation_scores)
        test_scores = model.predict_proba(test[columns])[:, 1]
        records[ablation_name] = {
            "removed_features": removed,
            "remaining_feature_count": len(columns),
            "validation_selected_threshold": threshold,
            "test_metrics": evaluate_binary(test[TARGET_COLUMN], test_scores, threshold),
        }
    return records


def run_robustness_audit(root: Path, audit_config_path: Path) -> dict:
    root = root.resolve()
    baseline_report_path = root / "reports" / "baseline-evaluation.json"
    baseline_report_bytes = baseline_report_path.read_bytes()
    baseline_report = json.loads(baseline_report_bytes)
    audit_config = json.loads(audit_config_path.read_text(encoding="utf-8"))
    base_config = json.loads((root / "config" / "default.json").read_text(encoding="utf-8"))

    original = pd.read_csv(root / "data" / "generated" / "synthetic-transactions.csv")
    train = original[original[SPLIT_COLUMN] == "train"].copy()
    validation = original[original[SPLIT_COLUMN] == "validation"].copy()
    test = original[original[SPLIT_COLUMN] == "test"].copy()
    train_groups = set(train[GROUP_COLUMN])
    validation_groups = set(validation[GROUP_COLUMN])
    test_groups = set(test[GROUP_COLUMN])
    group_overlap = {
        "train_validation": len(train_groups & validation_groups),
        "train_test": len(train_groups & test_groups),
        "validation_test": len(validation_groups & test_groups),
    }

    model = XGBClassifier()
    model.load_model(root / "artifacts" / "xgboost-risk-baseline.json")
    isolation = joblib.load(root / "artifacts" / "isolation-forest-baseline.joblib")
    thresholds = baseline_report["threshold_selection"]["values"]
    original_test_metrics = _score_all(test, model, isolation, thresholds)

    challenge_config = _audit_config(base_config, audit_config, "challenge_dataset",
                                     int(audit_config["seed"]))
    challenge = _rename_accounts(generate_dataset(challenge_config), "challenge-")
    challenge_profiles = _score_all(challenge, model, isolation, thresholds)

    benign_config = _audit_config(base_config, audit_config, "benign_dataset",
                                  int(audit_config["seed"]) + 1)
    benign = _rename_accounts(generate_dataset(benign_config), "benign-")
    unusual_mask = (
        benign["amount_to_history_median"].ge(2.0)
        | benign["beneficiary_is_new"].eq(1)
        | benign["device_is_new"].eq(1)
        | benign["transactions_last_1h"].ge(1)
        | benign["failed_attempts_last_24h"].ge(1)
    )
    unusual = benign.loc[unusual_mask].copy()
    benign_metrics = _score_all(benign, model, isolation, thresholds)
    unusual_metrics = _score_all(unusual, model, isolation, thresholds)

    feature_importance = [
        {"feature": feature, "gain_importance": float(value)}
        for feature, value in sorted(zip(FEATURE_COLUMNS, model.feature_importances_),
                                     key=lambda item: item[1], reverse=True)
    ]
    permutation = permutation_importance(
        model, test[FEATURE_COLUMNS], test[TARGET_COLUMN].astype(int),
        scoring="average_precision", n_repeats=3, random_state=int(audit_config["seed"]), n_jobs=1,
    )
    permutation_importances = [
        {"feature": feature, "mean_average_precision_drop": float(mean),
         "std": float(std)}
        for feature, mean, std in sorted(
            zip(FEATURE_COLUMNS, permutation.importances_mean, permutation.importances_std),
            key=lambda item: item[1], reverse=True,
        )
    ]
    # Refit with top original-model importance features removed. Each reduced model receives
    # the same train/validation/test protocol and chooses its own threshold on validation only.
    top3 = [record["feature"] for record in feature_importance[:3]]
    top5 = [record["feature"] for record in feature_importance[:5]]
    single_top = {
        f"without_{record['feature']}": [record["feature"]]
        for record in feature_importance[:3]
    }
    ablations = _fit_reduced_models(
        train, validation, test, base_config,
        {**single_top, "without_top_3": top3, "without_top_5": top5},
    )

    group_by_pattern = {}
    for pattern, rows in challenge.groupby("scenario_family", sort=True):
        group_by_pattern[str(pattern)] = {
            "accounts": int(rows[GROUP_COLUMN].nunique()),
            "events": int(len(rows)),
            "positive_events": int(rows[TARGET_COLUMN].sum()),
        }
    report = {
        "experiment": "txnflow-synthetic-robustness-audit-v1",
        "synthetic_only_notice": "Domain-shift and benign-outlier results measure only these generated distributions.",
        "seed": int(audit_config["seed"]),
        "python": platform.python_version(),
        "packages": {"numpy": np.__version__, "pandas": pd.__version__,
                     "scikit_learn": sklearn.__version__, "xgboost": xgboost.__version__,
                     "joblib": joblib.__version__},
        "historical_baseline_report_sha256": hashlib.sha256(baseline_report_bytes).hexdigest(),
        "original_split_integrity": {
            "accounts_by_split": {"train": len(train_groups), "validation": len(validation_groups),
                                  "test": len(test_groups)},
            "cross_split_account_overlaps": group_overlap,
            "all_overlaps_zero": all(value == 0 for value in group_overlap.values()),
            "interpretation": "Account histories are isolated across partitions; shared generator templates still repeat across accounts and partitions.",
        },
        "original_test_recomputed_with_saved_artifacts": original_test_metrics,
        "domain_shift_challenge": {
            "rows": int(len(challenge)), "accounts": int(challenge[GROUP_COLUMN].nunique()),
            "positive_count": int(challenge[TARGET_COLUMN].sum()),
            "negative_count": int((challenge[TARGET_COLUMN] == 0).sum()),
            "scenario_counts": group_by_pattern,
            "normal_distribution_changes": {key: challenge_config["dataset"][key] for key in (
                "typical_amount_min_inr", "typical_amount_max_inr", "normal_amount_log_sigma",
                "normal_interval_hours_min", "normal_interval_hours_max",
                "normal_new_beneficiary_probability", "normal_new_device_probability",
                "normal_failed_attempt_probability", "normal_large_amount_spike_probability")},
            "scenario_profile_changes": challenge_config["dataset"]["scenario_specs"],
            "thresholds_frozen_from_original_validation": thresholds,
            "metrics": challenge_profiles,
        },
        "benign_unusual_sensitivity": {
            "rows": int(len(benign)), "accounts": int(benign[GROUP_COLUMN].nunique()),
            "positive_labels": int(benign[TARGET_COLUMN].sum()),
            "unusual_subset_rows": int(len(unusual)),
            "unusual_subset_positive_labels": int(unusual[TARGET_COLUMN].sum()),
            "unusual_subset_definition": "amount/history median >= 2 or new beneficiary/device or prior-hour attempt or prior-day failed attempt",
            "thresholds_frozen_from_original_validation": thresholds,
            "all_benign_metrics": benign_metrics,
            "unusual_subset_metrics": unusual_metrics,
        },
        "feature_signal_audit": {
            "model_gain_importance": feature_importance,
            "permutation_average_precision_drop_on_original_test": permutation_importances,
            "univariate_feature_signal_on_original_test": _univariate_signal_audit(test),
            "original_test_signal_by_scenario": {
                str(pattern): {
                    "events": int(len(rows)),
                    "positive_events": int(rows[TARGET_COLUMN].sum()),
                    "mean_transactions_last_1h": float(rows["transactions_last_1h"].mean()),
                    "mean_minutes_since_previous_transaction": float(rows["minutes_since_previous_transaction"].mean()),
                    "mean_distinct_beneficiaries_last_24h": float(rows["distinct_beneficiaries_last_24h"].mean()),
                    "new_device_rate": float(rows["device_is_new"].mean()),
                }
                for pattern, rows in test.groupby("scenario_family", sort=True)
            },
        },
        "retrained_feature_ablations": ablations,
        "interpretation_limits": [
            "Account grouping prevents direct account-history overlap but not reuse of generator rules across accounts.",
            "Challenge distributions and labels remain authored by the same synthetic generator family.",
            "Unusual benign selection is a designed stress slice, not a naturally sampled customer population.",
            "Feature importance and permutation results are association diagnostics, not causal explanations.",
            "No result estimates real-world fraud efficacy or production false-positive rates.",
        ],
    }
    if baseline_report_path.read_bytes() != baseline_report_bytes:
        raise AssertionError("Historical baseline report changed during robustness audit")
    output_path = root / "reports" / "robustness-audit.json"
    output_path.write_text(json.dumps(report, indent=2, allow_nan=False) + "\n", encoding="utf-8")
    return report
