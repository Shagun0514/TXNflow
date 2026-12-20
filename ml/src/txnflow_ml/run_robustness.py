"""CLI for the Phase 5A.1 synthetic generalization and robustness audit."""

import argparse
import json
from pathlib import Path

from txnflow_ml.robustness import run_robustness_audit


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path("."),
                        help="ML project root containing reports/, data/, and artifacts/")
    parser.add_argument("--config", type=Path, default=Path("config/robustness-audit.json"))
    args = parser.parse_args()
    report = run_robustness_audit(args.root, args.config)
    print(json.dumps({
        "domain_shift": report["domain_shift_challenge"]["metrics"],
        "benign_unusual": report["benign_unusual_sensitivity"]["unusual_subset_metrics"],
        "ablations": report["retrained_feature_ablations"],
    }, indent=2))


if __name__ == "__main__":
    main()
