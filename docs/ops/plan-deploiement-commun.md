# Plan — déploiement commun (DC) : images et secrets des tranches restantes, rien de routé

Auteur : Manuel (DevOps), 27/12/2026. Statut : **plan et scripts, rien n'est lancé en production**. Références : [enchaînement des bascules](plan-enchainement-bascules.md), sections « Besoins du déploiement commun » des plans de notification T3, d'attachment T1 à T4 et d'import T1, [decisions.md](../specs/decisions.md) (23 au 27/12).

Scripts : [`dc-variables.sh`](scripts/dc-variables.sh), [`dc-construire.sh`](scripts/dc-construire.sh), [`dc-precontrole.sh`](scripts/dc-precontrole.sh), [`dc-deployer.sh`](scripts/dc-deployer.sh), [`dc-retour.sh`](scripts/dc-retour.sh) (fonctions : `commun-dc.sh`). Répétition : [`rehearsal-deploiement-commun.sh`](scripts/rehearsal-deploiement-commun.sh), workflow `rehearsal-deploiement-commun`.

## 1. État de départ (à la date du plan, non relu en production)

Checkout `/Users/macos/Sites/TrelloScoplan` à `a2b018a` ; images d'identity, board, web et notification construites entre le 16 et le 24/12 ; board T1 à T5 et notification T1, T2 routées ; `TRASH_PURGE_OWNER=board`. `dc-precontrole.sh` revérifie tout : un écart est rouge.

## 2. Écart entre `a2b018a` et le commit à déployer, service par service

| Service | Ce qui change (compose) | Image | DC fait | Coupure attendue |
|---|---|---|---|---|
| `database` | 4 variables lues par l'init (`IMPORT_DB_PASSWORD`, `BOARD_GRANT_TRELLO_IMPORT`, `ATTACHMENT_GRANT_TRELLO_FILES`) | inchangée (digest) | **non recréée** | aucune |
| `converter` | rien (`attachment` le joint par le réseau `converter`) | inchangée | non recréé | aucune |
| `db-init` | mêmes variables, nouveau script d'init | inchangée | joué une fois, conteneur jetable | aucune |
| `api` | 2 secrets de board en plus de l'ancien | nouvelle (second secret accepté) | recréé | Symfony : `/api` non basculé, `/uploads` |
| `web` | clés `IMPORT_T1/T2_UPSTREAM` | nouvelle (emplacements internes, import T1 et T2) | recréé ; fichier d'amonts complété à `api:80` | tout le site, quelques secondes |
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

Import T2 (avec-import) : `attachment`, compte neuf, reçoit en plus `SELECT (description, cover_attachment_id)` et `UPDATE (description, cover_attachment_id, cover)` sur `taskora.card`, `SELECT (id, card_id, content)` et `UPDATE (content)` sur `taskora.comment`. Ce droit ne gêne ni Symfony ni board avant la bascule : un `GRANT` ne vise que le compte nommé (ni celui de Symfony ni celui de board ne changent), ne touche ni au schéma ni aux données, et le seul code qui écrit avec lui est `/internal/imports/files`, qu'import-service n'appelle que pour les requêtes routées par `IMPORT_T2_UPSTREAM` (à `api:80`).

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
| `ATTACHMENT_GRANT_TRELLO_FILES` | `on` | avec-import |
| `AWS_S3_BUCKET`, `AWS_S3_REGION`, `AWS_S3_ENDPOINT`, `AWS_S3_PREFIX`, `AWS_S3_PUBLIC_URL` | **à la main**, mêmes valeurs que `backend/.env` (une valeur vide là-bas peut rester absente) | s3 |
| `ATTACHMENT_AWS_ACCESS_KEY_ID`, `ATTACHMENT_AWS_SECRET_ACCESS_KEY` | **à la main**, clé distincte de celle d'`api` : `GetObject`, `PutObject`, `DeleteObject` sur `<bucket>/<préfixe>*`, `ListBucket` limité au préfixe | s3 |

`INTERNAL_SECRET_BOARD_TO_NOTIFICATION` existe normalement déjà (notification l'exige au démarrage depuis T0) : il est gardé. S'il porte la valeur d'exemple, le pré-contrôle le refuse : remplacer la ligne à la main.

Ces lignes sont sans effet sur la pile d'avant DC (l'ancien compose ne les transmet pas à `board` ni à `api`). `VAPID` reste en place.

**`COMPOSE_FILE` : ne pas y toucher avant DC.** Les nouvelles surcouches n'existent pas à `a2b018a` : les commandes compose de la production échoueraient. `dc-deployer.sh` la pose pour ses propres commandes et affiche à la fin la ligne à écrire (`...:docker-compose.attachment-<s3|local>.yml[:docker-compose.import-egress.yml]`). À écrire avant toute autre commande compose.

## 4. Commandes, dans l'ordre

Préalable : le correctif « corps lu avant l'authentification » (PR #109, `correctif-corps.sh nginx` puis `board`) est posé en production. Le commit gelé est dans `main`, répété (§10), et contient #107 (`7a00ffd`), #110 (multipart de notification coupé) et la limite de 2 Mo de `frontend/nginx.conf` (#109) : `dc-precontrole.sh` refuse tout autre commit.

Tout se colle dans l'application **Terminal** du Mac (zsh), et nulle part ailleurs : `dc-deployer.sh` demande de taper `OUI` au clavier et s'arrête sans terminal. Coller **un bloc à la fois**, dans la même fenêtre, et attendre la fin. Si ce qui s'affiche n'est pas ce qui est annoncé, s'arrêter. Les blocs sont écrits pour `s3 avec-import` : si le pilote de `backend/.env` est `local`, remplacer `s3` par `local` dans les trois commandes qui le portent.

**4.1** Récupérer le dépôt. À voir : aucune erreur (rien, ou les branches mises à jour).

```bash
git -C /Users/macos/Sites/TrelloScoplan fetch origin
```

**4.2** Créer le worktree des scripts, jamais le checkout de production. À voir : `HEAD is now at …`. S'il existe déjà (`already exists`), le mettre à jour avec `git -C /Users/macos/Sites/wt-dc-go checkout --detach origin/main`.

```bash
git -C /Users/macos/Sites/TrelloScoplan worktree add --detach /Users/macos/Sites/wt-dc-go origin/main
```

**4.3** Lire le commit gelé dans le compte rendu. À voir : `commit` suivi de 40 caractères. Rien après `commit` : le compte rendu manque, s'arrêter. À recoller si le terminal est fermé.

```bash
C=$(sed -n 's/^REPETITION_DC=REUSSIE //p' /Users/macos/Sites/wt-dc-go/docs/reviews/*repetition-deploiement-commun*.md | tail -n 1); echo "commit $C"
```

**4.4** Variables du `.env` racine (§3). À voir : des lignes `ajouté : …`, aucune valeur, pas de ligne `REFUS`, puis `COMPOSE_FILE : ne pas le modifier maintenant`. En `s3`, poser ensuite à la main les variables `AWS_S3_*` et `ATTACHMENT_AWS_*` listées.

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/dc-variables.sh s3 avec-import
```

**4.5** Mémoire de Docker (§8). À voir : un nombre d'au moins `9932111872` (9472 Mio). En dessous : allouer 10 Gio dans Docker Desktop (Settings, Resources), ce qui redémarre Docker. Noter l'heure : le redémarrage est voulu, et se déclare avant le bloc 4.7 en tapant, dans la même fenêtre de Terminal, `export REDEMARRAGE_VOULU="AAAA-MM-JJ HH:MM"` avec l'heure réelle du Mac (deux heures au plus, séparées par une virgule : Mac, puis Docker). La variable doit être **exportée** : posée sans `export`, les scripts ne la voient pas. Puis contrôles verts et court essai, sans attente ; `unset REDEMARRAGE_VOULU` après le déploiement. Sans redémarrage voulu, ne rien poser.

```bash
docker info --format '{{.MemTotal}}'
```

**4.6** Construire les images, 15 à 30 min sans coupure ; aucun conteneur n'est touché. À voir à la fin : `IMAGES CONSTRUITES pour …, rien n'est recréé`.

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/dc-construire.sh "$C"
```

**4.7** Pré-contrôle, lecture seule. À voir à la fin : `PRE-CONTROLE DC VERT`. Une ligne `ROUGE` : ne pas déployer.

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/dc-precontrole.sh "$C" s3 avec-import
```

**4.8** Déployer. À voir : `Tapez OUI` deux fois (trois en `local`), les lignes `== étape … faite`, puis `DEPLOIEMENT COMMUN TERMINE`. Faire aussitôt ce que la fin du script demande (ligne `COMPOSE_FILE` du `.env`). Sur un rouge, le retour part seul et doit finir par `RETOUR COMPLET`.

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/dc-deployer.sh "$C" s3 avec-import
```

**4.9** Retour arrière, seulement si nécessaire et tant qu'aucune tranche n'est basculée. À voir à la fin : `RETOUR COMPLET`. `RETOUR PARTIEL` : lire les lignes `ROUGE`, puis relancer le même bloc.

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/dc-retour.sh
```

`dc-deployer.sh` exige dans `docs/reviews/*repetition-deploiement-commun*.md` la ligne `REPETITION_DC=REUSSIE <c complet>` (dispense : `SANS_REPETITION=1`).

## 5. Ordre exact du déploiement

1. Pré-contrôle ; accords (coupures ; sortie Internet d'import ; ACL du volume en local).
2. Sauvegarde complète **prouvée restaurable** (MariaDB jetable de la même image, sans réseau, sans port ni volume, données en mémoire bornées : tmpfs de 512 Mio plus 3 fois les tables, mémoire du conteneur 768 Mio de plus, refus au-delà de 3072 Mio ; tables et nombres de lignes comparés ; conteneur retiré). Les lignes sont comptées avant et après la sauvegarde : une table immobile doit être identique, une table écrite entre-temps doit rester entre les deux comptes ; sinon 3 essais, puis arrêt. Puis surcouche de board et `default.conf` de web (correctif #109) ; étiquettes `avant-dc` des 5 images remplacées ; relevé des amonts, de la base et du convertisseur ; référence `verify` de board.
3. Checkout sur `<c>` (`.env`, `backend/.env` et fichiers non suivis conservés).
4. `db-init` (comptes `attachment`, `import` ; droits des fichiers Trello avec-import) ; `GRANT` de board (avec-import).
5. `jwt-public`, `uploads-acl` (local), `attachment` ; **`storage-check`** (écrit, relit, supprime un objet de contrôle) ; 401 sans jeton.
6. `import` (avec-import) ; 401.
7. `notification`, puis `api`, puis `web`, puis `identity`. La nouvelle image de web reprend le fichier d'amonts sans changer une valeur et y ajoute quatre clés : `IMPORT_T1/T2_UPSTREAM=api:80`, `API_GATEWAY_UPSTREAM=legacy`, `GATEWAY_LOGIN_LIMIT=off`. **La gateway n'est ni démarrée ni routée** (contrôlé).
8. Sondes de l'adresse fixe, sans écriture, **avant** board : notifications (400) et stockage (400, 400, 404, 401) vers Symfony, le service et `web:8088`.
9. `board` : 1024 Mio et tas à 60 %, adresses fixes, secrets. Puis les relais d'import T2 sur `web:8088`, sans écriture : `/internal/imports/files` et `/internal/imports/trello/<id>/abandon` rendent 401 sans secret et, avec-import, 400 avec le secret d'import.
10. Contrôles complets : santé, 0 redémarrage, base non recréée, droits, `verify` de board, outbox vide, 0 `ERROR` ; une requête sans jeton au corps annoncé de plusieurs Mo rend **401 sur `board:8080` et 413 de l'extérieur** (#107 et la limite de l'image remplacent le correctif à chaud) ; `dc-fin.txt` (lu par la porte de T3).

Écart avec le plan d'import (« board puis web ») : board passe en dernier, parce que les adresses `web:8088` de T3 et T4 doivent exister avant qu'il les appelle. Rien n'est routé vers import : l'ordre est sans effet pour lui.

## 6. Reprise et retour

- **Reprise** : après un arrêt brutal, relancer la même commande `dc-deployer.sh` ; l'étape atteinte est dans `~/taskora-backups/deploiement-commun/dc-etat.txt`.
- **Rouge, Ctrl-C, terminal fermé** : `dc-retour.sh` est lancé seul, non interruptible. Un Ctrl-C pendant `git checkout` ou `docker compose up` les laisse finir avant le retour.
- **MariaDB jetable resté** (`kill -9`, coupure) : il garde une copie de la base. `dc-precontrole.sh` le signale en rouge ; `dc-retour.sh` le retire (nom exact `taskora-dc-restauration` et étiquette `taskora.dc-restauration`), même quand il n'y a rien d'autre à revenir.
- **Ordre du retour** : `attachment` et `import` retirés ; checkout d'avant ; **board d'abord, avec la surcouche du correctif** ; puis `web`, `api`, `identity`, `notification`. Si board ne revient pas : retour partiel, `api` et `web` gardent leurs nouvelles images.
- **web** : l'ancienne image refuse un fichier d'amonts à clés inconnues. Seules les quatre lignes ajoutées sont retirées ([§8.4 de l'ordre de travail G1](../specs/phase-7-gateway-workorder-g1.md), **jamais `init --from-env`**), et l'ancienne image doit relire les amonts d'avant, sinon web n'est pas recréé. La limite nginx du correctif est ensuite **rejouée** dans le conteneur recréé (fichier déjà bon : `nginx -t` et rechargement quand même).
- **« RETOUR COMPLET »** n'est annoncé que si le corps annoncé sans jeton rend 401 sur `board:8080` et 413 de l'extérieur.
- **web arrêté** : les amonts sont lus dans le volume par un conteneur jetable ; illisibles là aussi, le retour refuse sans rien toucher.
- **Retour à la demande** : `bash docs/ops/scripts/dc-retour.sh`, tant qu'aucune tranche n'est basculée (refusé sinon). Restent en place, sans effet : schémas et comptes `attachment` et `import`, droits d'`attachment` sur `card` et `comment` (le service est retiré), droit `INSERT` de board, les relais d'import T2 disparaissant avec l'image de web, `board.import_receipt`, ACL, variables du `.env`.
- La sauvegarde n'est jamais restaurée sur la base en service par les scripts.

## 7. Interdits après DC

- Toute image d'`api` ou de `web` antérieure tant que `board` a les nouveaux secrets (401 : envois perdus ; 404 : blocage).
- Remettre à la main une ancienne image de `web` sans suivre le §8.4 de G1 (quatre clés à retirer, jamais `init --from-env`) ni rejouer la limite de 2 Mo.
- `correctif-corps.sh` : sans objet après DC (le commit déployé porte les corrections).
- `docker compose up` sans `--no-deps` et sans nom de service ; `down -v`.
- Retirer une surcouche de `COMPOSE_FILE` (sortie push, stockage, Trello).
- `db-init` sans `BOARD_GRANT_COMMENT_FILES=on` ni, après import, `BOARD_GRANT_TRELLO_IMPORT=on` et `ATTACHMENT_GRANT_TRELLO_FILES=on`.
- La nouvelle image de board avec une limite inférieure à 1024 Mio.
- Le profil `gateway` : sa mise en service a sa propre séance.

## 8. Ressources et durée

- **Mémoire de Docker** : avec import **9472 Mio au moins (allouer 10 Gio)**, sans import 7168 Mio. Au 27/12, Docker en avait 7835 (plan d'import) : **avec import, augmenter l'allocation avant de construire** (le changement redémarre Docker : redémarrage voulu, à déclarer par `export REDEMARRAGE_VOULU="AAAA-MM-JJ HH:MM"` (bloc 4.5), puis contrôles verts et court essai, sans attente). `dc-construire.sh` prévient ; `dc-precontrole.sh` refuse. Limites : board 1024, identity 768, notification 512, attachment 1024, import 1536 Mio. La preuve de restauration ajoute un MariaDB dont les données tiennent en mémoire, le temps de la comparaison.
- **Disque** : au moins 15 Gio libres avant construction, 5 Gio avant déploiement (contrôlés). Mesures : voir le compte rendu de répétition.
- **Mesuré en répétition sur le commit gelé `16946a8`** (runner GitHub, déploiement complet sous environ 5 requêtes par seconde), run [52306612641](https://github.com/HajaTahiriniaina/taskora/actions/runs/52306612641), [compte rendu](../reviews/2026-12-28-repetition-deploiement-commun.md) :

| | s3, avec import | local, sans import |
|---|---|---|
| page | 0,7 s | 0,7 s |
| `/api/health` (Symfony) | 0,7 s | 0,5 s |
| `/api/boards` | 7,4 s | 4,5 s |
| `/api/me` | 10,7 s | 6,9 s |
| `/api/notifications/unread-count` | 6,0 s | 3,6 s |
| écriture d'un commentaire | 7,4 s (8 refus sur 157) | 5,2 s (5 sur 110) |
| déploiement, portes et contrôles | 129 s | 78 s |
| cycle panne puis retour | 27 à 169 s | 21 à 133 s |

  Plus longue coupure par route ; prévoir une dizaine de secondes au pire (`/api/me`). Construction : 66 à 97 s, cache chaud, donc optimiste.
- **Réponse 400 isolée** sur `/api/notifications/unread-count` vue une fois (stockage local), cause non établie. Non revue sur le commit gelé. La répétition garde désormais le journal de web avant et après sa recréation, l'heure et le corps de chaque réponse inattendue (artefact `mesures/`).
- **Durée sur le Mac** (non mesurée) : la construction à froid est la partie longue (prévoir 15 à 30 min, sans coupure) ; le déploiement, quelques minutes.

## 9. Points tranchés et à trancher

1. **Sortie Internet d'import** : **accordée par l'utilisateur** (28/12). La variante `avec-import` est la principale ; `sans-import` reste écrite et répétée.
2. **Pilote `s3` ou `local`** (Q1 du plan d'attachment) et clé IAM distincte.
3. **Gateway** : dans `main`, inactive. DC ne la construit pas, ne la démarre pas et ne lui route rien ; elle aura son image à sa séance.
4. **Attachment T4** : les mineurs sont dans `main` (PR #106). `go-attachment-t4.sh` attend `REPETITION_ATTACHMENT_T4_COMMIT=<commit>` ; l'étiquette `org.opencontainers.image.revision` (`SOURCE_REVISION` de `dc-construire.sh`) doit valoir ce commit gelé.
5. **Un seul commit pour toutes les portes** (§10).

## 10. Commit gelé : répétitions à rejouer

Geler `<c>` = la tête de `main` une fois fusionnées toutes les corrections **et les PR de scripts de bascule** (#99, #101, #102). Ce que chaque porte exige :

| Porte | Ligne attendue dans `docs/reviews` | Lien au commit |
|---|---|---|
| DC (`dc-deployer.sh`) | `REPETITION_DC=REUSSIE <c>` | exact |
| attachment T4 | `REPETITION_ATTACHMENT_T4=REUSSIE` et `REPETITION_ATTACHMENT_T4_COMMIT=<c>` | exact, comparé à la révision de l'image déployée |
| import T1 | `REPETITION_IMPORT_T1=REUSSIE` et `REPETITION_IMPORT_T1_COMMIT=<c>` | même code : `services/board-service`, `services/import-service`, `services/pom.xml`, `frontend`, `backend`, `docker-compose.yml` |
| notification T3, attachment T1 à T3 | `REPETITION_T3=REUSSIE`, `REPETITION_ATTACHMENT_T<n>=REUSSIE` | aucun |

- **DC** : lancer le workflow `rehearsal-deploiement-commun` à la main avec `commit=<c>`, puis écrire `docs/reviews/<date>-repetition-deploiement-commun.md` avec la ligne ci-dessus (40 caractères).
- **Attachment T4 et import T1** : `rehearsal-attachment-t24` et `rehearsal-import-t1` n'ont pas d'entrée « commit » : ils jouent la tête de la branche choisie. Les lancer tant que `main` est à `<c>`.
- **Un commit qui ne change ensuite que `docs/`** (les comptes rendus) n'invalide rien, **à condition de déployer `<c>` et non ce commit** (bloc 4.3). Si le commit déployé changeait, les portes du DC et d'attachment T4 seraient à rejouer ; celle d'import T1 tiendrait tant que ses chemins ne bougent pas.
- Les scripts de DC ne sont à reprendre que si une correction ajoute un service, une variable, un droit, une migration non additive ou change une sonde.
