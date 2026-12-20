"""Reproducible account-history generator with explicitly injected scenarios."""

from __future__ import annotations

from datetime import datetime, timedelta, timezone
from math import log, log1p, pi, sin, cos

import numpy as np
import pandas as pd

from txnflow_ml.features import FEATURE_COLUMNS

PATTERNS = ("credential_takeover", "velocity_burst", "beneficiary_mule", "retry_abuse")
LABEL_COLUMN = "fraud_label"


def generate_dataset(config: dict) -> pd.DataFrame:
    """Generate row-wise transactions while deriving each feature from prior events only."""
    seed = int(config["seed"])
    options = config["dataset"]
    rng = np.random.default_rng(seed)
    as_of = datetime.fromisoformat(options["as_of_utc"].replace("Z", "+00:00"))
    if as_of.tzinfo is None:
        raise ValueError("as_of_utc must include a timezone")

    rows: list[dict] = []
    n_accounts = int(options["account_count"])
    n_transactions = int(options["transactions_per_account"])
    if n_accounts < 20 or n_transactions < 20:
        raise ValueError("Generate at least 20 accounts with 20 transactions each")

    for account_number in range(n_accounts):
        account_id = f"acct-{account_number:06d}"
        typical_amount = float(np.exp(rng.uniform(log(options["typical_amount_min_inr"]),
                                                  log(options["typical_amount_max_inr"]))))
        account_created = as_of - timedelta(days=int(rng.integers(60, 3001)))
        events = _normal_history(account_number, typical_amount, as_of,
                                 n_transactions, options, rng)
        if rng.random() < float(options["suspicious_account_fraction"]):
            scenario_specs = options.get("scenario_specs")
            if scenario_specs:
                weights = np.asarray([float(spec.get("weight", 1.0)) for spec in scenario_specs])
                weights /= weights.sum()
                scenario = scenario_specs[int(rng.choice(len(scenario_specs), p=weights))]
                _inject_configured_scenario(scenario["name"], scenario["profile"],
                                            events, typical_amount, account_number, rng)
            else:
                pattern = PATTERNS[int(rng.integers(0, len(PATTERNS)))]
                _inject_pattern(pattern, events, typical_amount, account_number, rng)

        # Only prior event facts are used here. Current outcome and scenario labels are appended
        # to the audit dataset after decision-time features have been computed.
        history: list[dict] = []
        known_beneficiaries: set[str] = set()
        known_devices: set[str] = set()
        for index, event in enumerate(events):
            event_time = event["event_time"]
            prior_1h = [h for h in history if timedelta(0) <= event_time - h["event_time"] <= timedelta(hours=1)]
            prior_24h = [h for h in history if timedelta(0) <= event_time - h["event_time"] <= timedelta(hours=24)]
            prior_successes = [h["amount"] for h in history if h["outcome"] == "SUCCESS"][-30:]
            if prior_successes:
                log_amounts = np.log(np.asarray(prior_successes, dtype=float))
                median_log = float(np.median(log_amounts))
                mad = float(np.median(np.abs(log_amounts - median_log)))
                history_median = float(np.exp(median_log))
                robust_z = float(np.clip((log(event["amount"]) - median_log) / max(1.4826 * mad, 0.35), -10, 10))
                amount_ratio = float(event["amount"] / max(history_median, 1.0))
            else:
                robust_z = 0.0
                amount_ratio = 1.0

            previous_event = history[-1] if history else None
            minutes_since = ((event_time - previous_event["event_time"]).total_seconds() / 60.0
                             if previous_event else 0.0)
            current_beneficiary = event["beneficiary_token"]
            prior_beneficiary_count = sum(h["beneficiary_token"] == current_beneficiary for h in prior_24h)
            hour = event_time.hour + event_time.minute / 60.0
            features = {
                "log_amount_inr": log1p(event["amount"]),
                "amount_to_history_median": amount_ratio,
                "amount_robust_zscore": robust_z,
                "transactions_last_1h": len(prior_1h),
                "transactions_last_24h": len(prior_24h),
                "beneficiary_transactions_last_24h": prior_beneficiary_count,
                "distinct_beneficiaries_last_24h": len({h["beneficiary_token"] for h in prior_24h}),
                "failed_attempts_last_24h": sum(h["outcome"] == "FAILED" for h in prior_24h),
                "minutes_since_previous_transaction": min(minutes_since, 10080.0),
                "account_age_days": max((event_time - account_created).total_seconds() / 86400.0, 0.0),
                "hour_sin": sin(2 * pi * hour / 24.0),
                "hour_cos": cos(2 * pi * hour / 24.0),
                "is_night": int(hour < 5 or hour >= 23),
                "is_weekend": int(event_time.weekday() >= 5),
                "beneficiary_is_new": int(current_beneficiary not in known_beneficiaries),
                "device_is_new": int(event["device_token"] not in known_devices),
            }
            assert list(features) == FEATURE_COLUMNS
            rows.append({
                **features,
                "account_id": account_id,
                "transaction_time_utc": event_time.isoformat(),
                "account_created_at_utc": account_created.isoformat(),
                "beneficiary_token": current_beneficiary,
                "device_token": event["device_token"],
                "event_outcome": event["outcome"],
                LABEL_COLUMN: int(event["fraud_label"]),
                "scenario_family": event["scenario_family"],
                "transaction_sequence": index,
            })
            history.append(event)
            known_beneficiaries.add(current_beneficiary)
            known_devices.add(event["device_token"])

    frame = pd.DataFrame(rows)
    return frame.sort_values(["account_id", "transaction_sequence"], kind="stable").reset_index(drop=True)


def _normal_history(account_number: int, typical: float, as_of: datetime,
                    count: int, options: dict, rng: np.random.Generator) -> list[dict]:
    start = as_of - timedelta(days=count * 1.5 + int(rng.integers(10, 70)))
    times = [start]
    for _ in range(1, count):
        gap_hours = rng.uniform(options["normal_interval_hours_min"], options["normal_interval_hours_max"])
        times.append(times[-1] + timedelta(hours=float(gap_hours)))
    # Keep the generated history within the declared as-of window.
    shift = max(times[-1] - as_of, timedelta(0))
    times = [timestamp - shift for timestamp in times]

    beneficiaries: list[str] = []
    devices = [f"device-{account_number}-0"]
    events = []
    for index, timestamp in enumerate(times):
        if not beneficiaries or rng.random() < options["normal_new_beneficiary_probability"]:
            beneficiary = f"beneficiary-{account_number}-{len(beneficiaries)}"
            beneficiaries.append(beneficiary)
        else:
            beneficiary = beneficiaries[int(rng.integers(0, len(beneficiaries)))]
        if rng.random() < options["normal_new_device_probability"]:
            devices.append(f"device-{account_number}-{len(devices)}")
        device = devices[int(rng.integers(0, len(devices)))]

        amount = float(rng.lognormal(log(typical), options["normal_amount_log_sigma"]))
        if rng.random() < options["normal_large_amount_spike_probability"]:
            amount *= float(rng.uniform(2.0, 4.0))  # A rare amount spike remains normal by itself.
        events.append({
            "event_time": timestamp,
            "amount": max(amount, 1.0),
            "beneficiary_token": beneficiary,
            "device_token": device,
            "outcome": "FAILED" if rng.random() < options["normal_failed_attempt_probability"] else "SUCCESS",
            "fraud_label": 0,
            "scenario_family": "normal",
        })
    return events


def _inject_pattern(pattern: str, events: list[dict], typical: float, account_number: int,
                    rng: np.random.Generator) -> None:
    start = int(rng.integers(8, len(events) - 5))
    size = {"credential_takeover": 2, "velocity_burst": 5,
            "beneficiary_mule": 3, "retry_abuse": 4}[pattern]
    _compress_episode_times(events, start, size, rng, night=pattern == "credential_takeover")
    episode = events[start:start + size]
    known_beneficiary = f"beneficiary-{account_number}-suspicious-{start}"
    known_device = events[start - 1]["device_token"]
    for offset, event in enumerate(episode):
        event["scenario_family"] = pattern
        event["fraud_label"] = 1
        if pattern == "credential_takeover":
            event["amount"] = typical * float(rng.uniform(3.2, 5.0))
            event["beneficiary_token"] = f"{known_beneficiary}-{offset}"
            event["device_token"] = f"device-{account_number}-new-takeover"
        elif pattern == "velocity_burst":
            event["amount"] = typical * float(rng.uniform(0.65, 1.5))
            event["beneficiary_token"] = f"{known_beneficiary}-{offset}"
            event["device_token"] = known_device
        elif pattern == "beneficiary_mule":
            event["amount"] = typical * float(rng.uniform(0.75, 1.35))
            event["beneficiary_token"] = known_beneficiary
            event["device_token"] = known_device
        else:  # failed retries followed by a successful payment to a previously unseen beneficiary
            event["amount"] = typical * float(rng.uniform(0.8, 1.4))
            event["beneficiary_token"] = known_beneficiary
            event["device_token"] = known_device
            event["outcome"] = "FAILED" if offset < size - 1 else "SUCCESS"


def _inject_configured_scenario(name: str, profile: dict, events: list[dict], typical: float,
                                account_number: int, rng: np.random.Generator) -> None:
    """Inject a parameterized challenge episode without changing the historical baseline path."""
    size = int(profile["size"])
    if not 1 <= size <= len(events) - 9:
        raise ValueError("Scenario episode size must fit inside the generated account history")
    start = int(rng.integers(8, len(events) - size))
    _compress_episode_times(events, start, size, rng,
                            night=bool(profile.get("night", False)),
                            interval_minutes=int(profile.get("interval_minutes", 2)))

    previous_beneficiary = events[start - 1]["beneficiary_token"]
    beneficiary_mode = profile.get("beneficiary_mode", "shared_new")
    device_mode = profile.get("device_mode", "existing")
    new_beneficiary = f"beneficiary-{account_number}-challenge-{start}"
    new_device = f"device-{account_number}-challenge-{start}"
    amount_min, amount_max = (float(value) for value in profile["amount_multiplier_range"])
    failure_prefix = int(profile.get("failure_prefix", 0))

    for offset, event in enumerate(events[start:start + size]):
        event["scenario_family"] = name
        event["fraud_label"] = 1
        event["amount"] = typical * float(rng.uniform(amount_min, amount_max))
        if beneficiary_mode == "shared_new":
            event["beneficiary_token"] = new_beneficiary
        elif beneficiary_mode == "per_event_new":
            event["beneficiary_token"] = f"{new_beneficiary}-{offset}"
        elif beneficiary_mode == "existing":
            event["beneficiary_token"] = previous_beneficiary
        else:
            raise ValueError(f"Unsupported beneficiary_mode for challenge: {beneficiary_mode}")
        if device_mode == "new":
            event["device_token"] = new_device
        elif device_mode == "existing":
            event["device_token"] = events[start - 1]["device_token"]
        else:
            raise ValueError(f"Unsupported device_mode for challenge: {device_mode}")
        event["outcome"] = "FAILED" if offset < failure_prefix else "SUCCESS"


def _compress_episode_times(events: list[dict], start: int, size: int,
                            rng: np.random.Generator, night: bool,
                            interval_minutes: int = 2) -> None:
    previous = events[start - 1]["event_time"]
    if night:
        anchor = (previous + timedelta(days=1)).replace(hour=2, minute=0, second=0, microsecond=0)
    else:
        anchor = previous + timedelta(hours=1)
    end = start + size - 1
    for offset in range(size):
        events[start + offset]["event_time"] = anchor + timedelta(minutes=interval_minutes * offset)
    # Rebuild the tail from the final event to preserve strict chronological order.
    for index in range(end + 1, len(events)):
        hours = float(rng.uniform(18, 54))
        events[index]["event_time"] = events[index - 1]["event_time"] + timedelta(hours=hours)
