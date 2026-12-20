# Phase 5A: offline synthetic risk baseline

## Scope and status

Implemented an offline Python pipeline under `ml/`: deterministic account-history generation, decision-time feature calculation, account-grouped splits, fixed multi-signal rules, XGBoost classification, Isolation Forest anomaly scoring, validation-only threshold selection, test metrics, saved artifacts, and tests. Phase 5B adds a separate FastAPI scorer that loads these saved artifacts and a Java caller that sends derived features; the offline training pipeline itself is not called during transfers. Synthetic metrics describe the generator task only and are not evidence of real-world fraud-detection performance.

## Reproducible Windows setup

The locked dependency set targets a project-local Python 3.12 environment. From PowerShell:

```powershell
Set-Location .\ml
py -3.12 -m venv .venv
\.venv\Scripts\python.exe -m pip install -r requirements-dev.txt
\.venv\Scripts\python.exe -m pip install -e .
$env:PYTHONPATH = (Join-Path (Get-Location) 'src')
\.venv\Scripts\python.exe -m unittest discover -s tests -v
\.venv\Scripts\python.exe -m txnflow_ml.train --config config/default.json --output-root .
```

The tested environment in this workspace differed because the sandbox denied Python 3.12 `ensurepip` temporary-wheel writes and package-index installation returned no matching distribution. A local Python 3.14 virtual environment with access to its preinstalled scientific packages was used for the actual run. Those installed package versions are in `ml/reports/baseline-evaluation.json`; the locked Python 3.12 dependencies were not installed or tested here. The run used `unittest`, which ships with Python. In a normal network-enabled setup, create `.venv` and install the lock files above. No system Python was modified. Generated data and model binaries are ignored by Git.

To repeat the actual sandbox run where Python 3.14's packages are available:

```powershell
Set-Location .\ml
py -3.14 -m venv --system-site-packages --without-pip .venv314
$env:PYTHONPATH = (Join-Path (Get-Location) 'src')
\.venv314\Scripts\python.exe -m unittest discover -s tests -v
\.venv314\Scripts\python.exe -m txnflow_ml.train --config config/default.json --output-root .
```

`--system-site-packages` is a local execution workaround, not the preferred reproducible install. The lockfile install is the supported setup; an environment with matching package installation should use the first command block.

## Risk-service model artifact preparation

The risk-service image requires `ml/artifacts/xgboost-risk-baseline.json` and `ml/reports/baseline-evaluation.json`. The Dockerfile copies these files; it does not train or download a model. The artifact is ignored by Git, so prepare it before building the risk-service image from a clean checkout.

### Verified in this workspace

The model preparation environment was Python **3.14.2** with NumPy **2.4.6**, pandas **3.0.3**, scikit-learn **1.9.0**, XGBoost **3.4.1**, and joblib **1.6.0**. These versions match the current baseline report and the runtime versions required by the risk service. The direct package versions are listed in [`ml/requirements-model.txt`](../ml/requirements-model.txt).

The following training command was run with the existing `ml/.venv314` environment. Output was directed to a unique temporary directory, not the project artifact or generated-data directories. It produced 115,200 rows and 16 features; its 142,729-byte XGBoost JSON model had the same SHA-256 as the existing artifact: `0C17E4952F98325FEB0CC136140089441AA9F33C4FB4AF43094333CFB9DF1A9B`.

```powershell
Set-Location C:\Users\shagun\TxnFlow\ml
$env:PYTHONPATH = (Join-Path (Get-Location) 'src')
$verificationOutput = Join-Path $env:TEMP ('txnflow-model-verify-' + [guid]::NewGuid().ToString('N'))
try {
  .\.venv314\Scripts\python.exe -m txnflow_ml.train `
    --config config/default.json `
    --output-root $verificationOutput
  if ($LASTEXITCODE -ne 0) { throw 'Model generation failed.' }
  Get-FileHash (Join-Path $verificationOutput 'artifacts/xgboost-risk-baseline.json') -Algorithm SHA256
} finally {
  $resolvedOutput = [IO.Path]::GetFullPath($verificationOutput)
  $tempRoot = [IO.Path]::GetFullPath($env:TEMP).TrimEnd('\') + '\'
  if ($resolvedOutput.StartsWith($tempRoot, [StringComparison]::OrdinalIgnoreCase) -and
      (Split-Path $resolvedOutput -Leaf) -like 'txnflow-model-verify-*' -and
      (Test-Path -LiteralPath $resolvedOutput)) {
    Remove-Item -LiteralPath $resolvedOutput -Recurse -Force
  }
}
```

The existing environment uses preinstalled packages. Its setup is verified; installing the pinned requirements into a new environment has not been verified in this workspace.

### Fresh environment preparation (package installation not verified here)

Use Python **3.14.2** and the exact direct dependencies in `requirements-model.txt`. From PowerShell:

```powershell
Set-Location C:\Users\shagun\TxnFlow\ml
py -3.14 -m venv .venv-model
.\.venv-model\Scripts\python.exe -m pip install -r requirements-model.txt
$env:PYTHONPATH = (Join-Path (Get-Location) 'src')
.\.venv-model\Scripts\python.exe -m txnflow_ml.train `
  --config config/default.json `
  --output-root .
```

The package-install command requires an environment that can obtain the pinned packages from its configured package index; that installation step was not run here. The training command writes the generated dataset under `ml/data/generated/`, the model under `ml/artifacts/`, and its evaluation report under `ml/reports/`. It does not fetch an alternative model. Verify the prepared artifact with:

```powershell
Get-FileHash .\artifacts\xgboost-risk-baseline.json -Algorithm SHA256
```

For the current configuration and verified versions, the expected artifact SHA-256 is `0C17E4952F98325FEB0CC136140089441AA9F33C4FB4AF43094333CFB9DF1A9B`.

### Build the risk-service image

First ensure the two required files exist. The root `.dockerignore` applies to both Compose build contexts and excludes environment files, SQL, generated outputs, and unrelated directories while preserving the backend and risk-service inputs. The verified non-building check below uses a sanitized temporary context so it does not access `.env` at all. It validates the Dockerfile and required `COPY` paths without building an image or changing a running service:

```powershell
Set-Location C:\Users\shagun\TxnFlow
if (-not (Test-Path .\ml\artifacts\xgboost-risk-baseline.json) -or
    -not (Test-Path .\ml\reports\baseline-evaluation.json)) { throw 'Prepare the risk model first.' }
$buildCheck = Join-Path $env:TEMP ('txnflow-risk-build-check-' + [guid]::NewGuid().ToString('N'))
try {
  foreach ($directory in @('risk-service/app', 'ml/artifacts', 'ml/reports')) {
    New-Item -ItemType Directory -Path (Join-Path $buildCheck $directory) -Force | Out-Null
  }
  foreach ($file in @(
      'risk-service/Dockerfile', 'risk-service/requirements.txt',
      'risk-service/app/__init__.py', 'risk-service/app/main.py',
      'risk-service/app/model.py', 'risk-service/app/schemas.py',
      'ml/artifacts/xgboost-risk-baseline.json', 'ml/reports/baseline-evaluation.json')) {
    Copy-Item -LiteralPath $file -Destination (Join-Path $buildCheck $file)
  }
  Push-Location $buildCheck
  try {
    docker buildx build --check --file risk-service/Dockerfile .
    if ($LASTEXITCODE -ne 0) { throw 'Risk-service Dockerfile check failed.' }
  } finally { Pop-Location }
} finally {
  if (Test-Path -LiteralPath $buildCheck) { Remove-Item -LiteralPath $buildCheck -Recurse -Force }
}
```

The check above was verified in this workspace and reported no warnings. It did not start, stop, replace, or rebuild a container. After reviewing the local build-context handling, an image-only build is:

```powershell
docker compose build risk-service
```

This image build does not start, stop, or replace a container. Starting or updating services is a separate operation. The Dockerfile continues to validate artifact metadata and model feature order at service startup. This Compose image-build command was not run in this phase to avoid changing image state. Compose may read root `.env` values for configuration interpolation, but the root `.dockerignore` excludes that file and other environment files from the Docker build context. `.gitignore` alone does not control Docker contexts.

## Dataset design and labels

`ml/config/default.json` is the generation configuration. It creates 2,400 independent synthetic accounts with 48 chronologically ordered transfer attempts each (115,200 events total), seeded with `20261015`. Accounts have different typical amounts, account ages, beneficiary/device histories, occasional normal failures, rare normal amount spikes, and transaction intervals between 18 and 54 hours. No event moves actual money.

Twenty-four percent of accounts are selected for one injected episode, using one of four behavior combinations:

- `credential_takeover`: two high deviations to new beneficiaries from a new device, at night.
- `velocity_burst`: five quick attempts to new beneficiaries.
- `beneficiary_mule`: three quick attempts to one new repeated beneficiary.
- `retry_abuse`: several failed attempts to a new beneficiary followed by a successful attempt.

Every event within the injected episode is labeled suspicious, including failed attempts. All other events are normal, including occasional high amounts by themselves. The label is generated from the injected scenario boundaries; it is not a claim that an event would be confirmed as fraud in a real financial institution. This gives known labels to evaluate behavior recovery while preserving realistic overlap and occasional normal deviations. It also makes models vulnerable to learning the generator's scenario signatures, which explains why exceptionally strong supervised results must be read cautiously.

## Features and leakage controls

The training features are an explicit ordered allowlist in `ml/src/txnflow_ml/features.py`, with human-readable definitions in `ml/config/feature-definitions.json`. They describe the current request and only earlier account events: amount compared with prior successful amounts, recent attempt velocity, prior failures, time, account age, and beneficiary/device novelty. Histories are processed chronologically; past outcomes can inform a later request, but the current event outcome is appended only after its features are computed.

The label, scenario family, account/beneficiary/device tokens, transaction sequence, timestamps, and split name are retained only for auditing and are forbidden model columns. Identifier tokens are not embedded into numeric features. A fail-closed feature validator compares selected names to the allowlist.

Accounts, rather than individual transactions, are assigned to partitions using two seeded group splits. Target proportions are 60/20/20; no account occurs across train, validation, and test. This prevents histories or repeated account-level behavior from crossing partitions. XGBoost is fitted on train only and uses class weighting derived from training labels. Isolation Forest is fitted only on normal training rows. Both model thresholds are selected by maximum F1 on validation; ties favor the higher threshold. The final test split is not used for fitting or threshold selection.

## Baselines and evaluation

- Rules use fixed multi-signal conditions declared before model fitting. An amount spike alone deliberately does not trigger a rule.
- XGBoost is the supervised binary classifier; class imbalance is handled with `scale_pos_weight` from the training split.
- Isolation Forest is an unsupervised anomaly ranker fit to normal training features; its raw anomaly direction is inverted so larger scores indicate more anomalous behavior.
- The report gives confusion matrices, precision, recall, F1, average precision (stepwise PR-AUC), and ROC-AUC. Average precision/PR-AUC is especially useful here because suspicious events are a small minority; accuracy alone would conceal missed events. High recall catches more generated suspicious events but can flag more normal activity for review. High precision reduces false alarms while potentially missing more suspicious events.

The exact run output is stored in `ml/reports/baseline-evaluation.json`. The generated CSV, copied configuration, and feature definitions are written to `ml/data/generated/`; model artifacts are written to `ml/artifacts/`. Both directories are ignored by Git. The JSON report records the seed, package versions, row/account counts, class and scenario counts, split counts, CSV SHA-256, thresholds, and test/validation metrics.

### Observed default run

The completed run used Python 3.14.2, NumPy 2.4.6, pandas 3.0.3, scikit-learn 1.9.0, XGBoost 3.4.1, and joblib 1.6.0. It generated 115,200 rows and 16 features. There were 1,989 suspicious events (1.73%) and 113,211 normal events (98.27%). The test split contained 350 suspicious and 22,690 normal events.

| Test baseline | TP | FP | FN | TN | Precision | Recall | F1 | PR-AUC / AP | ROC-AUC |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Rules | 216 | 29 | 134 | 22,661 | 0.8816 | 0.6171 | 0.7261 | 0.5499 | 0.8079 |
| XGBoost | 348 | 0 | 2 | 22,690 | 1.0000 | 0.9943 | 0.9971 | 1.0000 | 1.0000 |
| Isolation Forest | 188 | 550 | 162 | 22,140 | 0.2547 | 0.5371 | 0.3456 | 0.3570 | 0.9727 |

XGBoost's near-perfect test result is a property of this controlled synthetic generator and the repeated signatures of the four injected patterns. It must not be presented as expected fraud detection quality. The rules are more interpretable but miss 134 generated positives. Isolation Forest recovers a little over half of the positives at its validation-selected threshold while producing 550 false positives. Thresholds and confusion matrices are in the JSON report.

## Actual tests and limitations

Command run from `ml`:

```powershell
$env:PYTHONPATH = (Join-Path (Get-Location) 'src')
\.venv314\Scripts\python.exe -m unittest discover -s tests -v
```

Result for the Phase 5A baseline suite at implementation time: **6 tests passed**. They verify generator reproducibility and scenario labels, decision-time feature integrity and leakage checks, large-amount-only rule behavior, group split stability, metric/threshold behavior, artifact/report creation, and test-set accounting. Phase 5A.1 adds four tests; the combined suite now has **10 passing tests**. Robustness details are in [the separate audit report](ml-robustness-audit.md). An earlier test run failed because Python temporary directories inherited sandbox restrictions; the integration test now uses an ignored project-local output directory and the final run passed. The exact command, environment, and metrics above are the completed run; the Python 3.12 pinned install remains unverified due the sandbox limitations described earlier.

Limitations: the population and attack patterns are hand-designed, labels are generator-defined, and transaction times and behavior distributions are simplified. The model comparison is not a production selection. There is no calibration study, temporal drift evaluation, external dataset, explainability layer, human review UI/approval endpoint, or real-world fraud outcome. The standalone artifact-validating FastAPI scorer and fail-closed Spring integration now exist; the feature mapping, decision policy, and Java transaction boundary are documented in [the risk API contract](risk-api-contract.md). This synthetic model remains experimental and cannot establish real-world fraud-detection capability.
