# Migrations du schéma `taskora`

La version 1 est `../initdb.d/05-taskora-schema.sql`, **figé** : ne plus le modifier. Tout changement du schéma est une migration Flyway de ce dossier, jouée par le service compose `db-schema`.

- **Nommage** : `V2__sujet.sql`, puis `V3__…`. Un fichier `.sql` mal nommé fait échouer Flyway.
- **Compatibilité avec la version précédente** : ajouter d'abord, supprimer à la version suivante. Les services d'avant continuent de tourner pendant la mise à jour, et doivent pouvoir être relancés sur le schéma migré.
- **Une migration publiée ne se modifie jamais** (Flyway compare les sommes de contrôle) : corriger par une migration suivante.
- **Une instruction DDL par migration**, de préférence : le DDL MariaDB n'est pas transactionnel, un échec au milieu laisse la base à moitié migrée.
- **Après un échec** : remettre la base en état (au besoin depuis la sauvegarde), corriger la migration non publiée, `docker compose build db-schema`, `docker compose run --rm --no-deps db-schema repair`, puis `docker compose run --rm --no-deps db-schema`.
- **Première vraie migration** : la jouer aussi sur les bases des IT des services, dont les copies `src/test/resources/schema/taskora-schema.sql` représentent la version 1.

Procédure de mise à jour d'une pile : [docs/ci/README.md](../../../docs/ci/README.md#schéma-taskora-db-schema-flyway).
