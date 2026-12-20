-- Explicit OIDC identity mappings. Existing users and financial records are unchanged.
CREATE TABLE IF NOT EXISTS schema_migrations (
  version VARCHAR(32) NOT NULL,
  description VARCHAR(255) NOT NULL,
  applied_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (version)
) ENGINE=InnoDB;

CREATE TABLE user_identities (
  identity_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  user_id BIGINT UNSIGNED NOT NULL,
  issuer VARCHAR(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
  subject VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
  created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (identity_id),
  CONSTRAINT fk_user_identities_user FOREIGN KEY (user_id) REFERENCES users(user_id),
  CONSTRAINT uq_user_identities_issuer_subject UNIQUE (issuer, subject),
  CONSTRAINT ck_user_identities_issuer_nonempty CHECK (CHAR_LENGTH(issuer) > 0),
  CONSTRAINT ck_user_identities_subject_nonempty CHECK (CHAR_LENGTH(subject) > 0),
  KEY ix_user_identities_user (user_id)
) ENGINE=InnoDB;

INSERT IGNORE INTO schema_migrations (version, description)
VALUES ('V005', 'Explicit issuer and subject identity mappings');
