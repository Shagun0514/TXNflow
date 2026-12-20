# TxnFlow architecture

## Scope
TxnFlow is an educational simulator for fictional balances. It does not connect to payment rails, hold real funds, or claim financial certification. MySQL, the Spring financial engine, and an isolated Python risk scorer are implemented; the React frontend remains a later milestone.

## Components
```mermaid
flowchart LR
  UI[React + TypeScript dashboard] -->|REST| API[Spring Boot API]
  API -->|JdbcTemplate / short SQL transactions| DB[(MySQL 8 InnoDB)]
  API -->|risk request outside DB transaction| ML[FastAPI risk service]
  ML --> ART[Validated model artifacts]
  API --> DB
```
Spring owns idempotency, risk lifecycle persistence, financial decisions, and all writes. FastAPI only evaluates a versioned feature vector and returns a risk assessment; it has no DB connection or financial write path. MySQL is the durable source of truth. Compose keeps the existing `mysql_data` volume and 3307 host mapping and adds the risk and backend services.

## Transfer protocol
Spring validates request and INR/distinct-account rules; claims a globally unique idempotency key with a canonical SHA-256 request hash; creates PENDING; takes a repeatable-read read-only feature snapshot; and calls the risk service outside all database transactions and account locks. LOW/MEDIUM outcomes enter the existing short InnoDB financial transaction. It locks both accounts ascending, rechecks state/currency/balance, marks PROCESSING, updates both balances, writes equal debit/credit entries and audit, then marks SUCCESS and idempotency COMPLETED. All financial writes commit or roll back together. Risk status and score persist separately from financial status.

The idempotency claim and pending transaction are durable before financial processing. Duplicate requests compare request hashes and return the existing operation; mismatches conflict. Rejections after claim have explicit FAILED/ROLLED_BACK lifecycle and audit records.

## Risk lifecycle policy
Financial and risk state are independent. Defaults: LOW below 0.55 and MEDIUM from 0.55 to below 0.90 are eligible; HIGH at or above 0.90 is held as PENDING_REVIEW; UNAVAILABLE is held for same-key retry. These configurable thresholds are simulator policy, not universal criteria. The score is uncalibrated and synthetic; high score is not proof of fraud. A missing/unusable model yields unavailable safely. A human review UI/approval endpoint and automatic retry worker remain unimplemented.

## Data and money
Money uses DECIMAL(19,4) in MySQL and BigDecimal in Java; no binary floating point. Each account has one currency, and a transfer must match both. A cached account balance is maintained atomically with an append-only debit/credit ledger. Ledger pair balance is a cross-row invariant and cannot be guaranteed by an ordinary CHECK constraint; service atomicity and reconciliation queries/tests enforce it. Timestamps are UTC TIMESTAMP(6); app connections must set UTC.

## Assumptions and decisions
- Simulator identity is currently unauthenticated; idempotency key is globally unique. Add principal scoping when authentication exists.
- Opening seed balances are snapshots, not fabricated transfer postings. Deposits/withdrawals are recorded as external adjustments with audit events, separate from the double-entry transfer ledger.
- Same-account and cross-currency transfers are rejected.
- Transaction failure before financial commit must not leave partial balance or ledger writes. Risk/unavailable lifecycle is persisted separately.
- SQL CHECK requires MySQL 8.0.16+; Compose targets MySQL 8.4.
- Four decimal places are simulator precision; currency-specific minor-unit handling is a future decision.
- Schema changes after initial setup use additive, versioned SQL migrations; existing data volumes are preserved.

## Implemented state
Implemented now: verified MySQL schema and opening snapshots, Spring JDBC API foundation, transfer/idempotency flow, operator adjustments, MySQL concurrency tests, offline synthetic ML pipeline and robustness audit, versioned FastAPI scoring API, fail-closed Spring integration, and service Compose definitions. Pending: human-review UI/approval, React dashboard, and full Docker image/stack validation on a running Docker engine.
