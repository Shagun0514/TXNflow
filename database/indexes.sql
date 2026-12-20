-- Query indexes beyond primary/unique/foreign-key support.
CREATE INDEX ix_transactions_sender_created ON transactions(sender_account_id, created_at, transaction_id);
CREATE INDEX ix_transactions_receiver_created ON transactions(receiver_account_id, created_at, transaction_id);
CREATE INDEX ix_transactions_financial_created ON transactions(financial_status, created_at, transaction_id);
CREATE INDEX ix_transactions_risk_created ON transactions(risk_status, created_at, transaction_id);
CREATE INDEX ix_ledger_account_created ON ledger_entries(account_id, created_at, entry_id);
CREATE INDEX ix_audit_transaction_created ON audit_logs(transaction_id, created_at, audit_id);
CREATE INDEX ix_adjustments_account_created ON balance_adjustments(account_id, created_at, adjustment_id);
