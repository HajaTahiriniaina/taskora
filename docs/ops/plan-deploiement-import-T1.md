# Plan de déploiement et de bascule — import-service T1 (import d'un export Trello)

Auteur : Manuel (DevOps), 24/12/2026. Statut : **plan, rien n'est lancé**. Références : [ordre de travail T1](../specs/phase-6-import-workorder-t1.md) §9, [cadrage](../specs/phase-6-import-cadrage.md) §7, §8, [enchaînement des bascules](plan-enchainement-bascules.md), D-SURV-ESSAI dans [decisions.md](../specs/decisions.md).

Scripts : [`go-import-t1.sh`](scripts/go-import-t1.sh), [`check-import-t1.sh`](scripts/check-import-t1.sh) ; répétition : [`rehearsal-import-t1.sh`](scripts/rehearsal-import-t1.sh) (workflow `rehearsal-import-t1`, compte rendu dans `docs/reviews/`).

## 1. Effets

Une seule clé change : `IMPORT_T1_UPSTREAM`, de `api:80` à `import:8080`. Aucun conteneur n'est recréé (rechargement de nginx).

| Route | Avant | Après |
|---|---|---|
| `POST /api/import/trello` | Symfony | import-service, tableau écrit par board-service |
| `POST /api/import/trello/check` | Symfony | import-service, qui appelle `api.trello.com` |
| `GET`, `DELETE /api/boards/{id}/trello-files`, `POST …/transfer`, `…/retry` | Symfony | **Symfony** (T2, non basculée) |

Différences visibles : un seul import à la fois (un second attend 20 s puis reçoit 503 « Un autre import est en cours. Réessayez dans une minute. ») ; les exports mal formés que Symfony refusait par une erreur 500 reçoivent un 400 (écarts EI2, EI3, EI7).

### Imports et transferts en cours au moment de la bascule
- **Import en cours** : nginx recharge sans couper. Les anciens processus finissent leurs requêtes avec l'ancien amont : un envoi commencé avant la bascule est traité en entier par Symfony ; les suivants vont à import-service. Rien n'est envoyé deux fois (le front ne rejoue pas). La répétition le joue avec un envoi lent et des imports en boucle.
- **Retour arrière** : même règle en sens inverse ; un import parti vers import-service se termine chez lui et le tableau est créé.
- **Transfert de fichiers en cours** : ses routes ne suivent pas cette clé, il reste servi par Symfony, sans interruption. Les fichiers d'un tableau importé par import-service sont inscrits « en attente » dans la même table `trello_import_file`, et Symfony les copie ensuite comme avant (joué en répétition, RB3 : copie complète, pièces jointes sur les cartes, contenu relu).

## 2. Besoins du déploiement commun (DC)

Le DC pose tout, sans rien router. `go-import-t1.sh` refuse de basculer tant qu'un de ces points manque.

### Avant tout : deux conditions
1. **Mémoire allouée à Docker : 9472 Mio au moins (allouer 10 Gio).** Limites de la pile entière : identity 768, board 1024, notification 512, attachment 1024, import 1536 ; 2048 pour database, api, web et converter (sans limite, estimation) ; les deux `verify` 1536 + 1024. Le 27/12, Docker en a 7835 (7,65 Gio) sur une machine de 16 Gio. Changer l'allocation redémarre Docker : redémarrage voulu, à déclarer avant le contrôle suivant par `export REDEMARRAGE_VOULU="AAAA-MM-JJ HH:MM"` (heure du Mac), dans la même fenêtre de Terminal ; la variable doit être exportée, sinon les scripts ne la voient pas, puis contrôles verts et court essai, sans attente. Les autres projets Docker de la machine ne sont pas comptés.
2. **Accord de l'utilisateur sur l'accès Internet d'`import`** (question ci-dessous), **avant de créer le conteneur** : la surcouche `import-egress` attache la sortie dès sa création. Le script du DC ne doit créer `import` que sur accord explicite, et proposer sinon le DC sans import. La mémoire est contrôlée par lui aussi.

### Ordre du DC
| Rang | Avec import (accord donné) | Sans import (accord refusé ou pas encore donné) |
|---|---|---|
| 0 | mémoire de Docker, accord consigné | mémoire de Docker |
| 1 | `.env` : toutes les variables ci-dessous | `.env` : les deux `INTERNAL_SECRET_IMPORT_*` seulement ; **ni** `IMPORT_DB_PASSWORD`, **ni** `BOARD_GRANT_TRELLO_IMPORT`, **ni** `docker-compose.import-egress.yml` dans `COMPOSE_FILE`, **ni** `import` dans `COMPOSE_PROFILES` |
| 2 | sauvegarde, étiquettes de retour | idem |
| 3 | compte et schéma `import`, `GRANT INSERT` à board | rien |
| 4 | `board` (image et 1024 Mio), puis `web` | idem |
| 5 | `jwt-public`, puis `import` | `jwt-public` si une autre tranche l'exige ; aucun `import` |

Sans import, `IMPORT_T1_UPSTREAM` et `IMPORT_T2_UPSTREAM` restent à `api:80` : Symfony importe comme aujourd'hui, et les autres tranches ne sont pas retardées. Poser dès ce DC le secret `INTERNAL_SECRET_IMPORT_TO_BOARD` évite de recréer `board` plus tard. Après l'accord : `IMPORT_DB_PASSWORD`, `BOARD_GRANT_TRELLO_IMPORT=on`, surcouche dans `COMPOSE_FILE`, rangs 3 et 5 ; aucun service en place n'est recréé. Cet ajout différé n'est pas répété en tant que tel (la répétition crée `import` après les autres, d'abord sans sortie).

Les images du DC sont construites depuis le checkout déployé, au commit de la répétition (ou au même code, §3).

### Variables du `.env` racine (posées par l'utilisateur seul)
| Variable | Valeur |
|---|---|
| `IMPORT_DB_PASSWORD` | secret, distinct de tous les autres |
| `INTERNAL_SECRET_IMPORT_TO_BOARD` | secret, 32 caractères au moins, distinct ; lu par `import` et `board` |
| `INTERNAL_SECRET_IMPORT_TO_ATTACHMENT` | secret, 32 caractères au moins, distinct ; sans lui `import` refuse de démarrer (utilisé en T2) |
| `BOARD_GRANT_TRELLO_IMPORT` | `on`, **à laisser** : tout rejeu de `db-init` sans lui retire le droit |
| `COMPOSE_FILE` | ajouter `docker-compose.import-egress.yml` à la liste, sans retirer les surcouches déjà présentes |
| `IMPORT_T1_UPSTREAM` | absente ou `api:80` au DC ; `import:8080` après la bascule |

`IMPORT_ROUTING_MARKER` reste absent (`off`). `api` ne reçoit aucun secret d'import. Une valeur aléatoire : `openssl rand -hex 32` (une par secret, dans le `.env` seulement, jamais dans une conversation).

### Base de données
- Sauvegarde complète avant toute écriture.
- Schéma et compte `import` (droits d'I-ADR-2 : `trello_import_file` `SELECT`, `DELETE`, `UPDATE (status, error, attachment_id)` ; `SELECT` par colonne sur `board`, `board_member`, `user` ; tout sur le schéma `import`). La table `import.file_claim` est créée par le service à son premier démarrage.
- **`GRANT INSERT ON taskora.trello_import_file TO 'board'@'%'`**, additif. Piège : un `db-init` complet fait `REVOKE` puis `GRANT` sur chaque compte pendant que les services tournent. Pour créer le compte `import` sans toucher aux autres : `docker compose run --rm --no-deps -e BOARD_DB_PASSWORD= -e ATTACHMENT_DB_PASSWORD= -e NOTIFICATION_DB_PASSWORD= db-init` (le compte `identity` est tout de même réécrit à l'identique), puis le `GRANT` seul. C'est ce que joue la répétition. Si le DC rejoue `db-init` complet, il doit recevoir `BOARD_GRANT_COMMENT_FILES=on` **et** `BOARD_GRANT_TRELLO_IMPORT=on`.
- board applique sa migration `V3` (`board.import_receipt`) à son démarrage.

### Images et ordre
1. `board` : nouvelle image (tas à 60 %) **et** `mem_limit` 1024 Mio ensemble, avant `web`. Jamais la nouvelle image avec 768 Mio.
2. `web` : emplacements d'import, relais `POST /internal/imports/trello` sur 8088, clés `IMPORT_*` ajoutées au fichier d'amonts à `api:80`.
3. `jwt-public`, puis `import` (nouvelle image, 1536 Mio, profil `import`).
- Retour d'image : étiquettes posées avant recréation. Une image de `web` antérieure refuse le fichier d'amonts complété : reprise par `taskora-upstream init --from-env`, avec un `.env` reflétant les amonts en service.

### Accès Internet vers Trello : accord à demander à l'utilisateur
- **Pourquoi** : « Vérifier mes identifiants » appelle `api.trello.com`. Sans sortie, la route répond 502 après la bascule. L'import d'un fichier JSON n'en a pas besoin.
- **Portée réelle** : la surcouche attache `import` à un réseau Docker non interne. Le conteneur peut alors joindre **tout Internet**, sur tous les ports, ainsi que ce que la machine hôte rend accessible à un conteneur (hôte, réseau local). Compose ne filtre pas par domaine. La limite à `trello.com` et `api.trello.com`, en HTTPS et vers des adresses publiques seulement, est dans le code du service ; elle protège des données forgées, pas d'un service compromis. Seul `import` est sur ce réseau, aucun port n'est publié.
- **Question** : « Acceptez-vous qu'import-service ait accès à Internet, pour appeler Trello ? » Sans accord : DC sans import, et T1 n'est pas basculée (`/check` suit la même clé que l'import).

## 3. Pré-contrôles (dans `go-import-t1.sh`, avant toute commutation)
0. Mémoire allouée à Docker (`docker info`) : 9472 Mio au moins ; illisible ou insuffisante : arrêt.
1. `precontrole.sh` (services, redémarrages, disque, 24 h sans redémarrage de Docker, ou redémarrage voulu déclaré par `export REDEMARRAGE_VOULU="AAAA-MM-JJ HH:MM"`) et `import` sain.
2. Amonts : identity et board T1 à T5 basculées, `IMPORT_T1` et `IMPORT_T2` sur `api:80`. Les autres clés (notification, pièces jointes) ne sont pas imposées : l'import en est indépendant ; elles sont comparées avant et après.
3. Compte rendu de répétition (`REPETITION_IMPORT_T1=REUSSIE` et `REPETITION_IMPORT_T1_COMMIT=<sha complet>`) : au commit indiqué, `services/board-service`, `services/import-service`, `services/pom.xml`, `frontend/`, `backend/` et `docker-compose.yml` sont identiques à ceux du checkout déployé, sans rien de non commité. Sinon, rejouer la répétition (workflow relancé par ces chemins sur les PR et sur `main`, ou à la demande). La porte compare le code du checkout, pas le contenu des images.
4. board à 1024 Mio et tas à 60 %, `import` à 1536 Mio, droits exacts, `board.import_receipt`, `BOARD_GRANT_TRELLO_IMPORT=on`, 401 sans jeton et sans secret, secret d'import accepté par board (requête refusée en 400, rien d'écrit).
5. Réseau de sortie attaché, présent dans `COMPOSE_FILE`, ouverture TCP vers `api.trello.com:443` (aucune donnée envoyée).
6. Dernière heure (au plus, depuis la dernière recréation de web, board ou import) : 0 × 5xx, 0 `ERROR`, `FAILED=0`, `verify` de board vert. Seuls les 503 « import en cours » sont admis, affichés à part, sauf import bloqué (§7).

Règle non vérifiable par le script : la tranche précédente est conforme (essai réel et `check` complet) et aucune autre bascule n'est en cours.

## 4. Bascule
```
DRY=1 bash docs/ops/scripts/go-import-t1.sh   # portes seules
bash docs/ops/scripts/go-import-t1.sh         # sauvegarde, références, bascule, contrôles à chaud
```
Un contrôle rouge, un Ctrl-C ou la fermeture du terminal après la commutation remet `api:80`. Références et sauvegarde dans `~/taskora-backups/bascule-import/`. Ensuite, l'utilisateur pose `IMPORT_T1_UPSTREAM=import:8080` dans le `.env`.

## 5. Essai réel et conformité
Quatre gestes, dans l'application, avec un compte de recette. Sur la page des tableaux, « Importer depuis Trello » ouvre la fenêtre ; la case « Copier les pièces jointes dans Taskora » y est cochée par défaut.
1. importer un petit export Trello : choisir le fichier, **décocher** la case, « Importer » ;
2. ouvrir le tableau créé (il s'ouvre après l'import) ;
3. rouvrir la fenêtre, choisir un fichier qui doit être refusé (un fichier `.json` contenant `{}`), **décocher à nouveau**, « Importer » : le message « Ce fichier n'est pas un export JSON de tableau Trello. » s'affiche ;
4. faux identifiants : dans la même fenêtre, choisir l'export, laisser la case cochée (la recocher si elle est restée décochée), clé = 32 fois `0`, jeton = 64 fois `0`, « Importer ». Attendu : « Trello a refusé la clé ou le jeton (expiré ou révoqué ?)… » (422), rien d'importé, pas de 502. C'est la preuve que la sortie vers Trello fonctionne à travers le service.

Puis `bash docs/ops/scripts/check-import-t1.sh essai` : code 0 conforme, 2 essai incomplet, 1 non conforme (la commande de retour est affichée). La preuve que l'import est passé par import-service est son reçu dans `board.import_receipt` ; le « tableau ouvert » doit être un tableau nommé par un reçu depuis T0.

Aucun vrai identifiant Trello n'est nécessaire à l'essai. Le transfert des fichiers n'en fait pas partie (T2).

## 6. Données écrites et retour arrière

| Écrit par | Quoi |
|---|---|
| le DC | compte et schéma `import`, table `import.file_claim`, droit `INSERT` de board, table `board.import_receipt` |
| le go | sauvegarde et références hors base ; rien en base |
| chaque import par import-service | un tableau ordinaire (tableau, membres, étiquettes, listes, cartes, checklists, commentaires, historique), les lignes `trello_import_file` en attente, un reçu dans `board.import_receipt`, un événement `BoardCreated` retenu (`HELD`, jamais envoyé) |

Retour arrière : `docker compose exec -T web taskora-upstream set IMPORT_T1_UPSTREAM=api:80`, puis le `.env`. **Un tableau importé reste** : c'est un tableau comme les autres, lu et modifiable sans import-service ; le supprimer se fait dans l'application (corbeille). Ses fichiers en attente restent transférables par Symfony. Le droit de board, la table `board.import_receipt` et le service `import` restent en place, sans effet.

Sortie réseau à retirer (si l'accord est repris) : après le retour, retirer la surcouche de `COMPOSE_FILE` puis recréer `import` seul (`docker compose --profile import up -d --no-deps import`).

## 7. Pannes

| Panne | Effet | Geste |
|---|---|---|
| `import` arrêté, T1 basculée | import et « Vérifier » : 502 ; rien d'écrit ; le reste de l'application marche | retour à `api:80` |
| `board` arrêté, T1 basculée | import : 500 ; rien d'écrit | retour à `api:80` : Symfony importe sans board (la lecture des tableaux reste celle de board) |
| réponse de board perdue | import-service rejoue une fois avec la même clé : un seul tableau (tests d'intégration ; non joué en répétition) | aucun |
| Trello injoignable | « Vérifier » : 502 ; l'import de fichier marche | attendre |
| second import pendant un import en cours | 503 après 20 s, « Un autre import est en cours » ; rien d'écrit | aucun : compté à part, reconnu à la route exacte, au corps de 69 octets et à la durée d'au moins 20 s. Le contrôle après bascule est rouge (import bloqué) au-delà de 3 de ces 503 en une heure, ou si aucun 201 ni 400 de l'import ne suit le dernier ; avant de juger ce second cas, il relit le journal jusqu'à 300 s (`IMPORT_ATTENTE_S`) le temps que l'import en cours finisse. Les autres scripts de bascule (board, notification, pièces jointes) retranchent ces 503 de la même façon. Tout autre 503 reste rouge (un board arrêté donne 500 sur l'import, 502 ailleurs) |
