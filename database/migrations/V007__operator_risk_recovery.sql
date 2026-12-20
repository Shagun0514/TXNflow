-- Bounded operator-triggered risk recovery with claim fencing and actor history.
ALTER TABLE transactions
  ADD COLUMN risk_recovery_attempts TINYINT UNSIGNED NOT NULL DEFAULT 0,
  ADD COLUMN risk_claim_token BINARY(16) NULL,
  ADD COLUMN risk_claim_type VARCHAR(24) NULL,
  ADD COLUMN risk_claim_actor_user_id BIGINT UNSIGNED NULL,
  ADD CONSTRAINT ck_transactions_risk_recovery_attempts CHECK (risk_recovery_attempts <= 3),
  ADD CONSTRAINT ck_transactions_risk_claim_type CHECK
    (risk_claim_type IS NULL OR risk_claim_type IN ('INITIAL','SCHEDULED_RETRY','OPERATOR_RECOVERY')),
  ADD CONSTRAINT fk_transactions_risk_claim_actor FOREIGN KEY (risk_claim_actor_user_id) REFERENCES users(user_id),
  ADD KEY ix_transactions_stale_risk_claim (risk_status, risk_claim_type, updated_at);

ALTER TABLE risk_assessment_attempts
  ADD COLUMN attempt_type VARCHAR(24) NOT NULL DEFAULT 'AUTOMATIC',
  ADD COLUMN actor_user_id BIGINT UNSIGNED NULL,
  ADD CONSTRAINT ck_risk_attempt_type CHECK
    (attempt_type IN ('INITIAL','SCHEDULED_RETRY','OPERATOR_RECOVERY')),
  ADD CONSTRAINT fk_risk_attempt_actor_user FOREIGN KEY (actor_user_id) REFERENCES users(user_id),
  ADD KEY ix_risk_attempt_transaction_history (transaction_id, attempt_id),
  ADD KEY ix_risk_attempt_actor_user (actor_user_id);

INSERT IGNORE INTO schema_migrations (version, description)
VALUES ('V007', 'Bounded operator risk recovery and fenced assessment claims');
