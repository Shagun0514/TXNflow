"""Offline reproducible dataset generation and baseline evaluation CLI."""

from __future__ import annotations

import argparse
import hashlib
import json
import platform
from pathlib import Path

import joblib
import numpy as np
import pandas as pd
import sklearn
import xgboost
from sklearn.ensemble import IsolationForest
from sklearn.pipeline import make_pipeline
from sklearn.preprocessing import StandardScaler
from xgboost import XGBClassifier

from txnflow_ml.evaluation import choose_f1_threshold, evaluate_binary
from txnflow_ml.features import FEATURE_COLUMNS, GROUP_COLUMN, SPLIT_COLUMN, TARGET_COLUMN, validate_feature_columns
from txnflow_ml.generator import generate_dataset
from txnflow_ml.rules import rule_predictions
from txnflow_ml.splitting import grouped_split


def run_pipeline(config_path: Path, output_root: Path) -> dict:
    config = json.loads(config_path.read_text(encoding="utf-8"))
    features = FEATURE_COLUMNS.copy()
    validate_feature_columns(features)
    output_root = output_root.resolve()
    data_dir, artifact_dir, report_dir = (output_root / "data" / "generated",
                                          output_root / "artifacts", output_root / "reports")
    for directory in (data_dir, artifact_dir, report_dir):
        directory.mkdir(parents=True, exist_ok=True)

    frame = grouped_split(generate_dataset(config), config)
    csv_path = data_dir / "synthetic-transactions.csv"
    frame.to_csv(csv_path, index=False)
    saved_config_path = data_dir / "dataset-generation-config.json"
    saved_config_path.write_text(json.dumps(config, indent=2) + "\n", encoding="utf-8")
    feature_definition_source = config_path.parent / "feature-definitions.json"
    feature_definition_path = data_dir / "feature-definitions.json"
    if feature_definition_source.exists():
        feature_definition_path.write_bytes(feature_definition_source.read_bytes())

    train = frame[frame[SPLIT_COLUMN] == "train"]
    validation = frame[frame[SPLIT_COLUMN] == "validation"]
    test = frame[frame[SPLIT_COLUMN] == "test"]
    x_train, y_train = train[features], train[TARGET_COLUMN].astype(int)
    x_val, y_val = validation[features], validation[TARGET_COLUMN].astype(int)
    x_test, y_test = test[features], test[TARGET_COLUMN].astype(int)

    # XGBoost weighting is computed from training labels only. The test partition is untouched
    # until final scoring; validation is used only to choose each score threshold.
    positives = int(y_train.sum())
    negatives = int(len(y_train) - positives)
    model_config = config["xgboost"]
    xgb_model = XGBClassifier(
        **model_config,
        objective="binary:logistic",
        eval_metric="logloss",
        scale_pos_weight=negatives / max(positives, 1),
        random_state=int(config["seed"]),
        n_jobs=1,
        tree_method="hist",
    )
    xgb_model.fit(x_train, y_train)
    xgb_val_scores = xgb_model.predict_proba(x_val)[:, 1]
    xgb_threshold = choose_f1_threshold(y_val, xgb_val_scores)
    xgb_test_scores = xgb_model.predict_proba(x_test)[:, 1]
    xgb_path = artifact_dir / "xgboost-risk-baseline.json"
    xgb_model.save_model(xgb_path)

    # IF sees no suspicious labels during fitting: fit only normal rows from train. Its score
    # direction is inverted so larger means more anomalous. Threshold selection remains validation-only.
    normal_train = train[train[TARGET_COLUMN] == 0][features]
    if_config = config["isolation_forest"]
    isolation = make_pipeline(
        StandardScaler(),
        IsolationForest(**if_config, contamination="auto", random_state=int(config["seed"]), n_jobs=1),
    )
    isolation.fit(normal_train)
    if_val_scores = -isolation.decision_function(x_val)
    if_threshold = choose_f1_threshold(y_val, if_val_scores)
    if_test_scores = -isolation.decision_function(x_test)
    if_path = artifact_dir / "isolation-forest-baseline.joblib"
    joblib.dump(isolation, if_path)

    rule_val_scores = rule_predictions(x_val).to_numpy(dtype=float)
    rule_threshold = 0.5  # Rules are fixed before training and are not tuned on any split.
    metrics = {
        "rules": evaluate_binary(y_test, rule_predictions(x_test), rule_threshold),
        "xgboost": evaluate_binary(y_test, xgb_test_scores, xgb_threshold),
        "isolation_forest": evaluate_binary(y_test, if_test_scores, if_threshold),
    }
    # Persist validation metrics separately as threshold-selection context, not as test results.
    validation_metrics = {
        "rules": evaluate_binary(y_val, rule_val_scores, rule_threshold),
        "xgboost": evaluate_binary(y_val, xgb_val_scores, xgb_threshold),
        "isolation_forest": evaluate_binary(y_val, if_val_scores, if_threshold),
    }
    split_summary = {}
    for name, part in frame.groupby(SPLIT_COLUMN, sort=True):
        split_summary[name] = {
            "rows": int(len(part)),
            "accounts": int(part[GROUP_COLUMN].nunique()),
            "positive_count": int(part[TARGET_COLUMN].sum()),
            "negative_count": int((part[TARGET_COLUMN] == 0).sum()),
            "positive_rate": float(part[TARGET_COLUMN].mean()),
        }
    report = {
        "experiment": "txnflow-synthetic-baseline-v1",
        "synthetic_only_notice": "Metrics measure recovery of generator-defined scenarios, not real-world fraud detection.",
        "seed": int(config["seed"]),
        "python": platform.python_version(),
        "packages": {"numpy": np.__version__, "pandas": pd.__version__,
                     "scikit_learn": sklearn.__version__, "xgboost": xgboost.__version__,
                     "joblib": joblib.__version__},
        "dataset": {
            "rows": int(len(frame)), "accounts": int(frame[GROUP_COLUMN].nunique()),
            "columns": int(len(frame.columns)), "feature_count": len(features),
            "features": features, "label_definition": "transactions inside injected suspicious episodes",
            "scenario_counts": {str(k): int(v) for k, v in frame["scenario_family"].value_counts().sort_index().items()},
            "split": split_summary,
            "csv_sha256": hashlib.sha256(csv_path.read_bytes()).hexdigest(),
        },
        "threshold_selection": {"method": "maximize validation F1; ties choose higher threshold",
                                "values": {"rules": rule_threshold, "xgboost": xgb_threshold,
                                           "isolation_forest": if_threshold}},
        "validation_metrics": validation_metrics,
        "test_metrics": metrics,
        "artifacts": {"xgboost": str(xgb_path.relative_to(output_root)),
                      "isolation_forest": str(if_path.relative_to(output_root))},
    }
    report_path = report_dir / "baseline-evaluation.json"
    report_path.write_text(json.dumps(report, indent=2, allow_nan=False) + "\n", encoding="utf-8")
    return report


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--config", type=Path, default=Path("config/default.json"))
    parser.add_argument("--output-root", type=Path, default=Path("."))
    args = parser.parse_args()
    result = run_pipeline(args.config, args.output_root)
    print(json.dumps({"dataset": result["dataset"], "packages": result["packages"],
                      "test_metrics": result["test_metrics"]}, indent=2))


if __name__ == "__main__":
    main()
