-- Add stable actor references for new operator actions; historical rows stay NULL and unchanged.
CREATE TABLE IF NOT EXISTS schema_migrations (
  version VARCHAR(32) NOT NULL,
  description VARCHAR(255) NOT NULL,
  applied_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (version)
) ENGINE=InnoDB;

ALTER TABLE audit_logs
  ADD COLUMN actor_user_id BIGINT UNSIGNED NULL,
  ADD CONSTRAINT fk_audit_actor_user FOREIGN KEY (actor_user_id) REFERENCES users(user_id),
  ADD KEY ix_audit_actor_user (actor_user_id);

ALTER TABLE balance_adjustments
  ADD COLUMN actor_user_id BIGINT UNSIGNED NULL,
  ADD CONSTRAINT fk_adjustment_actor_user FOREIGN KEY (actor_user_id) REFERENCES users(user_id),
  ADD KEY ix_adjustment_actor_user (actor_user_id);

ALTER TABLE risk_review_history
  ADD COLUMN actor_user_id BIGINT UNSIGNED NULL,
  ADD CONSTRAINT fk_risk_review_actor_user FOREIGN KEY (actor_user_id) REFERENCES users(user_id),
  ADD KEY ix_risk_review_actor_user (actor_user_id);

INSERT IGNORE INTO schema_migrations (version, description)
VALUES ('V006', 'Stable actor references for operator actions');
