-- U14-T3 (N3) : migration sonde, jamais livrée. Ajoutée par
-- --spring.flyway.locations=classpath:db/migration,classpath:db/pending-probe pour prouver que
-- verify et outbox-drain valident le schéma board sans le migrer.
CREATE TABLE pending_probe (
  id INT NOT NULL,
  PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
