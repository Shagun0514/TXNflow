-- Additive device novelty support for risk features. Existing transaction rows stay intact;
-- their device hash is NULL and is treated as unknown rather than as a known-new device.
CREATE TABLE IF NOT EXISTS schema_migrations (
  version VARCHAR(32) NOT NULL,
  description VARCHAR(255) NOT NULL,
  applied_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (version)
) ENGINE=InnoDB;

ALTER TABLE transactions
  ADD COLUMN device_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL AFTER currency;

INSERT IGNORE INTO schema_migrations (version, description)
VALUES ('V003', 'Nullable hashed device identifier for risk features');
