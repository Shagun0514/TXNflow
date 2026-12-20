-- Safe, repeatable extension for databases initialized before the Phase 3 transaction engine.
-- Captures current balances as an opening snapshot; it does not mutate accounts or add ledger entries.
CREATE TABLE IF NOT EXISTS schema_migrations (
  version VARCHAR(32) NOT NULL,
  description VARCHAR(255) NOT NULL,
  applied_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (version)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS account_opening_balances (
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

CREATE TABLE IF NOT EXISTS balance_adjustments (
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
  CONSTRAINT ck_adjustment_currency CHECK (currency REGEXP '^[A-Z]{3}$'),
  KEY ix_adjustments_account_created (account_id, created_at, adjustment_id)
) ENGINE=InnoDB;

INSERT INTO account_opening_balances (account_id, opening_balance, currency, source)
SELECT a.account_id, a.balance, a.currency, 'SEED_IMPORT'
FROM accounts a
WHERE NOT EXISTS (
  SELECT 1 FROM account_opening_balances ob WHERE ob.account_id = a.account_id
);

INSERT IGNORE INTO schema_migrations (version, description)
VALUES ('V002', 'Opening balance snapshots and balance adjustments');
