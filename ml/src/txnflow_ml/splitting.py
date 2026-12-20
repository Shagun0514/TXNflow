"""Account-grouped reproducible data partitions."""

import numpy as np
import pandas as pd
from sklearn.model_selection import GroupShuffleSplit

from txnflow_ml.features import GROUP_COLUMN, SPLIT_COLUMN


def grouped_split(frame: pd.DataFrame, config: dict) -> pd.DataFrame:
    """Assign each account wholly to train, validation, or test."""
    ratios = config["split"]
    train_ratio = float(ratios["train_fraction"])
    validation_ratio = float(ratios["validation_fraction"])
    test_ratio = float(ratios["test_fraction"])
    if not np.isclose(train_ratio + validation_ratio + test_ratio, 1.0):
        raise ValueError("Train, validation, and test ratios must sum to 1")

    groups = frame[GROUP_COLUMN].to_numpy()
    indices = np.arange(len(frame))
    first = GroupShuffleSplit(n_splits=1, test_size=test_ratio, random_state=int(config["seed"]))
    trainval_idx, test_idx = next(first.split(indices, groups=groups))
    val_share = validation_ratio / (train_ratio + validation_ratio)
    second = GroupShuffleSplit(n_splits=1, test_size=val_share,
                               random_state=int(config["seed"]) + 1)
    train_rel, val_rel = next(second.split(trainval_idx, groups=groups[trainval_idx]))
    result = frame.copy()
    assignments = np.empty(len(frame), dtype=object)
    assignments[trainval_idx[train_rel]] = "train"
    assignments[trainval_idx[val_rel]] = "validation"
    assignments[test_idx] = "test"
    result[SPLIT_COLUMN] = assignments

    # Explicit invariant protects against accidental row-wise split refactors.
    group_counts = result.groupby(GROUP_COLUMN, observed=True)[SPLIT_COLUMN].nunique()
    if not group_counts.eq(1).all():
        raise AssertionError("An account appears in more than one partition")
    return result
