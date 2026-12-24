-- Reçus d'idempotence de l'import Trello (I-ADR-10 point 5) ; une ligne par import, sans purge en T1.
CREATE TABLE import_receipt (
  idempotency_key CHAR(36)    NOT NULL,
  command_sha256  CHAR(64)    NOT NULL,
  board_id        INT         NULL,
  card_links      INT         NULL,
  created_at      DATETIME(6) NOT NULL COMMENT 'UTC',
  PRIMARY KEY (idempotency_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
