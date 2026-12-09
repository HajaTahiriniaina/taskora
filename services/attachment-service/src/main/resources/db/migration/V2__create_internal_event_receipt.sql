-- Idempotence de /internal/storage/release (attachment-migration.md §4.1) : reçu écrit après la
-- suppression réussie, comme Symfony.
CREATE TABLE internal_event_receipt (
  event_id    CHAR(36)    NOT NULL,
  type        VARCHAR(64) NOT NULL,
  received_at DATETIME(6) NOT NULL COMMENT 'UTC',
  PRIMARY KEY (event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
