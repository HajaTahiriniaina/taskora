-- Tous les jetons émis par une session, pour reconnaître un jeton remplacé ou annulé (lot 2).
CREATE TABLE refresh_token (
  token_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'SHA-256 du jeton',
  session_id BIGINT   NOT NULL,
  PRIMARY KEY (token_hash),
  INDEX ix_refresh_token_session (session_id),
  CONSTRAINT fk_refresh_token_session FOREIGN KEY (session_id) REFERENCES refresh_session (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
