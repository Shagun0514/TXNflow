"""Binary risk evaluation and validation-only threshold selection."""

import numpy as np
from sklearn.metrics import (average_precision_score, confusion_matrix, f1_score,
                             precision_score, recall_score, roc_auc_score)


def choose_f1_threshold(y_true, scores) -> float:
    """Select threshold on validation scores only; ties favor the higher threshold."""
    y = np.asarray(y_true, dtype=int)
    values = np.asarray(scores, dtype=float)
    if values.ndim != 1 or len(y) != len(values) or not len(y):
        raise ValueError("Threshold selection requires equally sized nonempty vectors")
    candidates = np.unique(np.concatenate(([0.0], values, [1.0])))
    ranked = [(f1_score(y, values >= threshold, zero_division=0), threshold)
              for threshold in candidates]
    best_f1 = max(score for score, _ in ranked)
    return float(max(threshold for score, threshold in ranked if np.isclose(score, best_f1)))


def evaluate_binary(y_true, scores, threshold: float) -> dict:
    y = np.asarray(y_true, dtype=int)
    values = np.asarray(scores, dtype=float)
    pred = (values >= threshold).astype(int)
    matrix = confusion_matrix(y, pred, labels=[0, 1])
    result = {
        "threshold": float(threshold),
        "samples": int(len(y)),
        "positive_count": int(y.sum()),
        "positive_rate": float(y.mean()) if len(y) else 0.0,
        "confusion_matrix_labels": ["normal", "suspicious"],
        "confusion_matrix": matrix.tolist(),
        "precision": float(precision_score(y, pred, zero_division=0)),
        "recall": float(recall_score(y, pred, zero_division=0)),
        "f1": float(f1_score(y, pred, zero_division=0)),
        # PR-AUC is not meaningful without any positive labels; retain the confusion matrix
        # and false-positive counts for intentionally all-benign stress slices.
        "pr_auc_average_precision": (
            float(average_precision_score(y, values)) if np.any(y == 1) else None
        ),
    }
    result["roc_auc"] = float(roc_auc_score(y, values)) if len(np.unique(y)) == 2 else None
    return result
