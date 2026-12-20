# Database design

## Entity relationship diagram
```mermaid
erDiagram
  USERS ||--o{ ACCOUNTS : owns
  ACCOUNTS ||--|| ACCOUNT_OPENING_BALANCES : anchors
  ACCOUNTS ||--o{ TRANSACTIONS : sends
  ACCOUNTS ||--o{ TRANSACTIONS : receives
  TRANSACTIONS ||--o{ LEDGER_ENTRIES : posts
  ACCOUNTS ||--o{ LEDGER_ENTRIES : records
  ACCOUNTS ||--o{ BALANCE_ADJUSTMENTS : adjusts
  TRANSACTIONS ||--o{ AUDIT_LOGS : has
  TRANSACTIONS o|--o| IDEMPOTENCY_KEYS : initiated_by
```

## Tables and constraints
`users` holds unique email identities. `accounts` owns one currency balance, account state, and a version reserved for later optimistic-lock experiments. `account_opening_balances` anchors the balance at onboarding/import time without pretending it was a transfer. `transactions` records immutable transfer terms and independent financial/risk states. `ledger_entries` records positive debit/credit postings in the transaction currency. `balance_adjustments` records operator deposits/withdrawals as explicitly external balance changes, not one-sided transfer ledger postings. `audit_logs` stores structured JSON lifecycle detail without secrets. `idempotency_keys` persists request hash and operation state before financial processing.

The DDL is in [schema.sql](../database/schema.sql), indexes in [indexes.sql](../database/indexes.sql), and deterministic demo records in [seed.sql](../database/seed.sql). MySQL DECIMAL(19,4) maps to Java BigDecimal. Risk score is nullable until an assessment exists and constrained to [0,1]. Currency uses uppercase three-letter codes. Accounts cannot have negative balances; transfer amounts must be positive and source/destination must differ.

## Index rationale
- `(sender_account_id, created_at, transaction_id)` and equivalent receiver index serve account history and stable keyset pagination.
- `(financial_status, created_at, transaction_id)` supports operations queues; `(risk_status, created_at, transaction_id)` supports assessment/review queues.
- `(account_id, created_at, entry_id)` supports ledger history/reconciliation.
- `(transaction_id, created_at, audit_id)` supports transaction audit timeline.
- PK/unique indexes cover email, idempotency key, ledger pair uniqueness, and account/transaction lookup. Avoid a standalone status index because queue queries include time ordering.

## Important invariants
Two ledger entries per successful transfer (one DEBIT, one CREDIT), same amount/currency, must be written atomically with both balance changes. SQL's unique `(transaction_id, entry_type)` prevents duplicate sides but cannot enforce the two-row balance invariant. Reconciliation checks are required. A later schema revision may add explicit risk-attempt history if audit JSON is insufficient; avoid that extra table until query requirements justify it.

## Timestamp handling
TIMESTAMP(6) stores UTC instants; configure MySQL sessions and application JDBC connections to UTC, serialize API instants as ISO-8601 UTC. Avoid mixing local wall-clock values into persistence.

## Phase 1 live verification (2026-10-15)
Read-only inspection against the existing `txnflow` MySQL database confirmed: six tables; 2 users; 2 accounts; and zero transactions, ledger entries, audit logs, and idempotency keys. Alice Example owns active account 1 with INR 10,000.0000; Bob Example owns active account 2 with INR 2,500.0000. The initial transfer-only consistency baseline is INR 12,500.0000. Future transfer-only tests should compare against this starting total; deposits/withdrawals will require a different expected-total calculation.

Live metadata confirms CHECK constraints for nonnegative account balance, positive transaction/ledger amount, distinct transfer accounts, allowed statuses, currency format, and risk score/level range. Monetary columns are DECIMAL(19,4), risk score is nullable DECIMAL(8,7). Foreign keys use InnoDB NO ACTION (restrictive) behavior. `uq_ledger_transaction_type` allows at most one DEBIT and one CREDIT per transaction; it does not force both entries or validate account roles/currencies. Idempotency key is the primary key; unique nullable transaction_id allows one key per transaction while allowing many not-yet-linked claims. Email is unique.

At Phase 1, no schema changes were applied. The identified gaps were that seed balances had no corresponding opening ledger entries, account currency and ledger-account relationship are application-level invariants, the database cannot enforce balanced two-row postings, and idempotency keys are globally scoped because authentication/principal identity is not implemented.

## Phase 3 accounting baseline
The idempotent migration `database/migrations/V002__opening_balance_snapshots_and_adjustments.sql` captures current account balances into `account_opening_balances`; current snapshots are Alice INR 10,000.0000 and Bob INR 2,500.0000. It does not change account balances or add ledger rows. For each account the implemented reconciliation equation is:

`current balance = opening balance + transfer credits - transfer debits + deposits - withdrawals`

Transfers always post one equal debit and one equal credit. Deposits/withdrawals are separately classified external adjustments with their own audit events; no false claim is made that those adjustment rows are a balanced general ledger. Account creation records a zero opening anchor.

The migration was applied to the existing `txnflow` database without resetting its volume; no seeded user/account or balance was changed. The new adjustment and opening snapshot tables are part of fresh schema initialization as well.
