# Phase 5A.1: synthetic generalization and robustness audit

## Scope and evaluation changes

This is an additional evaluation of the offline Phase 5A baseline. It does not change the transaction engine, database, or historical baseline report. It does not connect a model to a live transfer or provide FastAPI.

`ml/config/robustness-audit.json` defines a new fixed-seed (`20261016`) domain-shift challenge and benign unusual population. `ml/src/txnflow_ml/run_robustness.py` loads the saved Phase 5A XGBoost and Isolation Forest artifacts, and reads the saved account-grouped CSV. The rules and both models use the original validation-selected thresholds for all new slices; no threshold is tuned on either challenge dataset. The only refits are explicit XGBoost feature ablations, each trained on original training accounts and thresholded on original validation accounts before scoring original test accounts.

The challenge changes normal amounts, variance, frequency, novelty, failed-attempt, and amount-spike rates. Its four weighted suspicious profiles use weaker, slower, or combined signals: `blended_low_signal`, `slow_novelty`, `distributed_retry`, and `credential_subtle`. These profiles are outside the original four fixed recipes, though still produced by a related hand-authored generator. The benign population has no injected suspicious events, but raises normal amount variation/spikes, new beneficiary/device rates, failure rates, and transaction frequency. Its unusual subset is selected using current features (amount/history ratio >= 2, new beneficiary/device, a prior-hour transaction, or a prior failed attempt); all subset labels remain normal by construction.

The original report `ml/reports/baseline-evaluation.json` was not rewritten. Its SHA-256 recorded by the audit matches the file after evaluation. New output is isolated in `ml/reports/robustness-audit.json`.

## Account isolation and remaining generator dependence

The audit rechecked the saved original CSV: 1,440 train, 480 validation, and 480 test accounts, with zero account-ID intersections for each pair of splits. Therefore, prior events from one account cannot appear in another split. This does not prevent the same generator recipes and labeling rules from appearing across accounts and splits. The model can learn those shared signatures without seeing the same account twice.

The original test feature audit confirms close alignment between injected labels and observable behavioral features. On original test rows, `transactions_last_1h` alone has average precision 0.9297; `distinct_beneficiaries_last_24h` has 0.7025 and `transactions_last_24h` has 0.6716. XGBoost gain importance is led by `minutes_since_previous_transaction` (0.6060), `transactions_last_1h` (0.2185), `distinct_beneficiaries_last_24h` (0.0572), `transactions_last_24h` (0.0566), and `device_is_new` (0.0343). Permuting `minutes_since_previous_transaction` reduces test average precision by 0.3369 on average across three fixed-seed shuffles. These are predictive associations in this generator, not label leakage from an explicit target column and not causal evidence.

Single-feature removal barely changes the original-test result: F1 remains 0.9986 without `minutes_since_previous_transaction`, 0.9986 without `transactions_last_1h`, and 0.9971 without `distinct_beneficiaries_last_24h`. The signals are redundant. Removing the three highest gain features together lowers F1 to 0.8794 (277 TP, 3 FP, 73 FN, 22,687 TN). Removing the top five lowers F1 to 0.5686 (143 TP, 10 FP, 207 FN, 22,680 TN) and average precision to 0.5659. Thus a small group of correlated time/velocity/novelty features accounts for much of the near-perfect thresholded score, but no single feature explains it alone.

## Results

All confusion matrices use rows = actual `[normal, suspicious]` and columns = predicted `[normal, suspicious]`. Challenge thresholds were frozen at rules `0.5`, XGBoost `0.99793744`, and Isolation Forest `0.10835547` from the original validation split.

| Shifted challenge (25,600 events; 1,020 suspicious) | Confusion matrix `[[TN, FP], [FN, TP]]` | Precision | Recall | F1 | PR-AUC / AP |
|---|---:|---:|---:|---:|---:|
| Rules | `[[24443, 137], [793, 227]]` | 0.6236 | 0.2225 | 0.3280 | 0.1698 |
| XGBoost | `[[24578, 2], [388, 632]]` | 0.9968 | 0.6196 | 0.7642 | 0.9847 |
| Isolation Forest | `[[21973, 2607], [323, 697]]` | 0.2110 | 0.6833 | 0.3224 | 0.1947 |

XGBoost retains a high ranking score on this authored shift, but its frozen operating threshold catches 632 of 1,020 suspicious events (recall 0.6196), far below the original test recall 0.9943. Precision remains high because only two benign challenge events are flagged. Isolation Forest has higher recall, with 2,607 false positives. Fixed rules have low recall for the changed, slower patterns. These comparisons use the same rows and frozen thresholds; they are not threshold-optimized per challenge.

| Benign sensitivity slice | Events | All labels normal | Rule alerts | XGBoost alerts | Isolation Forest alerts |
|---|---:|---:|---:|---:|---:|
| Full shifted benign population | 19,200 | Yes | 252 (1.31%) | 14 (0.073%) | 3,192 (16.63%) |
| Designed unusual subset | 12,578 | Yes | 252 (2.00%) | 14 (0.11%) | 3,039 (24.16%) |

Since both benign slices have no positive labels, PR-AUC and ROC-AUC are reported as null; precision, recall, and F1 are zero by the evaluator's convention. False-positive counts/rates are the useful measurements here. XGBoost's low alert count uses its very high original validation threshold and does not establish calibration or acceptable real-world false-positive rates.

## Reproduction and tests

Run from the `ml` directory in the tested workspace environment:

```powershell
$env:PYTHONPATH = (Join-Path (Get-Location) 'src')
\.venv314\Scripts\python.exe -m unittest discover -s tests -v
\.venv314\Scripts\python.exe -m txnflow_ml.run_robustness --root . --config config/robustness-audit.json
```

The audit ran on the same local Python 3.14.2 environment and packages recorded in the Phase 5A report. **10 tests passed**: the original six plus four tests for deterministic weak/mixed scenarios, benign-only unusual events, false-positive evaluation at a fixed threshold, and undefined PR-AUC for an all-benign slice. The first audit attempt exposed scikit-learn warnings and a meaningless average-precision value for no-positive data; it was stopped before accepting its output. The evaluator now stores PR-AUC/ROC-AUC as null when no positives exist, and the successful rerun completed without those warnings.

The report contains package versions, seed, profile definitions, per-model confusion matrices and metrics, account split intersections, feature importance/permutation/univariate diagnostics, ablations, and test-set reproducibility details.

## Interpretation limits

The very strong ranking performance on the changed scenario mix means this audit did not show that XGBoost fails to rank these particular generated episodes. Its thresholded recall did fall substantially because the threshold was kept fixed. The benign slice shows low XGBoost alert counts under these chosen distributions, while Isolation Forest produces many false positives. None of those outcomes generalize to actual users, institutions, or confirmed fraud: labels remain hand-assigned from synthetic episode boundaries; the challenge shares feature calculation and generator structure; distributions are limited and manually authored; the unusual slice is selected by designed feature rules; and the sample is not a statistically validated production population. More independent generators, temporal holdouts, calibrated thresholds, external labeled data, and operational cost analysis remain future work.
