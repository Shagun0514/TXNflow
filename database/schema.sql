-- TxnFlow educational simulator schema. MySQL 8.0.16+ (CHECK constraints enforced).
-- All monetary values are exact decimal amounts. Timestamps are stored as UTC.
CREATE TABLE users (
  user_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  name VARCHAR(120) NOT NULL,
  email VARCHAR(254) NOT NULL,
  created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (user_id),
  CONSTRAINT uq_users_email UNIQUE (email)
) ENGINE=InnoDB;

CREATE TABLE accounts (
  account_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  user_id BIGINT UNSIGNED NOT NULL,
  balance DECIMAL(19,4) NOT NULL DEFAULT 0.0000,
  currency CHAR(3) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  status VARCHAR(12) NOT NULL DEFAULT 'ACTIVE',
  version BIGINT UNSIGNED NOT NULL DEFAULT 0,
  created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (account_id),
  CONSTRAINT fk_accounts_user FOREIGN KEY (user_id) REFERENCES users(user_id),
  CONSTRAINT ck_accounts_balance CHECK (balance >= 0),
  CONSTRAINT ck_accounts_currency CHECK (currency REGEXP '^[A-Z]{3}$'),
  CONSTRAINT ck_accounts_status CHECK (status IN ('ACTIVE','FROZEN','CLOSED')),
  KEY ix_accounts_user (user_id)
) ENGINE=InnoDB;

-- Immutable baseline anchor: opening state is not a fabricated transfer/journal entry.
CREATE TABLE account_opening_balances (
  account_id BIGINT UNSIGNED NOT NULL,
  opening_balance DECIMAL(19,4) NOT NULL,
  currency CHAR(3) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  source VARCHAR(32) NOT NULL,
  recorded_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (account_id),
  CONSTRAINT fk_opening_balance_account FOREIGN KEY (account_id) REFERENCES accounts(account_id),
  CONSTRAINT ck_opening_balance_nonnegative CHECK (opening_balance >= 0),
  CONSTRAINT ck_opening_balance_source CHECK (source IN ('SEED_IMPORT','ACCOUNT_CREATED'))
) ENGINE=InnoDB;

CREATE TABLE transactions (
  transaction_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  sender_account_id BIGINT UNSIGNED NOT NULL,
  receiver_account_id BIGINT UNSIGNED NOT NULL,
  amount DECIMAL(19,4) NOT NULL,
  currency CHAR(3) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  device_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
  financial_status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
  risk_status VARCHAR(16) NOT NULL DEFAULT 'NOT_ASSESSED',
  risk_score DECIMAL(8,7) NULL,
  risk_level VARCHAR(8) NULL,
  risk_reason JSON NULL,
  created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (transaction_id),
  CONSTRAINT fk_transactions_sender FOREIGN KEY (sender_account_id) REFERENCES accounts(account_id),
  CONSTRAINT fk_transactions_receiver FOREIGN KEY (receiver_account_id) REFERENCES accounts(account_id),
  CONSTRAINT ck_transactions_amount CHECK (amount > 0),
  CONSTRAINT ck_transactions_distinct_accounts CHECK (sender_account_id <> receiver_account_id),
  CONSTRAINT ck_transactions_currency CHECK (currency REGEXP '^[A-Z]{3}$'),
  CONSTRAINT ck_transactions_financial_status CHECK (financial_status IN ('PENDING','PROCESSING','SUCCESS','FAILED','ROLLED_BACK')),
  CONSTRAINT ck_transactions_risk_status CHECK (risk_status IN ('NOT_ASSESSED','ASSESSING','ASSESSED','UNAVAILABLE','PENDING_REVIEW')),
  CONSTRAINT ck_transactions_risk_score CHECK (risk_score IS NULL OR (risk_score >= 0 AND risk_score <= 1)),
  CONSTRAINT ck_transactions_risk_level CHECK (risk_level IS NULL OR risk_level IN ('LOW','MEDIUM','HIGH'))
) ENGINE=InnoDB;

CREATE TABLE ledger_entries (
  entry_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  transaction_id BIGINT UNSIGNED NOT NULL,
  account_id BIGINT UNSIGNED NOT NULL,
  entry_type VARCHAR(6) NOT NULL,
  amount DECIMAL(19,4) NOT NULL,
  currency CHAR(3) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (entry_id),
  CONSTRAINT fk_ledger_transaction FOREIGN KEY (transaction_id) REFERENCES transactions(transaction_id),
  CONSTRAINT fk_ledger_account FOREIGN KEY (account_id) REFERENCES accounts(account_id),
  CONSTRAINT ck_ledger_type CHECK (entry_type IN ('DEBIT','CREDIT')),
  CONSTRAINT ck_ledger_amount CHECK (amount > 0),
  CONSTRAINT uq_ledger_transaction_type UNIQUE (transaction_id, entry_type)
) ENGINE=InnoDB;

-- Deposit/withdrawal changes are explicit external adjustments, not one-sided transfer ledger postings.
CREATE TABLE balance_adjustments (
  adjustment_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  account_id BIGINT UNSIGNED NOT NULL,
  adjustment_type VARCHAR(12) NOT NULL,
  amount DECIMAL(19,4) NOT NULL,
  currency CHAR(3) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  actor VARCHAR(64) NOT NULL,
  created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (adjustment_id),
  CONSTRAINT fk_adjustment_account FOREIGN KEY (account_id) REFERENCES accounts(account_id),
  CONSTRAINT ck_adjustment_type CHECK (adjustment_type IN ('DEPOSIT','WITHDRAWAL')),
  CONSTRAINT ck_adjustment_amount CHECK (amount > 0),
  CONSTRAINT ck_adjustment_currency CHECK (currency REGEXP '^[A-Z]{3}$')
) ENGINE=InnoDB;

CREATE TABLE audit_logs (
  audit_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  transaction_id BIGINT UNSIGNED NULL,
  event_type VARCHAR(64) NOT NULL,
  description JSON NOT NULL,
  created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (audit_id),
  CONSTRAINT fk_audit_transaction FOREIGN KEY (transaction_id) REFERENCES transactions(transaction_id)
) ENGINE=InnoDB;

CREATE TABLE idempotency_keys (
  idempotency_key VARCHAR(128) NOT NULL,
  transaction_id BIGINT UNSIGNED NULL,
  request_hash BINARY(32) NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
  created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (idempotency_key),
  CONSTRAINT fk_idempotency_transaction FOREIGN KEY (transaction_id) REFERENCES transactions(transaction_id),
  CONSTRAINT ck_idempotency_status CHECK (status IN ('PENDING','COMPLETED','REJECTED')),
  CONSTRAINT uq_idempotency_transaction UNIQUE (transaction_id)
) ENGINE=InnoDB;

-- The fresh schema already includes the V003 device_hash column. Record that
-- baseline so deployments can distinguish incorporated DDL from pending migrations.
CREATE TABLE schema_migrations (
  version VARCHAR(32) NOT NULL,
  description VARCHAR(255) NOT NULL,
  applied_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (version)
) ENGINE=InnoDB;

INSERT INTO schema_migrations (version, description) VALUES
  ('BASE_SCHEMA', 'TxnFlow base schema including V002 structures and V003 device_hash'),
  ('V003', 'device_hash column is included in the base schema');
