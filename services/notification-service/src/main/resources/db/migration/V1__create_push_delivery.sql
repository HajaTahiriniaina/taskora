-- File d'envoi Web Push (N-ADR-6), créée dès T0 pour figer le schéma notification ; écrite à partir de T3.
-- Aucune clé étrangère vers taskora ; ni endpoint ni clé dans payload et last_error.
CREATE TABLE push_delivery (
  id              BIGINT       NOT NULL AUTO_INCREMENT,
  delivery_id     CHAR(36)     NOT NULL,
  user_id         INT          NOT NULL,
  subscription_id INT          NULL COMMENT 'nouvel essai ciblé sur un appareil',
  payload         JSON         NOT NULL COMMENT 'octets exacts à chiffrer',
  status          VARCHAR(16)  NOT NULL COMMENT 'PENDING, DONE, FAILED',
  attempts        INT          NOT NULL DEFAULT 0,
  available_at    DATETIME(6)  NOT NULL COMMENT 'UTC',
  created_at      DATETIME(6)  NOT NULL COMMENT 'UTC',
  expires_at      DATETIME(6)  NOT NULL COMMENT 'UTC',
  last_error      VARCHAR(255) NULL COMMENT 'code et hôte seulement',
  PRIMARY KEY (id),
  UNIQUE KEY uniq_push_delivery_delivery_id (delivery_id),
  KEY idx_push_delivery_due (status, available_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
