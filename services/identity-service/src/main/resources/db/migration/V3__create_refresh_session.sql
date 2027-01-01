-- Sessions longues de l'application mobile (lot 2). Une table par migration : MariaDB valide chaque
-- CREATE aussitôt, une migration interrompue entre deux tables ne se rejouerait pas.
CREATE TABLE refresh_session (
  id                   BIGINT      NOT NULL AUTO_INCREMENT,
  user_id              INT         NOT NULL,
  password_fingerprint CHAR(64)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'SHA-256 de user_account.password_hash à la connexion',
  current_token        CHAR(64)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'SHA-256 du jeton valable',
  previous_token       CHAR(64)    CHARACTER SET ascii COLLATE ascii_bin NULL     COMMENT 'SHA-256 du jeton remplacé, admis tant que le jeton valable n''a pas servi',
  started_at           DATETIME(6) NOT NULL COMMENT 'UTC, connexion',
  ends_at              DATETIME(6) NOT NULL COMMENT 'UTC, échéance, ou révocation si elle est plus tôt',
  revoked_at           DATETIME(6) NULL     COMMENT 'UTC',
  PRIMARY KEY (id),
  INDEX ix_refresh_session_user (user_id),
  INDEX ix_refresh_session_end (ends_at),
  CONSTRAINT fk_refresh_session_user FOREIGN KEY (user_id) REFERENCES user_account (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
