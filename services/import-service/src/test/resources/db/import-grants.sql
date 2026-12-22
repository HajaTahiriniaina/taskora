-- Droits EXACTS du compte MariaDB `import` (backend-hexagonal.md I-ADR-2, cadrage §4.2 sans la ligne `card`).
-- SOURCE UNIQUE (SC-IMPORT-033) : ImportDbPrivilegesIT applique ce fichier tel quel ; le job import-compat de Manuel
-- compare `SHOW GRANTS FOR 'import'@'%'` (normalisé : sans USAGE ni IDENTIFIED BY) à ces lignes après rejeu de
-- docker/mariadb/initdb.d/10-taskora-init.sh avec IMPORT_DB_PASSWORD. Une instruction par ligne, terminée par « ; ».
-- Le compte et le schéma `import` sont créés avant (CREATE DATABASE `import`, CREATE USER) ; rien d'autre n'est accordé.
GRANT SELECT, DELETE ON `taskora`.`trello_import_file` TO `import`@`%`;
GRANT UPDATE (`status`, `error`, `attachment_id`) ON `taskora`.`trello_import_file` TO `import`@`%`;
GRANT SELECT (`id`, `deleted_at`) ON `taskora`.`board` TO `import`@`%`;
GRANT SELECT (`board_id`, `user_id`, `role`) ON `taskora`.`board_member` TO `import`@`%`;
GRANT SELECT (`id`, `name`, `email`) ON `taskora`.`user` TO `import`@`%`;
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES ON `import`.* TO `import`@`%`;
