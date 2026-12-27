# Plan — déploiement commun (DC) : images et secrets des tranches restantes, rien de routé

Auteur : Manuel (DevOps), 27/12/2026. Statut : **plan et scripts, rien n'est lancé en production**. Références : [enchaînement des bascules](plan-enchainement-bascules.md), sections « Besoins du déploiement commun » des plans de notification T3, d'attachment T1 à T4 et d'import T1, [decisions.md](../specs/decisions.md) (23 au 27/12).

Scripts : [`dc-variables.sh`](scripts/dc-variables.sh), [`dc-construire.sh`](scripts/dc-construire.sh), [`dc-precontrole.sh`](scripts/dc-precontrole.sh), [`dc-deployer.sh`](scripts/dc-deployer.sh), [`dc-retour.sh`](scripts/dc-retour.sh) (fonctions : `commun-dc.sh`). Répétition : [`rehearsal-deploiement-commun.sh`](scripts/rehearsal-deploiement-commun.sh), workflow `rehearsal-deploiement-commun`.

## 1. État de départ (à la date du plan, non relu en production)

Checkout `/Users/macos/Sites/TrelloScoplan` à `a2b018a` ; images d'identity, board, web et notification construites entre le 16 et le 24/12 ; board T1 à T5 et notification T1, T2 routées ; `TRASH_PURGE_OWNER=board`. `dc-precontrole.sh` revérifie tout : un écart est rouge.

## 2. Écart entre `a2b018a` et le commit à déployer, service par service

| Service | Ce qui change (compose) | Image | DC fait | Coupure attendue |
|---|---|---|---|---|
| `database` | 3 variables lues par l'init (`IMPORT_DB_PASSWORD`, `BOARD_GRANT_TRELLO_IMPORT`) | inchangée (digest) | **non recréée** | aucune |
| `converter` | rien (`attachment` le joint par le réseau `converter`) | inchangée | non recréé | aucune |
| `db-init` | mêmes variables, nouveau script d'init | inchangée | joué une fois, conteneur jetable | aucune |
| `api` | 2 secrets de board en plus de l'ancien | nouvelle (second secret accepté) | recréé | Symfony : `/api` non basculé, `/uploads` |
| `web` | clés `IMPORT_T1/T2_UPSTREAM` | nouvelle (emplacements internes, import) | recréé ; fichier d'amonts complété à `api:80` | tout le site, quelques secondes |
| `identity` | rien | nouvelle (DNS #93 et #96, correctifs de l'image de base) | recréé | connexion, compte |
| `notification` | relais des bannières, secret | nouvelle (T3) | recréé | notifications et appareils |
| `board` | 1024 Mio, secrets et adresses fixes, secret d'import | nouvelle (tas à 60 %, T3, T4, import) | recréé **en dernier** | tableaux, cartes, commentaires |
| `attachment`, `jwt-public` (et `uploads-acl` en local) | nouveaux | neuves | démarrés, non routés | aucune |
| `import` (avec-import) | nouveau | neuve | démarré, non routé | aucune |
| `gateway` | nouveau profil | — | **hors DC** (§9) | — |

Migrations : aucune côté Symfony (Doctrine) ; Flyway crée les tables d'`attachment` et d'`import`, et `board.import_receipt` (V3 de board), additives. L'ancienne image de board démarre avec (retour éprouvé en répétition).

### La base n'est pas recréée
Le `docker-compose.yml` du nouveau commit diffère pour `database` (variables) : un `docker compose up` sans `--no-deps` la recréerait, ainsi qu'`api` et `board`. Les scripts n'utilisent que `up -d --no-deps --no-build <service>`, après une simulation qui doit ne nommer que ce service, et `run --no-deps`. Les variables manquantes dans le conteneur `database` ne servent qu'à l'init d'un volume neuf ; `db-init` les reçoit directement. La base sera recréée à sa prochaine maintenance voulue, pas pendant une bascule.

`db-init` est lancé avec `BOARD_DB_PASSWORD` et `NOTIFICATION_DB_PASSWORD` vides : les droits de `board` et de `notification` ne sont ni retirés ni réécrits (seul `identity` est réécrit à l'identique, quelques ms). Le seul droit ajouté à `board` est `INSERT` sur `trello_import_file` (avec-import).

## 3. Variables du `.env` racine

`bash docs/ops/scripts/dc-variables.sh <s3|local> <avec-import|sans-import>` (vous seul ; `DRY=1` liste sans écrire). Ajout seulement, sauvegarde en 0600, secrets générés sans affichage, refus d'une clé déjà présente (code 3 : vérifier la ligne nommée ; `dc-precontrole.sh` la juge ensuite).

| Variable | Valeur | Quand |
|---|---|---|
| `ATTACHMENT_DB_PASSWORD`, `INTERNAL_SECRET_BOARD_TO_ATTACHMENT`, `INTERNAL_SECRET_BOARD_TO_NOTIFICATION` | secrets générés | toujours |
| `NOTIFICATION_INTERNAL_URL`, `STORAGE_INTERNAL_URL` | `http://web:8088` | toujours |
| `BOARD_GRANT_COMMENT_FILES` | `on` | toujours |
| `STORAGE_DRIVER` | `s3` ou `local`, comme `backend/.env` | toujours |
| `INTERNAL_SECRET_IMPORT_TO_BOARD`, `INTERNAL_SECRET_IMPORT_TO_ATTACHMENT` | secrets générés | toujours (board les lit : pas de seconde recréation le jour de l'accord) |
| `IMPORT_DB_PASSWORD` | secret généré | avec-import |
| `BOARD_GRANT_TRELLO_IMPORT` | `on` | avec-import |
| `AWS_S3_BUCKET`, `AWS_S3_REGION`, `AWS_S3_ENDPOINT`, `AWS_S3_PREFIX`, `AWS_S3_PUBLIC_URL` | **à la main**, mêmes valeurs que `backend/.env` (une valeur vide là-bas peut rester absente) | s3 |
| `ATTACHMENT_AWS_ACCESS_KEY_ID`, `ATTACHMENT_AWS_SECRET_ACCESS_KEY` | **à la main**, clé distincte de celle d'`api` : `GetObject`, `PutObject`, `DeleteObject` sur `<bucket>/<préfixe>*`, `ListBucket` limité au préfixe | s3 |

`INTERNAL_SECRET_BOARD_TO_NOTIFICATION` existe normalement déjà (notification l'exige au démarrage depuis T0) : il est gardé. S'il porte la valeur d'exemple, le pré-contrôle le refuse : remplacer la ligne à la main.

Ces lignes sont sans effet sur la pile d'avant DC (l'ancien compose ne les transmet pas à `board` ni à `api`). `VAPID` reste en place.

**`COMPOSE_FILE` : ne pas y toucher avant DC.** Les nouvelles surcouches n'existent pas à `a2b018a` : les commandes compose de la production échoueraient. `dc-deployer.sh` la pose pour ses propres commandes et affiche à la fin la ligne à écrire (`...:docker-compose.attachment-<s3|local>.yml[:docker-compose.import-egress.yml]`). À écrire avant toute autre commande compose.

## 4. Commandes, dans l'ordre

Depuis un worktree à jour de `main` (jamais depuis le checkout de production), `<c>` = le commit gelé et répété :
```bash
git -C /Users/macos/Sites/TrelloScoplan fetch origin
bash docs/ops/scripts/dc-variables.sh s3 avec-import
bash docs/ops/scripts/dc-construire.sh <c>                      # long ; ne recrée rien
bash docs/ops/scripts/dc-precontrole.sh <c> s3 avec-import      # lecture seule
bash docs/ops/scripts/dc-deployer.sh <c> s3 avec-import         # OUI demandé
```
`dc-deployer.sh` exige dans `docs/reviews/*repetition-deploiement-commun*.md` la ligne `REPETITION_DC=REUSSIE <c complet>` (dispense : `SANS_REPETITION=1`).

## 5. Ordre exact du déploiement

1. Pré-contrôle ; accords (coupures ; sortie Internet d'import ; ACL du volume en local).
2. Sauvegarde complète ; étiquettes `avant-dc` des 5 images remplacées ; relevé des amonts, de la base et du convertisseur ; référence `verify` de board.
3. Checkout sur `<c>` (`.env`, `backend/.env` et fichiers non suivis conservés).
4. `db-init` (comptes `attachment`, `import`) ; `GRANT` de board (avec-import).
5. `jwt-public`, `uploads-acl` (local), `attachment` ; **`storage-check`** (écrit, relit, supprime un objet de contrôle) ; 401 sans jeton.
6. `import` (avec-import) ; 401.
7. `notification`, puis `api`, puis `web` (amonts inchangés, `IMPORT_*=api:80`), puis `identity`.
8. Sondes de l'adresse fixe, sans écriture, **avant** board : notifications (400) et stockage (400, 400, 404, 401) vers Symfony, le service et `web:8088`.
9. `board` : 1024 Mio et tas à 60 %, adresses fixes, secrets.
10. Contrôles complets : santé, 0 redémarrage, base non recréée, droits, `verify` de board, outbox vide, 0 `ERROR` ; `dc-fin.txt` (lu par la porte de T3).

Écart avec le plan d'import (« board puis web ») : board passe en dernier, parce que les adresses `web:8088` de T3 et T4 doivent exister avant qu'il les appelle. Rien n'est routé vers import : l'ordre est sans effet pour lui.

## 6. Reprise et retour

- **Reprise** : après un arrêt brutal, relancer la même commande `dc-deployer.sh` ; l'étape atteinte est dans `~/taskora-backups/deploiement-commun/dc-etat.txt`.
- **Rouge, Ctrl-C, terminal fermé** : `dc-retour.sh` est lancé seul, non interruptible.
- **Ordre du retour** : `attachment` et `import` retirés ; checkout d'avant ; **board d'abord** ; puis `web` (son fichier d'amonts est réécrit par l'ancienne image à partir du relevé), `api`, `identity`, `notification`. Si board ne revient pas : retour partiel, `api` et `web` gardent leurs nouvelles images.
- **Retour à la demande** : `bash docs/ops/scripts/dc-retour.sh`, tant qu'aucune tranche n'est basculée (refusé sinon). Restent en place, sans effet : schémas et comptes `attachment` et `import`, droit `INSERT` de board, `board.import_receipt`, ACL, variables du `.env`.
- La sauvegarde n'est jamais restaurée par les scripts.

## 7. Interdits après DC

- Toute image d'`api` ou de `web` antérieure tant que `board` a les nouveaux secrets (401 : envois perdus ; 404 : blocage).
- `docker compose up` sans `--no-deps` et sans nom de service ; `down -v`.
- Retirer une surcouche de `COMPOSE_FILE` (sortie push, stockage, Trello).
- `db-init` sans `BOARD_GRANT_COMMENT_FILES=on` ni, après import, `BOARD_GRANT_TRELLO_IMPORT=on`.
- La nouvelle image de board avec une limite inférieure à 1024 Mio.

## 8. Ressources et durée

- **Mémoire de Docker** (contrôlée) : avec import **9472 Mio au moins (allouer 10 Gio)**, sans import 7168 Mio. Au 27/12, Docker en avait 7835 (plan d'import) : **avec import, augmenter l'allocation au moins 24 h avant le DC** (le changement redémarre Docker, et le pré-contrôle exige 24 h sans redémarrage). Limites : board 1024, identity 768, notification 512, attachment 1024, import 1536 Mio.
- **Disque** : au moins 15 Gio libres avant construction, 5 Gio avant déploiement (contrôlés). Mesures : voir le compte rendu de répétition.
- **Mesuré en répétition** ([compte rendu](../reviews/2026-12-27-repetition-deploiement-commun.md)) : déploiement 72 à 81 s ; coupures : site et Symfony moins de 0,5 s, tableaux et écritures 4 à 5 s, notifications 4 s, connexion 7 s ; images ajoutées 0,93 Gio, cache 4,8 Go.
- **Durée sur le Mac** (non mesurée) : la construction à froid est la partie longue (prévoir 15 à 30 min, sans coupure) ; le déploiement, quelques minutes.

## 9. Points à trancher

1. **Sortie Internet d'import** (utilisateur) : sans accord, `sans-import` partout (secrets d'import posés, ni compte, ni droit, ni service). Après l'accord il restera un complément à écrire et répéter : compte et schéma `import`, `GRANT INSERT`, `BOARD_GRANT_TRELLO_IMPORT=on`, surcouche, `jwt-public` et `import`, sans recréer aucun service en place.
2. **Pilote `s3` ou `local`** (Q1 du plan d'attachment) et clé IAM distincte.
3. **Gateway** : non construite par DC (lots en cours, aucun secret) ; elle aura son image à sa séance.
4. **Mineurs 1, 2 et 4 d'attachment T4** (décision de Paul) : le commit gelé doit les contenir ; `go-attachment-t4.sh` exige `MINEURS_T4=LEVES` dans `docs/reviews`. Chaque image porte les étiquettes `taskora.commit` et `org.opencontainers.image.revision` (porte de `go-attachment-t4.sh`).
5. **Un seul commit pour toutes les portes** : les go d'attachment T4 (`REPETITION_ATTACHMENT_T4_COMMIT`) et d'import T1 (`REPETITION_IMPORT_T1_COMMIT`, code identique) exigent leur répétition sur le code déployé : rejouer ces répétitions et celle du DC sur le même commit gelé.

## 10. Rejouer la version finale

Quand toutes les corrections sont dans `main` : lancer le workflow `rehearsal-deploiement-commun` à la main avec `commit=<c>`, puis écrire le compte rendu `docs/reviews/<date>-repetition-deploiement-commun.md` avec la ligne `REPETITION_DC=REUSSIE <c>`. Seul le commit change. Les scripts ne sont à reprendre que si une correction ajoute un service, une variable, un droit, une migration non additive ou change une sonde.
