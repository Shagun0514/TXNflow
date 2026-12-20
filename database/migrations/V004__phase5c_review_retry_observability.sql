-- Additive Phase 5C state. Existing transactions and account data are untouched.
CREATE TABLE IF NOT EXISTS schema_migrations (
  version VARCHAR(32) NOT NULL,
  description VARCHAR(255) NOT NULL,
  applied_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (version)
) ENGINE=InnoDB;

ALTER TABLE transactions
  ADD COLUMN risk_input_hash BINARY(32) NULL,
  ADD COLUMN risk_attempts TINYINT UNSIGNED NOT NULL DEFAULT 0,
  ADD COLUMN risk_retry_after TIMESTAMP(6) NULL,
  DROP CHECK ck_transactions_risk_status,
  ADD CONSTRAINT ck_transactions_risk_status CHECK
    (risk_status IN ('NOT_ASSESSED','ASSESSING','ASSESSED','UNAVAILABLE','PENDING_REVIEW','REVIEW_APPROVED','REVIEW_REJECTED','RETRY_EXHAUSTED'));

CREATE TABLE IF NOT EXISTS risk_review_history (
  review_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  transaction_id BIGINT UNSIGNED NOT NULL,
  reviewer VARCHAR(80) NOT NULL,
  decision VARCHAR(16) NOT NULL,
  note VARCHAR(500) NULL,
  created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (review_id),
  CONSTRAINT fk_risk_review_transaction FOREIGN KEY (transaction_id) REFERENCES transactions(transaction_id),
  CONSTRAINT ck_risk_review_decision CHECK (decision IN ('APPROVED','REJECTED')),
  KEY ix_risk_review_transaction (transaction_id, review_id)
) ENGINE=InnoDB;

CREATE INDEX ix_transactions_review_queue ON transactions (risk_status, financial_status, created_at);

CREATE TABLE IF NOT EXISTS risk_assessment_attempts (
  attempt_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  transaction_id BIGINT UNSIGNED NOT NULL,
  outcome VARCHAR(16) NOT NULL,
  latency_ms INT UNSIGNED NOT NULL,
  created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (attempt_id),
  CONSTRAINT fk_risk_attempt_transaction FOREIGN KEY (transaction_id) REFERENCES transactions(transaction_id),
  CONSTRAINT ck_risk_attempt_outcome CHECK (outcome IN ('SUCCESS','FAILURE')),
  KEY ix_risk_attempt_created (created_at)
) ENGINE=InnoDB;

INSERT IGNORE INTO schema_migrations (version, description)
VALUES ('V004', 'Risk retry claims, review history, and assessment attempts');
