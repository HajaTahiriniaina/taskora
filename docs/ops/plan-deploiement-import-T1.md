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
- **Transfert de fichiers en cours** : ses routes ne suivent pas cette clé, il reste servi par Symfony, sans interruption. Les fichiers d'un tableau importé par import-service sont inscrits « en attente » dans la même table `trello_import_file`, et Symfony les copie ensuite comme avant.

## 2. Besoins du déploiement commun (DC)

Le DC pose tout, sans rien router. `go-import-t1.sh` refuse de basculer tant qu'un de ces points manque.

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
- Mémoire de la machine : `import` 1536 Mio et `board` 1024 Mio de limites. Vérifier avant le DC que la mémoire allouée à Docker les supporte avec le reste de la pile.
- Retour d'image : étiquettes posées avant recréation. Une image de `web` antérieure refuse le fichier d'amonts complété : reprise par `taskora-upstream init --from-env`, avec un `.env` reflétant les amonts en service.

### Accès Internet vers Trello : accord à demander à l'utilisateur
- **Pourquoi** : « Vérifier mes identifiants » appelle `api.trello.com`. Sans sortie, la route répond 502 après la bascule. L'import d'un fichier JSON n'en a pas besoin.
- **Portée réelle** : la surcouche attache `import` à un réseau Docker non interne. Le conteneur peut alors joindre **tout Internet**, sur tous les ports, ainsi que ce que la machine hôte rend accessible à un conteneur (hôte, réseau local). Compose ne filtre pas par domaine. La limite à `trello.com` et `api.trello.com`, en HTTPS et vers des adresses publiques seulement, est dans le code du service ; elle protège des données forgées, pas d'un service compromis. Seul `import` est sur ce réseau, aucun port n'est publié.
- **Question** : « Acceptez-vous qu'import-service ait accès à Internet, pour appeler Trello ? » Sans accord : ne pas basculer T1 (`/check` suit la même clé que l'import).

## 3. Pré-contrôles (dans `go-import-t1.sh`, avant toute commutation)
1. `precontrole.sh` (services, redémarrages, disque, 24 h sans redémarrage de Docker) et `import` sain.
2. Amonts : identity et board T1 à T5 basculées, `IMPORT_T1` et `IMPORT_T2` sur `api:80`. Les autres clés (notification, pièces jointes) ne sont pas imposées : l'import en est indépendant ; elles sont comparées avant et après.
3. Compte rendu de répétition (`REPETITION_IMPORT_T1=REUSSIE`).
4. board à 1024 Mio et tas à 60 %, `import` à 1536 Mio, droits exacts, `board.import_receipt`, `BOARD_GRANT_TRELLO_IMPORT=on`, 401 sans jeton et sans secret, secret d'import accepté par board (requête refusée en 400, rien d'écrit).
5. Réseau de sortie attaché, présent dans `COMPOSE_FILE`, ouverture TCP vers `api.trello.com:443` (aucune donnée envoyée).
6. Dernière heure (au plus, depuis la dernière recréation de web, board ou import) : 0 × 5xx, 0 `ERROR`, `FAILED=0`, `verify` de board vert.

Règle non vérifiable par le script : la tranche précédente est conforme (essai réel et `check` complet) et aucune autre bascule n'est en cours.

## 4. Bascule
```
DRY=1 bash docs/ops/scripts/go-import-t1.sh   # portes seules
bash docs/ops/scripts/go-import-t1.sh         # sauvegarde, références, bascule, contrôles à chaud
```
Un contrôle rouge, un Ctrl-C ou la fermeture du terminal après la commutation remet `api:80`. Références et sauvegarde dans `~/taskora-backups/bascule-import/`. Ensuite, l'utilisateur pose `IMPORT_T1_UPSTREAM=import:8080` dans le `.env`.

## 5. Essai réel et conformité
Trois gestes, dans l'application, avec un compte de recette :
1. importer un petit export Trello ;
2. ouvrir le tableau créé ;
3. importer un fichier qui doit être refusé (un fichier `.json` contenant `{}`) : le message « Ce fichier n'est pas un export JSON de tableau Trello. » s'affiche.

Puis `bash docs/ops/scripts/check-import-t1.sh essai` : code 0 conforme, 2 essai incomplet, 1 non conforme (la commande de retour est affichée). La preuve que l'import est passé par import-service est son reçu dans `board.import_receipt`.

Aucun identifiant Trello n'est nécessaire à l'essai. Le transfert des fichiers n'en fait pas partie (T2).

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
