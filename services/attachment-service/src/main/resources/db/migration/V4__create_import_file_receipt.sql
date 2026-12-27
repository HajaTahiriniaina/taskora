-- Reçus de /internal/imports/files (I-ADR-15 point 2) : un envoi rejoué rend le résultat enregistré.
-- Sans clé étrangère : la pièce jointe peut être supprimée ensuite par un utilisateur.
CREATE TABLE import_file_receipt (
  file_id       INT          NOT NULL,
  board_id      INT          NOT NULL,
  card_id       INT          NOT NULL,
  trello_id     CHAR(24)     NOT NULL,
  attachment_id INT          NULL,
  storage_key   VARCHAR(255) NOT NULL,
  image         TINYINT      NOT NULL,
  created_at    DATETIME(6)  NOT NULL COMMENT 'UTC',
  PRIMARY KEY (file_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
