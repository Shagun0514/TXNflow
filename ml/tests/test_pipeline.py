import copy
import json
import unittest
from pathlib import Path

import numpy as np
import pandas as pd
from txnflow_ml.evaluation import choose_f1_threshold, evaluate_binary
from txnflow_ml.features import (FEATURE_COLUMNS, FORBIDDEN_FEATURES, GROUP_COLUMN,
                                 TARGET_COLUMN, validate_feature_columns)
from txnflow_ml.generator import PATTERNS, generate_dataset
from txnflow_ml.rules import rule_predictions
from txnflow_ml.splitting import grouped_split
from txnflow_ml.train import run_pipeline


def compact_config():
    with open("config/default.json", encoding="utf-8") as stream:
        config = json.load(stream)
    config = copy.deepcopy(config)
    config["seed"] = 731
    config["dataset"]["account_count"] = 160
    config["dataset"]["transactions_per_account"] = 24
    config["xgboost"]["n_estimators"] = 16
    config["isolation_forest"]["n_estimators"] = 24
    return config


class PipelineTests(unittest.TestCase):
    def test_generator_is_reproducible_and_labels_valid(self):
        config = compact_config()
        first = generate_dataset(config)
        second = generate_dataset(config)
        pd.testing.assert_frame_equal(first, second)
        self.assertLessEqual(set(first[TARGET_COLUMN].unique()), {0, 1})
        self.assertTrue(set(first.loc[first[TARGET_COLUMN] == 1, "scenario_family"]).issubset(PATTERNS))
        self.assertTrue((first.loc[first[TARGET_COLUMN] == 0, "scenario_family"] == "normal").all())
        for pattern in PATTERNS:
            self.assertTrue((first["scenario_family"] == pattern).any(), f"missing generated scenario {pattern}")

    def test_features_are_allowlisted_decision_time_values_only(self):
        frame = generate_dataset(compact_config())
        validate_feature_columns(FEATURE_COLUMNS)
        self.assertFalse(set(FEATURE_COLUMNS) & FORBIDDEN_FEATURES)
        self.assertTrue(np.isfinite(frame[FEATURE_COLUMNS].to_numpy(dtype=float)).all())
        self.assertTrue((frame["account_age_days"] >= 0).all())
        self.assertTrue((frame["amount_to_history_median"] > 0).all())
        self.assertTrue(frame.groupby(GROUP_COLUMN)["transaction_sequence"].apply(
            lambda seq: seq.is_monotonic_increasing).all()
        )
        with self.assertRaisesRegex(ValueError, "Forbidden"):
            validate_feature_columns(FEATURE_COLUMNS + [TARGET_COLUMN])

    def test_large_amount_by_itself_does_not_trigger_rule(self):
        row = {column: 0 for column in FEATURE_COLUMNS}
        row.update({"amount_to_history_median": 8.0, "amount_robust_zscore": 8.0,
                    "log_amount_inr": 20.0})
        self.assertEqual(rule_predictions(pd.DataFrame([row])).tolist(), [0])

    def test_group_split_is_reproducible_and_keeps_accounts_together(self):
        frame = generate_dataset(compact_config())
        split1 = grouped_split(frame, compact_config())
        split2 = grouped_split(frame, compact_config())
        self.assertEqual(split1["split"].tolist(), split2["split"].tolist())
        self.assertTrue(split1.groupby(GROUP_COLUMN)["split"].nunique().eq(1).all())
        self.assertEqual(set(split1["split"]), {"train", "validation", "test"})

    def test_metric_and_threshold_pipeline_uses_supplied_validation_scores(self):
        truth = np.array([0, 0, 0, 1, 1, 1])
        scores = np.array([0.05, 0.1, 0.8, 0.4, 0.7, 0.9])
        threshold = choose_f1_threshold(truth, scores)
        result = evaluate_binary(truth, scores, threshold)
        self.assertTrue(0 <= threshold <= 1)
        self.assertEqual(result["samples"], 6)
        self.assertEqual(sum(sum(row) for row in result["confusion_matrix"]), 6)
        for metric in ("precision", "recall", "f1", "pr_auc_average_precision"):
            self.assertTrue(0 <= result[metric] <= 1)

    def test_end_to_end_pipeline_writes_real_metrics_and_artifacts(self):
        config = compact_config()
        local_temp = Path(".tmp")
        local_temp.mkdir(exist_ok=True)
        config_path = local_temp / "test-config.json"
        output_path = local_temp / "test-output"
        config_path.write_text(json.dumps(config), encoding="utf-8")
        (local_temp / "feature-definitions.json").write_text(
            Path("config/feature-definitions.json").read_text(encoding="utf-8"), encoding="utf-8"
        )
        result = run_pipeline(config_path, output_path)
        report = json.loads((output_path / "reports/baseline-evaluation.json").read_text())
        self.assertEqual(result["test_metrics"], report["test_metrics"])
        self.assertEqual(result["dataset"]["rows"], 160 * 24)
        self.assertEqual(set(report["test_metrics"]), {"rules", "xgboost", "isolation_forest"})
        self.assertTrue(all(metric["samples"] == report["dataset"]["split"]["test"]["rows"]
                            for metric in report["test_metrics"].values()))
        self.assertTrue((output_path / "data/generated/synthetic-transactions.csv").exists())
        self.assertTrue((output_path / "data/generated/dataset-generation-config.json").exists())
        self.assertTrue((output_path / "data/generated/feature-definitions.json").exists())
        self.assertTrue((output_path / "artifacts/xgboost-risk-baseline.json").exists())
        self.assertTrue((output_path / "artifacts/isolation-forest-baseline.joblib").exists())
        self.assertEqual(set(report["dataset"]["split"]), {"train", "validation", "test"})


if __name__ == "__main__":
    unittest.main()
