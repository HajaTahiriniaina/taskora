# Déploiement de notification-service, tranche T0 (P3-T0) — plan et compte rendu (Manuel, 15/12/2026)

Cible : pile locale `taskora`, checkout `/Users/macos/Sites/TrelloScoplan`. Commit à déployer : `e800cc2` (`origin/main`, fusion de la PR #45). Accord de l'utilisateur du 15/12/2026 pour P3-T0 : checkout amené sur `e800cc2`, recréation de `database` et `web` (courte coupure acceptée), démarrage de `notification` **non routé**. Rien d'autre n'est couvert.

Références : [notification-migration.md](../architecture/notification-migration.md), [rapport d'infrastructure](2026-12-14-notification-t0-infra.md), [recette](2026-12-14-notification-t0-recette.md) (R5), [ordre de travail](../specs/phase-5-notification-workorder-t0.md) §P3-T0, [plan N2/T2](../ops/plan-deploiement-2026-12-N2-api-T2.md) (modèle). Aucun secret ni valeur de `.env` dans ce document.

## 1. État de départ (relevé du 15/12/2026, `~/taskora-backups/notification-t0-2026-12-15/avant.txt`)

- Checkout détaché sur `8ec276d`, arbre propre.
- Conteneurs : `web`, `board`, `identity`, `api`, `database`, `converter`, tous Up (`restarts=0`), les quatre services avec santé `healthy` là où elle existe.
- Images : `taskora-web` `e05d3beb8945`, `taskora-api` `cbe04895d6f2`, `taskora-board` `92c4286b314a`, `taskora-identity` `90fcf5c984a8`, base `f1ea30997ef1`.
- Amonts (`taskora-upstream show`) : `IDENTITY_UPSTREAM=identity:8080`, `BOARD_T1_UPSTREAM=board:8080`, `BOARD_T2..T5_UPSTREAM=api:80`, `IDENTITY_WRITE_FREEZE=off`. Le fichier persistant ne contient pas encore de clés `ATTACHMENT_*` ni `NOTIFICATION_*` : elles sont complétées à `api:80` au démarrage du nouveau `web`.
- Volumes conservés : `taskora_db_data`, `taskora_jwt_keys`, `taskora_uploads`, `taskora_web_upstreams`.
- Comptes MariaDB existants : `taskora`, `identity`, `board`. Pas de schéma ni de compte `notification` (ni `attachment`).
- Disque : 118 Gio libres.

## 2. Sauvegardes (faites avant toute modification)

Dossier `~/taskora-backups/notification-t0-2026-12-15/` (0700, fichiers 0600) :
- `dump-all.sql` : `mariadb-dump --all-databases --single-transaction --routines --events --triggers`, 6,2 Mo, 76 242 lignes, 74 `CREATE TABLE`, bases `board`, `identity`, `taskora`, `taskora_test`, `mysql` présentes, terminé par `-- Dump completed`. Lisible.
- `env.bak` : copie du `.env` racine (1 026 octets), jamais lue ni affichée.
- `avant.txt` : relevé ci-dessus.

## 3. Étapes prévues

0. **Prérequis du `.env` racine** (sans affichage). Le service exige deux variables : `NOTIFICATION_DB_PASSWORD` (sinon `db-init` ne crée pas le compte `notification` et le service ne peut pas se connecter) et `INTERNAL_SECRET_BOARD_TO_NOTIFICATION` (32 caractères au moins, sinon refus de démarrer). Les clés `NOTIFICATION_VAPID_*` restent vides.
1. `git fetch`, puis `git checkout --detach e800cc2` (seul mouvement du checkout).
2. `docker compose config` (sans afficher les valeurs) : contrôle de syntaxe et du profil `notification`.
3. Construire `notification` et `web` sous le verrou `docker-build.lock` (`mkdir`, `rmdir` en `trap`, `timeout 30 docker version` avant).
4. Recréer `database` puis `web` seulement (`docker compose up -d --no-deps database web`) ; jamais `up -d` sans nom de service ; ni `api`, ni `identity`, ni `board`. Après `database` : santé, comptes et bases inchangés. Après `web` : `nginx -t`, `taskora-upstream show`.
5. Démarrer `notification` : `docker compose --profile notification up -d --no-deps db-init jwt-public notification` (jamais `api`).
6. Rechargement de nginx si l'adresse d'`api` a changé (aucune recréation d'`api` : sans objet).

## 4. Vérifications

- `http://127.0.0.1:8080/api/health` = 200 ; tous les conteneurs Up ; `notification` healthy, sans `ERROR` dans ses journaux, démarrage sans VAPID (push désactivé).
- 0 réponse 5xx dans les journaux de `web` hors le 502 connu à la recréation.
- `taskora-upstream show` identique à l'avant, avec `NOTIFICATION_T1..T3_UPSTREAM=api:80`.
- Compte `notification` : droits conformes à notification-migration.md §3 (8 lignes de `TABLE_PRIVILEGES`), schéma `taskora` inchangé (empreinte avant et après).
- Outbox sans `FAILED` ; `check-n2.sh` s'il s'applique.
- SC-NOTIF-019 : `docker inspect` du conteneur joint au dossier de sauvegarde (R5 de la recette).

## 5. Retour arrière

Au moindre écart (santé non 200, erreur de démarrage, 5xx inattendu, base non rétablie) :
1. `docker compose stop notification` (service neuf, rien ne le route).
2. `git checkout --detach 8ec276d` ; recréer `web` et `database` depuis les images d'avant (`taskora-web` `e05d3beb8945`, base `f1ea30997ef1`, étiquetées avant usage).
3. `taskora-upstream show` doit rendre l'état du §1.
4. Base : le dump n'est restauré qu'en dernier recours et avec l'accord de l'utilisateur ; le volume `taskora_db_data` n'est jamais supprimé.
5. `.env` : restaurer `env.bak` si l'ajout du secret doit être annulé.

## 6. Compte rendu d'exécution (15/12/2026)

Les deux variables du `.env` (`NOTIFICATION_DB_PASSWORD`, `INTERNAL_SECRET_BOARD_TO_NOTIFICATION`) ont été ajoutées par l'utilisateur ; Manuel n'a ni lu ni modifié le `.env`. Aucun retour arrière n'a été nécessaire.

Fait :
1. Checkout détaché sur `e800cc2` (depuis `8ec276d`), `docker compose config` valide. Images d'avant étiquetées `taskora-web:avant-notif-t0` et `taskora-api:avant-notif-t0`.
2. Construction de `notification`, `web` et `jwt-public` sous le verrou Docker. `notification` : image `147b0718e9b0` ; `web` : `061160f72094`.
3. `database` recréée seule (`--no-deps`) : healthy en moins de 40 s, bases et 8 utilisateurs intacts, santé 200.
4. `web` recréée seule : `nginx -t` réussi ; le fichier d'amonts est migré (clés `ATTACHMENT_*` et `NOTIFICATION_*` ajoutées à `api:80`, un WARN attendu) ; les amonts d'avant sont inchangés.
5. `db-init` (code 0 : schéma et compte `notification`, droits sur `taskora` ; `attachment` non créé, mot de passe absent, voulu), `jwt-public`, puis `notification` démarrée (`--no-deps`).

Mesures :
- Santé `http://127.0.0.1:8080/api/health` : 200 ; 7 conteneurs Up ; `notification` healthy en 3,3 s de démarrage applicatif, 0 redémarrage, aucune ligne `ERROR` réelle (la seule correspondance du motif est l'option JVM `ExitOnOutOfMemoryError`).
- Aucun 502 observé, 0 réponse 5xx dans `web` depuis la recréation.
- `taskora-upstream show` : `NOTIFICATION_T1..T3_UPSTREAM=api:80`, les autres clés identiques à l'avant. Aucun `taskora-upstream set`.
- `api`, `identity`, `board` non recréés (mêmes `Id` et `StartedAt` qu'avant).
- Conteneur `notification` : uid 10004, système de fichiers en lecture seule, `cap_drop ALL`, `no-new-privileges`, 512 Mio sans swap, réseau `taskora_backend` seul, aucun port publié, clés VAPID vides (push désactivé). Relevé joint au dossier de sauvegarde (champs non secrets, R5 de la recette).
- Droits du compte `notification` : `taskora.notification` et `push_subscription` DELETE, INSERT, SELECT ; `internal_event_receipt` INSERT, SELECT ; schéma `notification` : `flyway_schema_history`, `push_delivery`, `scheduler_lock`.
- `check-n2.sh` : 5xx 0, ERROR 0 (api, board, identity), outbox FAILED 0, `verify=check` code 0. Les 3 entrées `HELD` de chacun des outbox de board et d'identity sont antérieures et non liées.

Reste à faire par l'utilisateur : ajouter les clés `NOTIFICATION_VAPID_PUBLIC_KEY`, `NOTIFICATION_VAPID_PRIVATE_KEY` et `NOTIFICATION_VAPID_SUBJECT` au `.env` racine, puis recréer le seul service `notification` (`docker compose --profile notification up -d --no-deps notification`). Le routage (T1) reste à décider.
