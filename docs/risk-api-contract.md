# Risk API contract (v1)

The separate FastAPI process exposes `GET /health` and `POST /api/v1/risk/score`. The Python process has no MySQL client, account model, or financial write path. Spring Boot owns idempotency, risk lifecycle persistence, account locks, balances, ledger, and transaction commits.

## Request

```json
{
  "schemaVersion": "txnflow.risk.v1",
  "transactionId": 123,
  "features": {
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
    "device_is_new": 0
  }
}
```

Feature keys, scalar types, order, and meaning are checked against the trained model and `ml/config/feature-definitions.json`. The model has no scaler or additional preprocessing artifact: its exact 16-column ordered numeric frame is passed to the saved XGBoost classifier. The loader checks the report experiment, declared XGBoost version, model feature names/order, and model file checksum before readiness. Extra/missing fields, wrong types, out-of-range binary flags, non-finite values, and unsupported schema versions are rejected with 422 and a response that does not echo submitted values.

The transfer API accepts an optional opaque `deviceId`; Spring stores only its SHA-256 digest. Since the training feature set has no separate unknown-device value, an omitted device ID maps to `device_is_new=0`, the neutral/known value. That encoding is a modeling limitation. In Compose, Python and Java thresholds must be configured identically; Java rejects a response whose risk category does not match its configured thresholds.

## Response

```json
{
  "schemaVersion": "txnflow.risk.v1",
  "assessmentStatus": "ASSESSED",
  "modelScore": 0.12,
  "riskLevel": "LOW",
  "policyDecision": "PROCEED",
  "modelVersion": "txnflow-synthetic-baseline-v1+<artifact-sha256-prefix>",
  "signals": ["xgboost_binary_classifier"],
  "scoreInterpretation": "UNCALIBRATED_MODEL_SCORE"
}
```

`modelScore` is an uncalibrated score from a classifier evaluated only on generator-defined synthetic labels. It is not a real-world fraud probability. `signals` identifies the scoring component; the service does not claim feature contributions or causal explanations. The business policy is separate: configurable defaults are LOW `< 0.55` and MEDIUM `[0.55, 0.90)` => proceed; HIGH `>= 0.90` => hold as `PENDING_REVIEW`. A high score is not a fraud finding. These thresholds are simulator defaults and have not been validated for real transactions.

## Spring transaction boundary and failures

Spring first commits the transaction/idempotency claim. It then commits a short repeatable-read, read-only feature snapshot and releases that connection. The HTTP call happens after that transaction ends and before any account lock. The 500 ms connect and 2 s response timeouts bound the call. A status claim (`ASSESSING`) prevents ordinary duplicate risk requests; stale assessments can be reclaimed after 30 seconds. Risk response persistence is a separate short transaction.

LOW/MEDIUM assessment metadata and its audit event commit before the existing locked financial transaction. If financial work subsequently fails, balances and ledger roll back as before, while the successful assessment and its audit remain; the transaction becomes FAILED or ROLLED_BACK. Transient connection failures, timeouts, and HTTP 5xx responses receive at most three calls in one assessment claim, with 100 ms then 200 ms backoff. Contract failures are not retried. Exhaustion persists `RETRY_EXHAUSTED`; transfers remain financially PENDING and fail closed. Each same-key request is compared against the original canonical request hash. A stale assessment claim can be recovered after 30 seconds; the saved input fingerprint must match the claim that is currently active. A persisted `ASSESSED` result is safe to resume through the existing financial transaction after a process crash. MySQL idempotency and account locks prevent a second financial effect.

High-risk transactions remain financially PENDING. A principal with the `txnflow-operator` authority from the configured Keycloak realm-role ID-token claim can list `GET /api/risk/reviews`, inspect `GET /api/risk/reviews/{transactionId}/history`, and decide with `POST /api/risk/reviews/{transactionId}/decision` using `{ "decision": "APPROVED|REJECTED", "note": "..." }`. Reviewer and stable actor IDs are derived from the mapped authenticated principal; reviewer identity is not accepted in the request. Decisions are persisted in `risk_review_history` and `audit_logs`. Approval sets a separate risk status and invokes the same locked Java transfer path, which rechecks account status, currency, and balance. Repeating an approval safely recovers a crash after the decision commit. `GET /api/risk/reviews/metrics` returns aggregate attempt latency, failures, risk-level counts, pending reviews, and exhausted retries.

Risk assessment is not part of a distributed transaction with MySQL. A successful external score may exist even if a later MySQL operation fails, but only Spring can execute financial writes. No network call occurs under account locks. The repeatable-read feature snapshot ends before the HTTP call; the feature values and immutable transaction inputs are SHA-256 fingerprinted and the response can only be saved for the currently claimed fingerprint. Feature history can evolve while risk service is down, so a fresh retry produces a new assessment for the same durable transaction, while late responses from an older claim cannot overwrite the current claim. This is a best-effort external assessment followed by an authoritative local commit, not distributed atomicity. Operator endpoints require the trusted `txnflow-operator` role claim from the authenticated Keycloak ID token; model scores are not calibrated probabilities, and thresholds are simulator policy only.

## Local run (Windows PowerShell)

```powershell
Set-Location risk-service
py -3.14 -m venv .venv
$pythonExe = Join-Path (Get-Location) '.venv\Scripts\python.exe'
& $pythonExe -m pip install -r requirements.txt
$env:PYTHONPATH = (Get-Location).Path
& $pythonExe -m uvicorn app.main:app --host 127.0.0.1 --port 8000
```

The checked environment is Python 3.14.2, FastAPI 0.143.0, Uvicorn 0.54.0, Pydantic 2.14.1, NumPy 2.4.6, pandas 3.0.3, scikit-learn 1.9.0, XGBoost 3.4.1, and httpx 0.28.1. Artifact loading requires the exact reported XGBoost and scikit-learn versions and the exact model feature order. Test with `$env:PYTHONPATH = (Get-Location).Path; & $pythonExe -m unittest discover -s tests -v`. The project-local `.venv` is ignored by Git. Model artifacts and generated data remain under ignored `ml/artifacts/` and `ml/data/generated/`; historical evaluation reports are not rewritten. This environment could execute the installed compatible packages under Python 3.14.2, but its package index returned no distributions during the attempt to populate a fully isolated `.venv`; a fresh local installation remains to be verified where package-index access is available.

For a Compose launch from repository root, use `docker compose up --build`. Compose calls the backend via `http://risk-service:8000`; the host API is at `http://localhost:8080`. The existing MySQL volume and 3307 host port are retained. Existing databases need additive migrations V003 and V004 once. V004 adds risk claim metadata, review history, and aggregate attempt observations; it does not reset or rewrite account/transaction history.
