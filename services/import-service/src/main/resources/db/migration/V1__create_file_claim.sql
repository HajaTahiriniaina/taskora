-- Prise atomique d'un fichier en cours de copie (EI1, I-ADR-1 point 3). Schéma `import` seulement.
CREATE TABLE file_claim (
  file_id INT NOT NULL,
  claimed_until DATETIME(3) NOT NULL,
  owner CHAR(36) NOT NULL,
  PRIMARY KEY (file_id)
);
