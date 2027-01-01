# Cohabitation et bascule de board-service (phase 3)

> **Historique** : document de migration. Depuis D-AMONTS-FIXES (30/12/2026), les clés d'adresse par tranche (`IDENTITY_UPSTREAM`, `BOARD_Tn_UPSTREAM`, `ATTACHMENT_Tn_UPSTREAM`, `NOTIFICATION_Tn_UPSTREAM`, `IMPORT_Tn_UPSTREAM`) n'existent plus : les commandes qui les citent ne sont plus à jouer.

Responsable : BackAli. Date : 27/11/2026. Branche : `feat/board-service`.
Décisions appliquées : U6-A, U7-a, U8-a, U9-a ; écarts E2, E8, E12, E22, E23, E25–E28, E31, E32 **corrigés**, E13, E24, E29, E30 **conservés** ([decisions.md](../specs/decisions.md)).
Spécification : [phase-3-board-service.md](../specs/phase-3-board-service.md) (§2–§7, §10). ADR : [backend-hexagonal.md](backend-hexagonal.md) §9, B-ADR-1 à B-ADR-12 et A9 révisée.
Modèle : [identity-migration.md](identity-migration.md). Différence majeure : **aucune copie de données** (tables partagées en place, U6-A), donc ni gel des écritures ni reprise ; la bascule est une commutation nginx par tranche (U9-a).
Ce document ne contient ni secret, ni valeur de `.env`, ni donnée personnelle.

## 1. Faits (étape 0)

### 1.1 Méthode
Contrainte de l'utilisateur : la base de travail `taskora` contient des données personnelles et sert à une démonstration client. **Elle n'a pas été interrogée.** Les faits ci-dessous viennent :
1. de la lecture du code Symfony (`backend/src`, `backend/config`, `backend/docker`) et des 12 migrations Doctrine ;
2. d'un conteneur PHP jetable lancé depuis l'image existante `taskora-compat-api` **sans réseau** (`--network none`, aucune variable d'environnement, aucune base) pour exécuter la conversion réelle de Doctrine DBAL (`datetime_immutable`) sous le fuseau PHP du conteneur ;
3. d'une base MariaDB jetable (`taskora-b2-db`, même image et même digest que compose, réseau Docker `--internal` dédié, mots de passe éphémères jamais affichés) où les **migrations Doctrine réelles** ont été appliquées par l'image Symfony, puis : variables du serveur, exécution à blanc de [board-facts.sql](board-facts.sql), contrôle des droits MariaDB minimaux sur des lignes synthétiques (`@exemple.test`). Conteneur et réseau supprimés ensuite (aucune ressource `taskora-b2` restante). Les stacks `taskora` et `taskora-e2e` n'ont pas été touchées.

### 1.2 Faits établis

| # | Fait | Source | Conséquence |
|---|---|---|---|
| FA1 | **E31 confirmé** : Doctrine écrit l'heure murale de l'objet reçu sans conversion (`2026-12-01T16:00:00.000Z` → `2026-12-01 16:00:00`) et relit dans le fuseau PHP `Europe/Paris` → `2026-12-01T16:00:00+01:00`, soit **−3 600 s** l'hiver et **−7 200 s** l'été (`2026-07-01T15:00:00.000Z` → `15:00:00+02:00`). Une valeur avec décalage (`17:00+01:00`) est conservée (Δ 0) | conteneur PHP jetable (2) | B-ADR-11 : board-service lit et écrit `card.due_date` en UTC |
| FA2 | Le front envoie toujours l'échéance en UTC (`new Date(value).toISOString()`, `card-modal.component.ts`) ; l'import Trello écrit `new \DateTimeImmutable($c['due'])` (chaîne ISO `Z` de Trello) | code | toutes les échéances écrites par l'application sont en **heure murale UTC** ; seul un client tiers envoyant un décalage écrirait l'heure de Paris (F9 le mesurera) |
| FA3 | Filtre `due=overdue/day/week/month` : `:now` = `new \DateTimeImmutable()` lié sans type explicite → formaté en heure de Paris, comparé à des valeurs UTC → filtres décalés de 1 à 2 h | code (`CardRepository` l. 249–263) | divergence voulue E31 dans les tests miroir des filtres (T2) |
| FA4 | Toutes les autres colonnes `DATETIME` sont écrites en heure murale **`Europe/Paris`** (`docker/php.ini` `date.timezone`), exposées en ATOM avec le décalage de Paris | code | R4 : board-service écrit et lit en `Europe/Paris` (horloge injectée) |
| FA5 | Serveur : MariaDB **11.8.9**, `sql_mode` = `STRICT_TRANS_TABLES,ERROR_FOR_DIVISION_BY_ZERO,NO_AUTO_CREATE_USER,NO_ENGINE_SUBSTITUTION` (défaut, non surchargé par compose ni par Doctrine), `time_zone` = `SYSTEM` (= `UTC`), isolation `REPEATABLE-READ`, `innodb_lock_wait_timeout` 50 s, détection d'interblocage active, tables de fuseaux chargées (498 noms) | base jetable (3) | B-ADR-1 : pas de surcharge du `sql_mode` ; contrôle au démarrage ; les colonnes `DATETIME` ne dépendent pas de `time_zone` (board-service n'utilise jamais `NOW()` SQL) |
| FA6 | Collations : toutes les tables et colonnes texte en `utf8mb4_unicode_ci` ; colonnes JSON (`activity.data`, `custom_field.options`, `custom_field_value.value`, `user.roles`) = `LONGTEXT utf8mb4_bin` avec `CHECK (json_valid)` | migrations + F10 à blanc | égalités de texte (e-mails, `q`) faites **en SQL** ; JSON comparé octet par octet (R5) |
| FA7 | Numérotation : `UPDATE board SET card_seq = LAST_INSERT_ID(card_seq + 1) WHERE id = ?` puis `SELECT LAST_INSERT_ID()` ; index unique `uniq_card_board_number (board_id, number)` → aucun doublon possible ; `app:seed-demo` fixe `card_seq` explicitement | code, migrations ; requête rejouée sous le compte restreint `board` | B-ADR-4 : même requête, dans la transaction |
| FA8 | Positions : **aucun index unique** sur `card(list_id, position)`, `board_list(board_id, position)`, `checklist_item`, `custom_field` (seul un index non unique `idx_card_list_position`) ; aucun verrou côté Symfony ; création de liste = `max(toutes les listes, archivées et corbeille comprises) + 1` ; restauration de liste = `max(listes ouvertes) + 1` ; checklist et champs = **nombre** d'éléments (E25) | code, migrations | doublons hérités **possibles** : à mesurer (F3–F5) ; tri `position, id` partout (R8) |
| FA9 | Ordres non déterministes chez Symfony : `Board::members` et `Board::labels` sans `OrderBy` (ordre de l'index choisi par MariaDB : constaté par `user_id` pour les membres, index unique `(board_id, user_id)` ; par `id` pour les étiquettes) ; listes par `position` seul ; accueil par `created_at DESC` seul ; corbeille par `deleted_at DESC` seul | entités, `BoardRepository` | R8 : membres par `user_id`, étiquettes par `id`, listes par `position, id`, accueil `created_at DESC, id ASC`, corbeille `deleted_at DESC, id ASC` (constatés par le miroir SC-BOARD-029, ordre de travail T0–T1 §13) |
| FA10 | **Droits minimaux vérifiés** : un compte `board` sans aucun droit sur `attachment` ni `notification` peut `DELETE FROM board` ; les cascades InnoDB suppriment cartes, listes, adhésions, pièces jointes et notifications. Un `INSERT` sur `board_member` (clé étrangère vers `user`) passe sans droit sur `user`. Un droit `SELECT (id, email, name, avatar_color, created_at)` **par colonne** sur `user` suffit et **refuse** `password` (erreur 1143). La recherche `email = 'B@EXEMPLE.TEST '` trouve `b@exemple.test` (collation : casse et espaces finaux ignorés) | base jetable (3) | R2 précisé (§3) ; la question « à confirmer » de la spec est close (un IT la garde) |
| FA11 | `PATCH /api/boards/{id}` répond `boardSummary` **sans compteurs** (`listCount: 0`, `cardCount: 0`) ; `description` : `""` et `"0"` → `null` (PHP « falsy ») en modification, stockée telle quelle à la création | code | reproduit (contrat, `x-compat`) |
| FA12 | `/api/trash/boards/{id}` et `/restore` n'ont **pas** de contrainte `\d+` ; non-membre d'un tableau dans la corbeille → 403 chez Symfony | code | E12 et E1 : 404 dans board-service et, avec U8-a, dans Symfony |
| FA13 | Notification `member_removed` émise **sans** tableau (titre push « Taskora », URL `/boards`) ; `Notifier` ignore l'acteur et les doublons ; `board_invite` de la consommation d'invitation a pour acteur l'inviteur (peut être nul → « Quelqu'un ») | code | reproduit par `/internal/notifications` (contrat Symfony) |
| FA14 | `CommentAttachments` interroge le stockage (`info(key)` : existence, type, taille) **pendant** la transaction du commentaire ; un objet introuvable est ignoré en silence | code | B-ADR-6 |
| FA15 | Accès : `BoardAccess::member()` → 404 `Tableau introuvable.` / 404 `Ce tableau est dans la corbeille.` (même pour un non-membre, fuite) / 403 non-membre ; `ApiController::find()` lève « dans la corbeille » **avant** le contrôle d'accès ; 37 appels d'accès et 31 appels `find()` dans 8 contrôleurs (dont pièces jointes et fichiers Trello, qui restent dans Symfony) | code | U8-a : périmètre précis de la modification Symfony (ordre de travail §5) |
| FA16 | Purge : boucle de `docker/entrypoint.sh` (5 min après le démarrage, puis toutes les 6 h) sans variable de désactivation | code | T5 : interrupteur `TRASH_PURGE_OWNER` relu à chaque passe et verrou nommé commun (§5.2, D-T5-1 = b, révision du 09/12/2026) ; `TRASH_PURGE_ENABLED` = autorisation locale |

### 1.3 Faits restant à mesurer (base de travail, lecture seule, agrégats)
- **Fichier** : [board-facts.sql](board-facts.sql) (F0–F13). Exécuté à blanc sur le schéma réel : toutes les requêtes passent.
- **Qui (décision U11)** : **Manuel seulement**, et **uniquement avec l'accord explicite de l'utilisateur donné au moment de la lancer** (un accord antérieur ou général ne suffit pas). Aucun autre agent ne l'exécute sur `taskora`.
- **Quand (U11)** : après la démonstration client ; une première fois **avant la répétition RB0 de T1** (§7), une seconde fois **avant la bascule de T2** (positions). Agrégats seulement, session en lecture seule.
- **Comment** : commande en tête du fichier (session `READ ONLY`, compte applicatif, mot de passe lu dans l'environnement du conteneur). Sortie : nombres et noms de colonnes uniquement.
- **Restitution** : recopier les nombres dans le tableau §1.4 (commit `docs(board): faits mesurés`), sans la sortie brute.

### 1.4 Résultats mesurés
Mesure 1 (avant RB0 de T1) et mesure 2 (avant T2) : par Manuel, sur accord explicite de l'utilisateur au moment de chaque exécution (U11). Date et accord consignés ici (date seulement, aucune donnée).
| Mesure | Date | Accord de l'utilisateur consigné |
|---|---|---|
| 1 — avant RB0 de T1 | 2026-12-01 | Oui : « Oui, lance-la » (exécution par le lead, session en lecture seule, 0,7 s, sortie brute supprimée) |
| 2 — avant T2 | 2026-12-07, **avant** la bascule de T1 (et non après sa surveillance, comme P7 le demande : voir [compte rendu du 07/12](../reviews/2026-12-07-bascule-identity-t1.md) §4, point D3) | Oui (accord explicite donné au moment de la lancer ; relevé transmis par le fil principal, agrégats seulement, sortie conservée hors dépôt) |

| Réf. | Mesure | Valeur | Attendu / décision liée |
|---|---|---|---|
| F0 | version, `sql_mode`, `time_zone` | 11.8.9 ; `sql_mode`, `time_zone` (`SYSTEM` = UTC), `utf8mb4_unicode_ci`, `REPEATABLE-READ`, 50 s : **identiques à FA5**<br>**Mesure 2** : **identique** (11.8.9, même `sql_mode`, `SYSTEM` = UTC, `utf8mb4_unicode_ci`, `REPEATABLE-READ`, 50 s). | identiques à FA5, sinon revoir B-ADR-1 |
| F1, F2 | volumes, tailles max | user 4, board 7, board_member 8, invitation 0, board_list 348, card 15 075, card_assignee 7 502, card_label 8 154, label 50, custom_field 6, custom_field_value 3 904, checklist_item 2, comment 681, activity 1 038, attachment 22, notification 12, trello_import_file 243. Max : 6 tableaux/utilisateur, 2 membres/tableau, 300 listes/tableau, **9 000 cartes/tableau**, 501 cartes/liste, 48 activités/carte, 0 invitation/tableau<br>**Mesure 2** : user 6, board 8, board_member 10, invitation 0, board_list 352, card 15 075, card_assignee 7 502, card_label 8 154, label 56, custom_field 6, custom_field_value 3 904, checklist_item 2, comment 681, activity 1 038, attachment 22, notification 13, trello_import_file 243 ; maxima inchangés. Hausses = ajouts depuis le 01/12, sans effet sur les invariants. | dimensionne les IT N+1 (B-ADR-8) et SC-TRASH-014 |
| F3, F4 | positions des cartes (doublons, trous, ≠ −1) | 0 / 0 / 0 ; 0 / 0 : **état initial propre**<br>**Mesure 2** : 0 / 0 / 0 ; 0 / 0 (**sans hausse**). | « état initial » de `verify` (V1, V2) ; si > 0 : écarts hérités tolérés, jamais augmentés |
| F5 | doublons de positions (listes, checklist, champs) | 0 / 0 / 0<br>**Mesure 2** : 0 / 0 / 0 (**sans hausse**). | E25 / E29 : tri `position, id` |
| F6 | `card_seq` en retard / en avance, doublons de numéros | 0 / 0 (écart max 0) / 0<br>**Mesure 2** : 0 / 0 (écart max 0) / 0. | retard attendu = 0 (E14 corrigé) ; > 0 → correction par Symfony avant T2 |
| F7 | invariants V4–V7 | 0 sur les 8 contrôles<br>**Mesure 2** : 0 sur les 8 contrôles. | 0 attendu ; sinon état initial |
| F8 | rôles, invitations d'un compte existant | owner 7, member 1 (aucun admin) ; 0 invitation (donc 0 à consommer, 0 sans invitant)<br>**Mesure 2** : owner 8, member 2 ; 0 / 0. | > 0 = invitations non consommées (rattrapage par la consommation) |
| F9 | échéances : heures stockées, minutes rondes | 3 931 échéances, dont 3 902 à 08 h stockée avec secondes (lot importé de Trello, heure non choisie à la main) ; 29 restantes réparties de 10 h à 20 h, toutes l'hiver (F9c). **Non concluant** pour E31 (aucune échéance d'été, trop peu de saisies manuelles) ; E31 reste établi par FA1<br>**Mesure 2** : identique (3 931, dont 3 900 avec secondes, 21 à l'heure ronde, 29 au quart d'heure ; 3 902 à 08 h ; F9c : aucune échéance d'été). | pics décalés de −1 h (hiver) / −2 h (été) par rapport aux heures choisies = E31 confirmé sur les données |
| F10 | collations différentes de `utf8mb4_unicode_ci` | seulement `activity.data`, `custom_field.options`, `custom_field_value.value`, `user.roles` en `utf8mb4_bin` ; F10b vide (toutes les tables InnoDB, `utf8mb4_unicode_ci`) : **conforme**<br>**Mesure 2** : **identique** (mêmes 4 colonnes ; F10b sans ligne dans la sortie, donc vide). | seulement les 4 colonnes JSON en `utf8mb4_bin` |
| F11 | types JSON, non-ASCII brut, `/` non échappé | valeurs : INTEGER 3 900, STRING 3, DOUBLE 1 ; 0 / 0 / 0 non-ASCII brut, 0 `/` non échappé : **encodage PHP confirmé (R5)** ; 22 types d'activité présents<br>**Mesure 2** : identique (INTEGER 3 900, STRING 3, DOUBLE 1 ; 0 / 0 / 0 / 0 ; 22 types d'activité). | 0 non-ASCII brut et 0 `/` non échappé = encodage PHP (R5) |
| F12 | corbeille et archives, purge en retard | 1 tableau et 1 carte dans la corbeille, 0 liste ; 0 en retard de purge ; 0 archive<br>**Mesure 2** : **2 tableaux** et 1 carte dans la corbeille, 0 liste ; 0 en retard de purge ; 0 archive. | 0 élément en retard de purge |
| F13 | historique dans l'heure ambiguë d'octobre | 0 : SC-BOARD-028 reste un cas synthétique<br>**Mesure 2** : 0. | > 0 → cas de test SC-BOARD-028 |

**Comparaison des mesures 1 et 2 (Paul, 07/12/2026)** : critères chiffrés de P7 tenus (V3, V4, V5, V7 = 0 ; F3–F5 sans hausse ; F0 et F10 identiques à FA5 et FA6). Écart qui touche T2 : la mesure 2 précède la bascule de T1 et ne couvre donc pas les écritures de board-service pendant T1 ; P7 n'est pas franchie tant que l'utilisateur n'a pas tranché (refaire la mesure après P4, ou l'accepter). Détail : [compte rendu du 07/12](../reviews/2026-12-07-bascule-identity-t1.md) §4.

## 2. Schéma `board` (Flyway, `services/board-service/src/main/resources/db/migration`)

Flyway ne gère **que** le schéma `board` (`spring.flyway.schemas=board`, `create-schemas=false` : schéma créé par l'init root de Manuel). Il ne touche jamais `taskora` (R1).

`V1__create_outbox_message.sql` (même modèle que l'ADR A11, destinations différentes)
```sql
CREATE TABLE outbox_message (
  id           BIGINT       NOT NULL AUTO_INCREMENT,
  event_id     CHAR(36)     NOT NULL,
  type         VARCHAR(64)  NOT NULL,
  destination  VARCHAR(32)  NOT NULL COMMENT 'symfony-notifications | symfony-storage | broker',
  aggregate_id INT          NOT NULL COMMENT 'id du tableau',
  payload      JSON         NOT NULL,
  occurred_at  DATETIME(6)  NOT NULL COMMENT 'UTC',
  available_at DATETIME(6)  NOT NULL COMMENT 'UTC',
  status       VARCHAR(16)  NOT NULL COMMENT 'PENDING | DELIVERED | FAILED | HELD',
  attempts     INT          NOT NULL DEFAULT 0,
  last_error   VARCHAR(255) NULL COMMENT 'sans donnée personnelle',
  delivered_at DATETIME(6)  NULL,
  PRIMARY KEY (id),
  CONSTRAINT uq_outbox_event_id UNIQUE (event_id),
  INDEX ix_outbox_due (destination, status, available_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```
`V2__create_scheduler_lock.sql` (T5, B-ADR-9 ; créé dès T0 pour figer le schéma)
```sql
CREATE TABLE scheduler_lock (
  name       VARCHAR(64)  NOT NULL,
  lock_until DATETIME(6)  NOT NULL COMMENT 'UTC',
  locked_at  DATETIME(6)  NOT NULL COMMENT 'UTC',
  locked_by  VARCHAR(255) NOT NULL COMMENT 'nom d''instance, sans donnée personnelle',
  PRIMARY KEY (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```
Pas de clé étrangère entre `board` et `taskora`. Aucune table de domaine dans `board` pendant la phase 3 (U6-A).

### 2.1 Ajout additif côté Symfony (R1, décidé par BackAli)
Une seule migration Doctrine **écrite à la main** (pas de `doctrine:migrations:diff`, R10) : `Version2026112800xxxx` crée `internal_event_receipt (event_id CHAR(36) NOT NULL PRIMARY KEY, type VARCHAR(64) NOT NULL, received_at DATETIME NOT NULL)` pour l'idempotence de `POST /internal/notifications` (et plus tard `/internal/storage/release`). Entité Doctrine correspondante pour que `doctrine:schema:validate` reste vert. Méthode `down()` fournie. `up()` et `down()` n'utilisent que `addSql()` (jamais `$this->connection->executeStatement()` : `--dry-run` exécuterait réellement le DDL et `--write-sql` ne l'écrirait pas ; décision E15 du 27/11/2026). Aucune autre modification du schéma `taskora` en phase 3.

## 3. Comptes MariaDB (init SQL idempotent, Manuel, exécuté en root)
Extension de `docker/mariadb/initdb.d/10-taskora-init.sh` (même mécanique que pour `identity` : `REVOKE ALL` puis `GRANT` exacts, droits sur `taskora` accordés par `db-init` une fois les migrations Symfony passées).
```sql
CREATE DATABASE IF NOT EXISTS board CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS 'board'@'%' IDENTIFIED BY '<BOARD_DB_PASSWORD>';
ALTER USER 'board'@'%' IDENTIFIED BY '<BOARD_DB_PASSWORD>';
REVOKE ALL PRIVILEGES, GRANT OPTION FROM 'board'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES ON board.* TO 'board'@'%';
-- Tables du tableau (R2) : DML uniquement, jamais de DDL sur taskora.
GRANT SELECT, INSERT, UPDATE, DELETE ON taskora.board              TO 'board'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON taskora.board_list         TO 'board'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON taskora.board_member       TO 'board'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON taskora.invitation         TO 'board'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON taskora.card               TO 'board'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON taskora.card_assignee      TO 'board'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON taskora.card_label         TO 'board'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON taskora.label              TO 'board'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON taskora.custom_field       TO 'board'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON taskora.custom_field_value TO 'board'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON taskora.checklist_item     TO 'board'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON taskora.comment            TO 'board'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON taskora.activity           TO 'board'@'%';
-- Lectures croisées (aucune écriture) ; jamais la colonne password (FA10).
GRANT SELECT (id, email, name, avatar_color, created_at) ON taskora.`user` TO 'board'@'%';
GRANT SELECT ON taskora.attachment         TO 'board'@'%';
GRANT SELECT ON taskora.trello_import_file TO 'board'@'%';
-- T4 seulement (B-ADR-6), ajouté par la variable BOARD_GRANT_COMMENT_FILES=on :
-- GRANT INSERT ON taskora.attachment TO 'board'@'%';
FLUSH PRIVILEGES;
```
- **Import Trello (T1 d'import, I-ADR-10)** : `INSERT` sur `taskora.trello_import_file` accordé seulement avec `BOARD_GRANT_TRELLO_IMPORT=on` (défaut `off`) ; nouvelle table technique `board.import_receipt` (V3).
- Sinon, aucun droit sur `notification`, `push_subscription`, `trello_import_file` en écriture, ni `DELETE` sur `user` ou `attachment` : les cascades InnoDB s'appliquent sans droit (FA10).
- Mot de passe : variable `BOARD_DB_PASSWORD` (jamais affichée) ; valeur factice dans `.env.example`.
- Contrôle (sans hash) : `information_schema.TABLE_PRIVILEGES`, `COLUMN_PRIVILEGES`, `SCHEMA_PRIVILEGES` ; un test d'intégration (`BoardDbPrivilegesIT`) rejoue FA10 et vérifie qu'un `ALTER TABLE taskora.card …` sous le compte `board` est refusé.

## 4. Règles de cohabitation R1–R10 (mise en œuvre)

| # | Règle (spec §4.3) | Mise en œuvre | Vérification |
|---|---|---|---|
| R1 | Symfony seul propriétaire du DDL de `taskora` | compte `board` sans droit DDL sur `taskora` (§3) ; Flyway limité à `board` ; seul ajout : §2.1 | `BoardDbPrivilegesIT` ; IT « schéma `taskora` identique avant et après démarrage de board-service » (empreinte `information_schema.COLUMNS` + `STATISTICS`) ; revue `git diff backend/migrations` |
| R2 | Droits minimaux | §3 | `BoardDbPrivilegesIT` |
| R3 | Identifiants `INT` existants, exposés tels quels | `BoardId`, `ListId`, `CardId`, `UserId`… = `int` ; insertions par `AUTO_INCREMENT` (jamais d'id explicite) | tests miroir |
| R4 | Dates en heure murale `Europe/Paris`, sauf `card.due_date` en UTC (E31) | `LegacyClock` (B-ADR-11) | SC-BOARD-028, SC-CARD-042 |
| R5 | Encodage JSON identique à PHP | `PhpJsonEncoder` (domaine) : encodage de **Doctrine** (`json_encode` + `JSON_PRESERVE_ZERO_FRACTION`, mesuré le 07/12/2026, B-ADR-15) : `/` → `\/`, non-ASCII → `\uXXXX` minuscules (paires de substitution), entier PHP sans `.0` (64 bits, exact), flottant PHP au format `serialize_precision = -1` **avec** `.0` si sa partie fractionnaire est nulle (`"1e3"` → `1000.0`, `1e20` → `1.0e+20`), `true`/`false`/`null` littéraux, table ou liste vide → `[]`. *Révision du 07/12/2026 : « flottants entiers sans `.0` » était faux pour les colonnes écrites par Doctrine.* | SC-CARD-044, SC-ACTIVITY-008 ; F11 ; oracle `php-oracle/t3-values.json` |
| R6 | Numérotation par l'incrément atomique | requête FA7 dans la transaction de création | SC-CARD-002, 003, 032 |
| R7 | board-service seul écrivain de positions après T2 ; verrous par liste en ordre croissant | B-ADR-4 | SC-CARD-033, 034 |
| R8 | Ordre déterministe | §1.2 FA9 ; toutes les requêtes de lecture finissent par `, id` | SC-BOARD-029, SC-LIST-014 |
| R9 | Aucun état mis en cache entre deux requêtes | pas de JPA ni de cache de second niveau (B-ADR-1) ; chaque cas d'utilisation relit en base | revue ; SC-BOARD-023 |
| R10 | Pas de `doctrine:migrations:diff` sur les tables partagées | migration §2.1 écrite à la main ; consigne dans `backend/README` (BackCodeur) | revue BackReviewer |

## 5. Tranches et routage

### 5.1 Contenu
| Tranche | Routes basculées (amont `BOARD_Tn_UPSTREAM`) | Tables écrites | Sorties | Prérequis |
|---|---|---|---|---|
| T0 | aucune | `board.*` | — | U6–U9 décidés (fait) ; contrats publiés (fait) |
| T1 | `GET/POST /api/boards` ; `GET/PATCH/DELETE /api/boards/{id}` ; `POST /api/boards/{id}/favorite` ; `POST /api/boards/{id}/members` ; `PATCH/DELETE /api/boards/{id}/members/{userId}` ; `DELETE /api/boards/{id}/invitations/{invId}` ; `GET /api/trash/boards` ; `POST /api/trash/boards/{id}/restore` ; interne `POST /internal/invitations/claim` (URL d'identity) | `board`, `board_member`, `invitation`, `board_list` et `label` (contenu par défaut), `card_assignee` (désassignation au retrait) | `NotificationRequested` (`board_invite`, `member_joined`, `member_removed`) ; `BoardCreated`, `MemberAdded`, `MemberRemoved`, `MemberRoleChanged`, `BoardTrashed`, `BoardRestored` en `HELD` | T0 vert ; U8-a déployé dans Symfony **avant** la bascule |
| T2 | listes, cartes, archives, corbeille douce, historique (spec §2.1) | `board_list`, `card`, `card_assignee`, `card_label`, `activity` | `card_assigned`, `card_moved`, `card_due` ; miniature synchrone | T1 basculée et stable 48 h |
| T3 | étiquettes, champs, checklists | `label`, `card_label`, `custom_field(_value)`, `checklist_item`, `activity` | — | T2 basculée |
| T4 | commentaires | `comment`, `activity`, `attachment` (INSERT, B-ADR-6) | `card_comment` ; inspection synchrone du stockage | T2 basculée |
| T5 | `DELETE /api/trash/{cards,lists,boards}/{id}` ; purge planifiée | suppressions (cascades) | `StorageKeysReleased` | T2 basculée |

### 5.2 Routage nginx (Manuel)
Une variable nginx par tranche, `$upstream_board_t1` … `$upstream_board_t5`, réglée par la clé `BOARD_T1_UPSTREAM` … `BOARD_T5_UPSTREAM` du fichier d'amonts (`api:80` par défaut, `board:8080` après bascule ; mécanisme ci-dessous), emplacements par expression régulière déclarés **avant** `location /api/`. Les identifiants sont capturés par `[^/]+` (et non `\d+`) pour que les identifiants non numériques suivent la tranche (E12 : 404 `Ressource introuvable.` une fois basculée).

| Tranche | Expressions (`location ~ …`) |
|---|---|
| T1 | `^/api/boards$` ; `^/api/boards/[^/]+$` ; `^/api/boards/[^/]+/(favorite\|members)$` ; `^/api/boards/[^/]+/members/[^/]+$` ; `^/api/boards/[^/]+/invitations/[^/]+$` ; `^/api/trash/boards$` ; `^/api/trash/boards/[^/]+/restore$` |
| T2 | `^/api/boards/[^/]+/(lists\|lists/reorder\|cards\|archived\|archived-lists\|trash\|snapshot)$` ; `^/api/lists/[^/]+(/(cards\|archive\|restore))?$` ; `^/api/cards/[^/]+$` ; `^/api/cards/[^/]+/(move\|archive\|restore\|assignees\|activity)$` ; `^/api/trash/(cards\|lists)/[^/]+/restore$` |
| T3 | `^/api/boards/[^/]+/(labels\|custom-fields)$` ; `^/api/labels/[^/]+$` ; `^/api/custom-fields/[^/]+$` ; `^/api/cards/[^/]+/custom-fields/[^/]+$` ; `^/api/cards/[^/]+/checklist$` ; `^/api/checklist/[^/]+$` |
| T4 | `^/api/cards/[^/]+/comments$` ; `^/api/comments/[^/]+$` |
| T5 | `^/api/trash/(cards\|lists\|boards)/[^/]+$` |
Restent **toujours** sur Symfony (aucune expression ne doit les capturer, test de routage obligatoire) : `/api/cards/{id}/attachments`, `/api/attachments/**`, `/api/uploads`, `/uploads/**`, `/api/boards/{id}/trello-files/**`, `/api/import/**`, `/api/notifications/**`, `/api/push/**`, `/api/health`, `/api/auth/**`, `/api/me` (identity).

#### Mécanisme d'amont : rechargement de nginx sans recréation de `web` (lot N2 + m1, 07/12/2026)
- `frontend/nginx.conf` n'est **plus** un gabarit `envsubst` : aucune valeur ne vient de l'environnement du conteneur. Les amonts sont des variables nginx (`$upstream_identity`, `$identity_write_freeze`, `$upstream_board_t1` … `$upstream_board_t5`) définies par `/etc/nginx/taskora-upstreams/upstreams.conf`. Ce fichier est sur le volume nommé `web_upstreams` : il survit au redémarrage et à la recréation de `web`, et seul `down -v` le supprime.
- **Commutation** (sans recréation ni redémarrage de `web`) :
  ```
  docker compose exec -T web taskora-upstream set BOARD_T1_UPSTREAM=board:8080
  docker compose exec -T web taskora-upstream show
  ```
  - Plusieurs `CLE=valeur` dans une même commande sont appliquées ensemble (un seul rechargement).
  - Liste fermée : `BOARD_Tn_UPSTREAM` ∈ {`api:80`, `board:8080`} ; `IDENTITY_UPSTREAM` ∈ {`api:80`, `identity:8080`} ; `IDENTITY_WRITE_FREEZE` ∈ {`on`, `off`} ; à partir de T5, `TRASH_PURGE_OWNER` ∈ {`api`, `board`, `none`}, cohérente avec `BOARD_T5_UPSTREAM` (« Interrupteur de la purge planifiée » ci-dessous). Toute autre valeur est refusée avant écriture.
  - Le script (`frontend/docker/taskora-upstream`) écrit le fichier de façon atomique, sous verrou, puis lance `nginx -t`. En cas d'échec, l'ancien fichier est restauré et rien n'est rechargé. Sinon il lance `nginx -s reload`, puis attend un nouveau worker : si celui-ci n'est pas confirmé en 10 s, l'ancien fichier est restauré et la commande échoue.
  - Les requêtes en cours finissent sur les anciens workers. `show` donne les valeurs effectives.
- **Retour arrière** : la même commande, avec l'ancienne valeur. On ne touche **plus** à `.env` pour commuter : « changer `.env`, puis `docker compose up -d web` » **ne commute plus rien**. Cela produit seulement un `WARN` dans les journaux de `web`.
- **Variables d'environnement de `web`** (`IDENTITY_UPSTREAM`, `IDENTITY_WRITE_FREEZE`, `BOARD_T1_UPSTREAM` … `BOARD_T5_UPSTREAM`) : elles ne servent qu'à créer le fichier sur un volume neuf (premier démarrage, ou après `down -v`). Ensuite, elles sont ignorées, avec un `WARN` au démarrage si elles diffèrent du fichier. **Règle** : après chaque commutation, aligner `.env` sur `show`. Ainsi, un volume recréé repart sur le bon amont.
- **Garde contre le retour silencieux à l'ancien amont** (workorder T2 §6.2 point 2) :
  - au démarrage, la valeur vient toujours du fichier ;
  - un fichier invalide ou modifié à la main empêche `web` de démarrer, de façon visible ;
  - reprise : `docker compose run --rm --no-deps --entrypoint taskora-upstream web init --from-env` recrée le fichier depuis l'environnement (donc depuis `.env`, à vérifier avant), puis `web` redémarre.
- **Contrôle après chaque commutation et chaque redémarrage de `web`** : `taskora-upstream show`, puis :
  - en CI et en recette (`BOARD_ROUTING_MARKER=on`), le marqueur `X-Taskora-Backend` ;
  - en exploitation (marqueur absent), le journal de l'écoute 8088 (champ `upstream=`) et le comportement des routes de la tranche.
- **Seuil de coupure** : la cible proposée au §1.3 point 12 du workorder T2 (0 × 5xx et ≤ 5 sondes sans réponse, soit 0,5 s à 10 requêtes/s) est en cours de mesure par Manuel. Paul la figera avant RB0. Tant que le lot n'est pas déployé, A7 reste la règle : ≤ 2,0 s sans réponse, 0 × 5xx.
- **Déploiement en exploitation** : une seule recréation de `web`, annoncée, hors fenêtre de bascule, après les 48 h de T1, avec l'accord de l'utilisateur. Le volume neuf est créé depuis `.env` : avant, `.env` doit refléter l'état réel des bascules. Procédure rédigée par Manuel (workorder T2 §6.2 point 7, réserve R3 de `docs/reviews/2026-12-07-board-n2-nginx-reload.md`).
- Marqueur de routage pour les tests (SC-BOARD-022) : board-service ajoute `X-Taskora-Backend: board` **seulement** si `BOARD_ROUTING_MARKER=on` (CI et recette ; absent en exploitation).
- Avant toute **recréation** du conteneur `web` (déploiement d'une nouvelle image) : export du journal d'accès (constat N2 de la phase 1). Une commutation ne recrée plus `web` : aucun export n'est nécessaire pour elle.
- Écoute publique (port 80) : `location ^~ /internal/` → 404 JSON `Ressource introuvable.` ; `/internal/**` n'est jamais relayé (U14).

#### Interrupteur de la purge planifiée (T5, D-T5-1 = b ; BackAli avec Manuel, 09/12/2026)
Objectif (SC-TRASH-012) : à tout instant **au plus une** purge automatique (Symfony ou board-service) ; commutation **dans la même opération** que la route T5, **sans recréer** `api` ni `board` ; état persistant, affichable, qui survit au redémarrage et à la recréation des conteneurs. Aucune migration Flyway ni Doctrine, aucun droit MariaDB nouveau. Implémentation côté code : backend-hexagonal.md B-ADR-17 points 5 à 8.
1. **État persistant — une seule clé** `TRASH_PURGE_OWNER` ∈ {`api`, `board`, `none`} ajoutée à la liste fermée de `taskora-upstream` (Manuel) et écrite dans le **même fichier** que les amonts (`/etc/nginx/taskora-upstreams/upstreams.conf`, volume `web_upstreams`), sous la forme `map "" $trash_purge_owner { default "api"; }` (variable nginx jamais utilisée par `nginx.conf` ; `nginx -t` l'accepte). Une clé unique rend « les deux actives » **impossible par construction** ; `none` suspend les deux (incident, répétition).
   - **Cohérence imposée par `taskora-upstream`** (à `set`, à `init` et au chargement) : `BOARD_T5_UPSTREAM=api:80` ⇒ `TRASH_PURGE_OWNER` ∈ {`api`, `none`} ; `BOARD_T5_UPSTREAM=board:8080` ⇒ `TRASH_PURGE_OWNER` ∈ {`board`, `none`}. Une commande qui laisserait un état incohérent est **refusée avant écriture** (message « commuter BOARD_T5_UPSTREAM et TRASH_PURGE_OWNER ensemble »), sans rechargement : on ne peut pas basculer la route T5 en oubliant la purge.
   - **Migration** d'un fichier d'image antérieure (mécanisme `KEYS_ADDED_LATER` existant, clé ajoutée **en dernier** dans `KEYS`) : `TRASH_PURGE_OWNER` ajoutée avec la valeur **déduite** de `BOARD_T5_UPSTREAM` (`api:80` → `api`, `board:8080` → `board`), jamais depuis l'environnement ; `WARN` « MIGRÉ ».
   - Volume neuf (premier démarrage, `down -v`) ou `init --from-env` : valeur de la variable `TRASH_PURGE_OWNER` de `web` (défaut `api`), soumise à la règle de cohérence (incohérente → `web` refuse de démarrer, de façon visible).
2. **Lecture à chaque passe** : le volume `web_upstreams` est monté **en lecture seule** dans `api` et `board`, sur `/run/taskora-switches` (`TRASH_PURGE_SWITCH_FILE` / `BOARD_PURGE_SWITCH_FILE`, défaut `/run/taskora-switches/upstreams.conf`). Chacun relit le fichier à chaque tic (60 s, pour détecter l'activation) **et** au début de chaque passe, puis **de nouveau après** avoir pris le verrou nommé. Expression exacte : `^map "" \$trash_purge_owner \{ default "(api|board|none)"; \}$`, une et une seule ligne conforme. Le fichier est remplacé par `mv` (atomique) : un lecteur voit l'ancien ou le nouveau, jamais un mélange. Fichier absent, illisible ou ligne non conforme → **inactif** (journalisé « sautée », `reason=switch-unreadable`).
   - Fenêtre transitoire connue : si `nginx -t` ou le rechargement échoue, `taskora-upstream` restaure l'ancien fichier (≤ 10 s). Une passe qui lirait la valeur transitoire reste protégée par le verrou nommé (point 4) : jamais deux purges simultanées ; au pire une passe planifiée faite par l'autre côté, sur des éléments **déjà échus** (effet identique).
3. **Autorisations locales** (variables lues au démarrage, **jamais** utilisées pour commuter) : `TRASH_PURGE_ENABLED` (`api`, défaut `on`) et `BOARD_PURGE_ENABLED` (`board`, `on` dans `docker-compose.yml` à partir de l'image T5 ; défaut `off` d'`application.yml` conservé pour les tests). `off` = jamais de purge dans ce conteneur, quelle que soit la clé (arrêt d'urgence, au prix d'une recréation). Actif ⇔ autorisation `on` **et** `TRASH_PURGE_OWNER` = ce côté.
4. **Verrou nommé commun (filet)** : `SELECT GET_LOCK('taskora.trash-purge', 0)` (nom exact, attente **0 s** : un verrou tenu signifie que l'autre côté purge, la passe est sautée avec `reason=global-lock`), pris sur une connexion tenue toute la passe, libéré par `RELEASE_LOCK('taskora.trash-purge')` dans un `finally` (et automatiquement à la fermeture de la session si le processus meurt). Aucun droit requis. Symfony le prend aussi pour la commande manuelle `app:trash:purge`. board-service prend en plus, avant lui, son verrou d'instance `trash-purge` de `board.scheduler_lock` (plusieurs instances, B-ADR-9).
5. **Commutation (P5-T5, RB2/RB7) — une seule commande** :
   ```
   docker compose exec -T web taskora-upstream set BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board
   docker compose exec -T web taskora-upstream show
   ```
   **Retour arrière (RB4)** : `… set BOARD_T5_UPSTREAM=api:80 TRASH_PURGE_OWNER=api`. Ni `api`, ni `board`, ni `web` ne sont recréés ni redémarrés. Effet : dans les 60 s, chaque côté journalise `trash-purge switch side=<api|board> … active=<yes|no>` ; le côté activé fait sa **première passe 5 min après l'activation**, puis toutes les 6 h ; le côté désactivé journalise ses passes suivantes comme sautées.
6. **Affichage** : `taskora-upstream show` (état persistant, ligne `TRASH_PURGE_OWNER=…`) ; `docker compose exec -T api php bin/console app:trash:purge-pass --status` (état effectif de Symfony, sans purger) ; journal de `board` (`trash-purge switch side=board …`, au démarrage et à chaque changement) et jauge Micrometer `board.trash.purge.active` sur le port de gestion (`GET /actuator/metrics/board.trash.purge.active` sur 8091 ; forme Prometheus `board_trash_purge_active` non produite en T5 : B-ADR-17 point 14.4).
7. **Journal d'une ligne par passe**, des deux côtés, jetons ASCII et **nombres seulement** (jamais de clé, de nom de fichier, de titre) : `trash-purge pass side=<api|board> outcome=executed boards=<n> lists=<n> cards=<n> … durationMs=<n>`, `… outcome=skipped reason=<disabled|switch-off|switch-unreadable|instance-lock|global-lock> owner=<…>`, `… outcome=failed error=<classe>`. La boucle de Symfony n'écrit plus dans `/dev/null` (C-AF29, §1.3 point 7 de l'ordre de travail T5). Preuve de SC-TRASH-012 : journaux des deux conteneurs (exactement un `outcome=executed` par fenêtre de passe).
8. **Survie** : l'état est dans le volume `web_upstreams` : il survit au redémarrage et à la recréation de `web`, `api` et `board` ; seul `down -v` le supprime (recréé alors depuis `.env`, point 1). **Règle d'alignement de `.env`** : après chaque commutation, `.env` reçoit les valeurs de `show` pour `BOARD_T5_UPSTREAM` **et** `TRASH_PURGE_OWNER` (les deux ensemble, cohérentes) ; `TRASH_PURGE_ENABLED` et `BOARD_PURGE_ENABLED` restent `on`.
9. **Déploiement (P3-T5, avec accord de l'utilisateur)** : image `api` contenant `/internal/storage/release`, `app:trash:purge-pass` et la nouvelle boucle ; image `web` dont `taskora-upstream` connaît `TRASH_PURGE_OWNER` (migration du fichier : `api`) ; montage du volume dans `api` et `board`. Ordre : `web` d'abord (le fichier reçoit la clé), puis `api`, puis `board`. Si `api` démarre avant que la clé existe, Symfony est **inactif** (sûr : au plus une passe de 6 h manquée, journalisée `switch-unreadable`).
- **Écoute interne (port 8088 du conteneur `web`, jamais publiée par `docker-compose.yml`)** : relaie uniquement `POST /internal/invitations/claim` vers l'amont de T1 (`set $claim_upstream "http://$upstream_board_t1"`). L'amont reçoit toujours l'URI fixe (`proxy_pass $claim_upstream/internal/invitations/claim`), sans la chaîne de requête du client (m1). Toute autre méthode sur ce chemin, et tout autre chemin, reçoit 404 JSON `{"error":"Ressource introuvable."}`. Elle sert d'adresse fixe du claim (§5.3). Format de journal sans en-tête ni corps : le secret n'est jamais journalisé. Configuration exacte : ordre de travail T0–T1, §14.5.

### 5.3 Consommation des invitations (T1) : adresse fixe (U14)
identity appelle **toujours** `http://web:8088/internal/invitations/claim` : `INVITATION_CLAIM_URL` a cette valeur par défaut dans compose, et aucune procédure ne la change. nginx achemine l'appel vers l'amont de T1, avec la **même** variable (`$upstream_board_t1`, clé `BOARD_T1_UPSTREAM`) et le **même** rechargement (`taskora-upstream set`, §5.2) que les routes de T1. Le claim bascule donc en même temps qu'elles, et **identity n'est jamais redémarré** lors d'une bascule ou d'un retour arrière.

Les deux implémentations de `/internal/invitations/claim` sont équivalentes et idempotentes : un message d'outbox en attente peut être livré à l'une ou à l'autre (SC-BOARD-030).

**Secret (U12 respecté)** : identity envoie `INTERNAL_SECRET_IDENTITY_TO_BOARD`, valeur par défaut de `INVITATION_CLAIM_SECRET` ; à défaut de cette variable, `INTERNAL_API_SECRET` est envoyé.
- board-service n'accepte que `INTERNAL_SECRET_IDENTITY_TO_BOARD` ; `INTERNAL_API_SECRET` → 401 (RB3).
- Symfony accepte sur le claim `INTERNAL_SECRET_IDENTITY_TO_BOARD` et `INTERNAL_API_SECRET` (secret historique d'identity, gardé pour la transition). Il refuse le claim si l'un d'eux est égal à un autre secret interne.
- `/internal/notifications` n'accepte toujours que `INTERNAL_SECRET_BOARD_TO_SYMFONY`.

Comparaison avec un alias réseau Docker et procédure de déploiement initial (ordre `api` → `web` → identity) : ordre de travail T0–T1, §14.

## 6. Bascule et retour arrière par tranche (U9-a : sans gel)

### 6.1 Bascule (chaque tranche)
Prérequis : critères du §11.1 de la spec, dont la répétition RB0–RB9 (§7) réussie et `verify` vert.
1. **T-24 h** : annonce (aucune coupure attendue).
2. **T-10 min** : board-service déployé, sain, **non routé** pour la tranche ; `java -jar board-service.jar --board.verify=baseline` → rapport « état initial » consigné.
3. **T0** : commutation `docker compose exec -T web taskora-upstream set BOARD_Tn_UPSTREAM=board:8080` (§5.2), puis `show` et contrôle de l'amont (marqueur, ou journal de l'écoute 8088 et routes en exploitation). `web` n'est ni recréé ni redémarré. Ensuite, `.env` est aligné sur `show`.
   - T1 : le claim suit par l'adresse fixe (§5.3), sans aucune action sur identity. Contrôles préalables :
     - `INVITATION_CLAIM_URL` d'identity = `http://web:8088` ;
     - empreinte du secret d'identity = celle de `INTERNAL_SECRET_IDENTITY_TO_BOARD` ;
     - `Id` et `StartedAt` d'identity relevés.
   - T5 (D-T5-1 = b, §5.2 « Interrupteur de la purge planifiée ») : `taskora-upstream set BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board` — route et purge dans **la même commande**, sans recréer `api` ni `board` ; contrôles : `show`, `app:trash:purge-pass --status` (Symfony inactif), journal `trash-purge switch side=board … active=yes`, puis première passe de board 5 min plus tard. *(Remplace « `TRASH_PURGE_ENABLED=off` / `BOARD_PURGE_ENABLED=on` », qui aurait recréé les deux conteneurs.)*
   - T4 (B-ADR-16, porte P5-T4) : **avant** la commutation, `BOARD_GRANT_COMMENT_FILES=on` appliqué par le rejeu de l'init SQL (comme `db-init`, sans recréer la base), puis contrôle `information_schema.TABLE_PRIVILEGES` : `INSERT` sur `taskora.attachment` pour `board` (sans aucun autre droit nouveau). Sans ce droit, tout commentaire avec un fichier nouveau répond 503 (SC-COMMENT-022). Prérequis supplémentaire : image `api` contenant `/internal/storage/inspect` déployée (P3-T4).
   - Coupure tolérée : seuil du §5.2 (A7 : ≤ 2,0 s sans réponse, 0 × 5xx, tant que le lot N2 n'est pas déployé ; ensuite, la cible figée par Paul avant RB0).
4. **T0+1** : contrôles à chaud : parcours de la tranche avec un compte de recette, requêtes marquées (routage), `--board.verify=check`.
5. **T0+5 → T+48 h** : surveillance (§9).

### 6.2 Retour arrière (RB, chaque tranche)
1. Commutation inverse : la même commande `taskora-upstream set`, avec l'ancienne valeur (et les réglages associés de l'étape 3), puis `show` et contrôle de l'amont ; `.env` aligné sur `show`. Ne **jamais** passer par `.env` puis `up -d web` : sans effet depuis le lot N2 (§5.2).
2. **Rien à recopier** : tables partagées. board-service reste démarré jusqu'à `PENDING = 0` dans son outbox (destinations Symfony). S'il doit s'arrêter avant : `--board.outbox-drain` (relais seul, sans HTTP public).
3. `--board.verify=check` vert.
4. Avant une nouvelle bascule : refaire 6.1 depuis l'étape 2.

| Tranche | Spécificités du retour arrière |
|---|---|
| T1 | Rien côté identity : le claim revient vers Symfony avec `BOARD_T1_UPSTREAM=api:80` (même commande, §5.3) ; identity n'est pas redémarré, mêmes `Id` et `StartedAt`. Effet visible : aucun (U8-a aligne déjà Symfony sur les 404). Les jetons restent valides des deux côtés |
| T2 | Les positions restent contiguës (board-service ne laisse jamais d'état intermédiaire) ; Symfony reprend sans verrou (risque d'avant la migration). Échéances : Symfony réaffiche avec son décalage actuel (E31, rien de pire qu'avant) |
| T3 | Valeurs JSON écrites en encodage PHP (R5) : relues à l'identique (fiche, tableau, historique, filtres `cf[...]` et `q`). Symfony reprend ses règles : positions de checklist et de champs par **comptage** (doublons possibles après une suppression, E25 : ordre `position, id` stable, constat consigné), historique `field_*` même sans changement (E26), dates et URL selon PHP. Aucune outbox à vider (T3 n'en produit pas) |
| T4 | Pièces jointes créées par board-service identiques à celles de Symfony (mêmes colonnes) ; messages `card_comment` en attente livrés (`PENDING = 0`) ; droit `INSERT` sur `attachment` **conservé** (D-T4-4, défaut a : sans effet, Symfony écrit avec son propre compte) |
| T5 | `taskora-upstream set BOARD_T5_UPSTREAM=api:80 TRASH_PURGE_OWNER=api` : purge Symfony réactivée et purge board-service désactivée dans la même commande (SC-TRASH-012), sans recréation ; messages `StorageKeysReleased` en attente livrés à Symfony (`PENDING = 0`, `FAILED = 0`) ; `.env` aligné sur `show` (deux clés) |

## 7. Répétition en recette (RB0–RB9, critère de sortie de chaque tranche)
Stack **neuve** `-p taskora-rehearsal` (ports libres sur 127.0.0.1, fichier de secrets éphémère hors dépôt, jamais affiché), données **synthétiques** `@exemple.test` remplies par l'API Symfony (jamais une copie de `taskora`), `down -v` à la fin. Ne jamais viser `taskora` ni `taskora-e2e`.

| # | Étape | Qui | Attendu (T1) |
|---|---|---|---|
| RB0 | Stack neuve + jeu de référence (3 tableaux dont un dans la corbeille, 4 rôles, invitations dont une sur un tableau dans la corbeille, listes ouvertes/archivées/corbeille, fichiers Trello en attente) | Manuel (stack), BackAli (données via l'API) | stack saine |
| RB1 | `--board.verify=baseline` | BackAli | rapport consigné |
| RB2 | Bascule T1 : `taskora-upstream set BOARD_T1_UPSTREAM=board:8080` seul (§5.2) ; le claim suit par l'adresse fixe (§5.3) | Manuel | Table de routage conforme (marqueur). T2–T5 encore sur Symfony. `show` : `BOARD_T1_UPSTREAM=board:8080`. `web` non recréé ni redémarré (mêmes `Id` et `StartedAt`). Claim par `web:8088` servi par board. identity : mêmes `Id` et `StartedAt`. Coupure dans le seuil du §5.2, 0 × 5xx |
| RB3 | e2e `@board` T1 via board-service, avec écritures (création, membres, invitation puis inscription d'un invité via identity, favori, corbeille, restauration) | FrontTesteur (suite), BackAli (exécution) | verts |
| RB4 | Retour arrière : `taskora-upstream set BOARD_T1_UPSTREAM=api:80` | Manuel | Commutation ≤ 5 s. Outbox board : `PENDING = 0`, `FAILED = 0`. Outbox identity : `FAILED = 0`, `PENDING = 0` en ≤ 120 s. `show` : `BOARD_T1_UPSTREAM=api:80`. `web` non recréé ni redémarré (mêmes `Id` et `StartedAt`). identity : mêmes `Id` et `StartedAt`. Coupure dans le seuil du §5.2, 0 × 5xx |
| RB5 | Via Symfony : lecture **et** écriture des tableaux créés en RB3 (carte créée dans un tableau neuf : numéro 1) ; inscription d'un invité (claim servi par Symfony) | BackAli | verts |
| RB6 | `--board.verify=check` | BackAli | vert, aucun écart nouveau |
| RB7 | Re-bascule (comme RB2), e2e `@board` T1, lecture des écritures de RB5 | Manuel, BackAli | verts ; mêmes contrôles qu'en RB2 |
| RB8 | Journaux `board`, `api`, `web` (écoutes 80 et 8088), `identity` | BackAli | 0 jeton, secret, e-mail en `INFO` ; 0 × 5xx (L5), `/api/me` compris ; `StartedAt` d'identity identique de RB0 à RB9 |
| RB9 | Nettoyage | Manuel | aucune ressource `taskora-rehearsal` |
Compte rendu : `docs/reviews/<date>-board-t1-rollback-rehearsal.md` (nombres uniquement).

## 8. Commande `verify` (lecture seule, rapport chiffré)
`java -jar board-service.jar --board.verify=baseline|check` (cas d'utilisation `VerifyBoardInvariantsUseCase`, adapter `adapter.in.cli`). Aucune écriture en base. En mode ligne de commande (`verify`, `outbox-drain`), Flyway **valide** le schéma sans le migrer : une migration en attente donne le code 1 (N3, ordre de travail §14). `baseline` écrit l'état initial dans un fichier JSON de nombres (`--board.verify.baseline-file`, monté hors image) ; `check` compare à ce fichier. Code de sortie : 0 = vert ; 2 = invariant violé ou écart en hausse ; 1 = erreur technique.

| # | Invariant | Forme SQL (identique à board-facts.sql) |
|---|---|---|
| V1 | positions des cartes ouvertes `0..n-1` par liste | F3 `lists_not_contiguous` |
| V2 | archivées / corbeille à −1 | F4 |
| V3 | `card_seq ≥ MAX(number)`, pas de doublon | F6 `boards_seq_behind`, `duplicate_numbers` |
| V4 | un seul `owner`, égal à `board.owner_id` | F7 |
| V5 | aucun assigné non membre | F7 `assignees_not_members` |
| V6 | étiquettes, valeurs, couverture du bon tableau / de la bonne carte | F7 |
| V7 | `card.board_id` = tableau de la liste | F7 `card_board_mismatch` |
| V8 | outbox : `PENDING` de plus d'une minute, `FAILED` | `SELECT status, COUNT(*) FROM board.outbox_message …` |
Le rapport n'affiche que des nombres. Les écarts hérités (état initial) sont tolérés tant qu'ils n'augmentent pas ; V3, V4, V5, V7 doivent être à 0 avant la bascule de T2.

**T3 (BackAli, 07/12/2026, B-ADR-15 point 12) : pas d'invariant V9.** Un compteur « positions de checklist et de champs sans doublon » ne serait exigible qu'en dehors des écritures de Symfony (qui recrée des doublons par comptage après tout retour arrière, E25) et n'apporterait rien de plus que les IT de concurrence de T3 ; l'ajouter modifierait des tests T1/T2. Pour T3, `verify=check` (RB6) exige V6 sans hausse (étiquettes et valeurs du bon tableau, de la bonne carte) et les autres règles inchangées ; le constat E25 de RB5 (ordre `position, id` stable après des ajouts par Symfony) est fait par la procédure de répétition, en lecture par l'API.

## 9. Surveillance (bascule → +48 h, puis continue)
| Signal | Source | Seuil d'alerte | Réaction |
|---|---|---|---|
| 5xx de la tranche | journal nginx (amont `board`) | ≥ 1 | analyse ; retour arrière si répété |
| 404 / 403 inhabituels | journal nginx, comparaison à la semaine précédente | × 2 | vérifier la politique d'accès (§5.3 de la spec) |
| Outbox `PENDING` > 1 min, `FAILED` | métriques `board_outbox_pending_oldest_seconds`, `board_outbox_failed_total` (actuator, port de gestion) | > 60 s ; ≥ 1 | Symfony joignable ? secret ? |
| Claims d'identity `PENDING` > 2 min, `FAILED` | `identity.outbox_message`, destination `symfony-invitations`. Ce libellé historique (N4) désigne **le claim par l'adresse fixe `web:8088`, servi par l'amont de T1** | > 120 s ; ≥ 1 | `web` joignable ? Amont de T1 sain ? Empreintes des secrets (§5.3) ? |
| Interblocages rejoués / abandonnés | `board_tx_retry_total`, `board_tx_retry_exhausted_total` | abandonné ≥ 1 | analyse des verrous (B-ADR-4) |
| `verify` | lancé à T+1 h, T+24 h, T+48 h | code ≠ 0 | retour arrière |
| Latence p95 | journal nginx | suivi seulement (U5) | — |
Les journaux ne contiennent jamais de jeton, secret, mot de passe, contenu de commentaire ou de description ; les e-mails ne sont pas journalisés en `INFO` (SC-BOARD-026).

## 10. Fin de la cohabitation (hors phase 3)
Après attachment-, notification- et import-service : lectures croisées remplacées, clés étrangères inter-domaines retirées, tables déplacées dans `board` (`RENAME TABLE`), projection `taskora.user` (A9) et endpoints internes Symfony supprimés.
