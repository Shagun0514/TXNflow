import copy
import json
import unittest
from pathlib import Path

import pandas as pd

from txnflow_ml.evaluation import evaluate_binary
from txnflow_ml.generator import generate_dataset


def base_config():
    with open("config/default.json", encoding="utf-8") as stream:
        return json.load(stream)


class RobustnessDataTests(unittest.TestCase):
    def test_changed_weak_mixed_profiles_are_seeded_and_labeled(self):
        config = base_config()
        config["seed"] = 991
        config["dataset"].update({
            "account_count": 100,
            "transactions_per_account": 24,
            "suspicious_account_fraction": 0.5,
            "normal_amount_log_sigma": 1.0,
            "normal_new_beneficiary_probability": 0.3,
            "scenario_specs": [
                {"name": "weak_mixed", "weight": 1, "profile": {
                    "size": 3, "interval_minutes": 30,
                    "amount_multiplier_range": [1.2, 1.8],
                    "beneficiary_mode": "shared_new", "device_mode": "existing",
                    "failure_prefix": 0, "night": False,
                }},
                {"name": "slow_novelty", "weight": 1, "profile": {
                    "size": 2, "interval_minutes": 180,
                    "amount_multiplier_range": [1.1, 1.4],
                    "beneficiary_mode": "per_event_new", "device_mode": "existing",
                    "failure_prefix": 0, "night": False,
                }},
            ],
        })
        first = generate_dataset(config)
        second = generate_dataset(copy.deepcopy(config))
        pd.testing.assert_frame_equal(first, second)
        suspicious = first[first["fraud_label"] == 1]
        self.assertEqual(set(suspicious["scenario_family"]), {"weak_mixed", "slow_novelty"})
        self.assertEqual(set(first["fraud_label"].unique()), {0, 1})
        for account_id, account_rows in suspicious.groupby("account_id"):
            self.assertEqual(account_rows["scenario_family"].nunique(), 1)

    def test_benign_unusual_distribution_contains_only_normal_labels(self):
        config = base_config()
        config["seed"] = 992
        config["dataset"].update({
            "account_count": 100,
            "transactions_per_account": 24,
            "suspicious_account_fraction": 0.0,
            "normal_amount_log_sigma": 1.2,
            "normal_new_beneficiary_probability": 0.5,
            "normal_new_device_probability": 0.2,
            "normal_failed_attempt_probability": 0.1,
            "normal_large_amount_spike_probability": 0.2,
            "normal_interval_hours_min": 4,
            "normal_interval_hours_max": 72,
        })
        frame = generate_dataset(config)
        self.assertEqual(int(frame["fraud_label"].sum()), 0)
        unusual = (
            frame["amount_to_history_median"].ge(2.0)
            | frame["beneficiary_is_new"].eq(1)
            | frame["device_is_new"].eq(1)
            | frame["transactions_last_1h"].ge(1)
            | frame["failed_attempts_last_24h"].ge(1)
        )
        self.assertGreater(int(unusual.sum()), 0)
        self.assertEqual(int(frame.loc[unusual, "fraud_label"].sum()), 0)

    def test_fixed_threshold_evaluation_counts_benign_false_alarms(self):
        y = [0, 0, 0, 0, 1, 1]
        scores = [0.8, 0.7, 0.1, 0.2, 0.9, 0.3]
        metrics = evaluate_binary(y, scores, threshold=0.5)
        self.assertEqual(metrics["confusion_matrix"], [[2, 2], [1, 1]])
        self.assertEqual(metrics["precision"], 1 / 3)
        self.assertEqual(metrics["recall"], 0.5)

    def test_all_benign_slice_reports_false_alarms_without_inventing_pr_auc(self):
        metrics = evaluate_binary([0, 0, 0], [0.9, 0.2, 0.8], threshold=0.5)
        self.assertEqual(metrics["confusion_matrix"], [[1, 2], [0, 0]])
        self.assertIsNone(metrics["pr_auc_average_precision"])
        self.assertIsNone(metrics["roc_auc"])


if __name__ == "__main__":
    unittest.main()
