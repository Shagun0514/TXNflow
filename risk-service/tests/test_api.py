import json
import os
import unittest
from pathlib import Path

from fastapi.testclient import TestClient

from app.main import create_app
from app.model import ArtifactLoadError, load_model_artifacts
from app.schemas import RiskFeatures
from unittest.mock import patch


ROOT = Path(__file__).resolve().parents[2]
MODEL = ROOT / "ml" / "artifacts" / "xgboost-risk-baseline.json"
REPORT = ROOT / "ml" / "reports" / "baseline-evaluation.json"


def sample_features():
    return {
        "log_amount_inr": 6.0,
        "amount_to_history_median": 1.1,
        "amount_robust_zscore": 0.2,
        "transactions_last_1h": 0,
        "transactions_last_24h": 1,
        "beneficiary_transactions_last_24h": 0,
        "distinct_beneficiaries_last_24h": 1,
        "failed_attempts_last_24h": 0,
        "minutes_since_previous_transaction": 2880.0,
        "account_age_days": 800.0,
        "hour_sin": 0.0,
        "hour_cos": 1.0,
        "is_night": 0,
        "is_weekend": 0,
        "beneficiary_is_new": 1,
        "device_is_new": 0,
    }


class RiskApiTests(unittest.TestCase):
    def setUp(self):
        self.client_context = TestClient(create_app(MODEL, REPORT, (0.55, 0.90)))
        self.client = self.client_context.__enter__()

    def tearDown(self):
        self.client_context.__exit__(None, None, None)

    def test_health_and_valid_request_contract(self):
        health = self.client.get("/health")
        self.assertEqual(health.status_code, 200)
        self.assertTrue(health.json()["ready"])
        response = self.client.post("/api/v1/risk/score", json={
            "schemaVersion": "txnflow.risk.v1", "transactionId": 41,
            "features": sample_features(),
        })
        self.assertEqual(response.status_code, 200)
        body = response.json()
        self.assertEqual(body["schemaVersion"], "txnflow.risk.v1")
        self.assertGreaterEqual(body["modelScore"], 0)
        self.assertLessEqual(body["modelScore"], 1)
        self.assertEqual(body["scoreInterpretation"], "UNCALIBRATED_MODEL_SCORE")
        self.assertNotIn("featureContributions", body)

    def test_missing_extra_malformed_nonfinite_and_wrong_version_are_rejected(self):
        valid = {"schemaVersion": "txnflow.risk.v1", "transactionId": 41,
                 "features": sample_features()}
        cases = []
        missing = json.loads(json.dumps(valid)); del missing["features"]; cases.append(missing)
        extra = json.loads(json.dumps(valid)); extra["surprise"] = True; cases.append(extra)
        malformed = json.loads(json.dumps(valid)); malformed["features"]["transactions_last_1h"] = -1; cases.append(malformed)
        wrong_type = json.loads(json.dumps(valid)); wrong_type["features"]["log_amount_inr"] = "6.0"; cases.append(wrong_type)
        wrong_version = json.loads(json.dumps(valid)); wrong_version["schemaVersion"] = "v99"; cases.append(wrong_version)
        for body in cases:
            with self.subTest(body=body):
                self.assertEqual(self.client.post("/api/v1/risk/score", json=body).status_code, 422)
        nonfinite = json.dumps(valid).replace('"log_amount_inr": 6.0', '"log_amount_inr": NaN')
        self.assertEqual(self.client.post("/api/v1/risk/score", content=nonfinite,
                                          headers={"content-type": "application/json"}).status_code, 422)

    def test_missing_or_incompatible_artifacts_fail_loading(self):
        with self.assertRaises(ArtifactLoadError):
            load_model_artifacts(MODEL.with_name("missing-model.json"), REPORT)
        with self.assertRaises(ArtifactLoadError):
            load_model_artifacts(MODEL, REPORT.with_name("missing-report.json"))
        with patch("app.model.sklearn.__version__", "0.0"):
            with self.assertRaises(ArtifactLoadError):
                load_model_artifacts(MODEL, REPORT)
        with self.assertRaises(RuntimeError):
            with TestClient(create_app(MODEL.with_name("missing-model.json"), REPORT)):
                self.fail("application should not become ready with missing model artifacts")

    def test_invalid_policy_thresholds_are_rejected(self):
        with self.assertRaises(ValueError):
            create_app(MODEL, REPORT, (0.9, 0.55))


if __name__ == "__main__":
    unittest.main()
