# Plan de déploiement — lot N2 + m1 (web), image `api` (N1, T2, T4, rejeu 1020/1213) — pile locale `taskora`

> **23/12/2026** : les images `taskora-*:avant-*` citées dans ce document ont été supprimées à la demande de l'utilisateur. Aucun retour d'image n'est possible avec elles ; le retour par `taskora-upstream` reste valable. Étiqueter l'image en service avant tout redéploiement.

Auteur : Manuel (DevOps), 09/12/2026. Statut : **plan, rien n'est lancé**. Aucune étape ci-dessous ne s'exécute sans le « go » de l'utilisateur donné **au moment de la lancer** (§3).

- Cible : pile Docker locale `taskora` du Mac de l'utilisateur, checkout `/Users/macos/Sites/TrelloScoplan` (détaché sur `fe15fd5` aujourd'hui).
- Commit à déployer : **`8ec276d`** (`origin/main`, fusion de la PR #30, T4). Il contient : lot N2 + m1 (PR #25), `ac469a7`, T2, T3, T4, les mineurs de revue, N1, `/internal/storage/inspect`, le rejeu des notifications internes sur 1020 et 1213. **Il ne contient pas** attachment-service T0 (PR #31) : non concerné.
- Contexte : surveillance T1 de 48 h terminée sans incident (09/12/2026) ; seul T1 est sur board-service (`BOARD_T1_UPSTREAM=board:8080`) ; identity est sur identity-service.
- Références : [docs/ci/README.md](../ci/README.md) (« Déploiement du lot N2 + m1 en exploitation »), [board-migration.md](../architecture/board-migration.md) §5.2, §6, §9, [phase-3-board-workorder-t2.md](../specs/phase-3-board-workorder-t2.md) §1, §6.2, §9, [decisions.md](../specs/decisions.md), [compte rendu du 07/12](../reviews/2026-12-07-bascule-identity-t1.md).

## 0. Ce qu'il faut savoir avant de lire

1. **N2 n'est pas « sans recréation » la première fois.** L'image `web` d'exploitation (`fe15fd5`) rend nginx par gabarit `envsubst` ; l'image du lot N2 lit un fichier persistant sur un volume `web_upstreams` qui **n'existe pas encore** (relevé : aucun volume `taskora_web_upstreams`). Le déploiement recrée donc `web` **une seule fois** (refus de connexion de 1 à 3 s sur le port 8080, A7). Ce sont les commutations **suivantes** qui n'en recréent plus. Le plan l'écrit ainsi, contrairement à l'énoncé « web sans recréation ».
2. **Recréer `api` coupe les routes servies par Symfony** (T2 à T5 tant qu'elles ne sont pas basculées, notifications, pièces jointes, `/uploads`, push) pendant son redémarrage : 502 possibles. Durée **non mesurée** pour cette image (constat du 07/12 : 1 × 502 sur 9 sondes, intervalle non relevé).
3. **Piège nginx après la recréation d'`api`** : `frontend/nginx.conf` contient `proxy_pass http://api:80;` en dur (lignes 182 et 196, `/api/` et `/uploads/`). nginx ne résout un nom littéral qu'au chargement de la configuration. Si `api` reçoit une autre adresse IP, `/api/` répond 502 jusqu'à un rechargement. Le plan ajoute donc un `nginx -t && nginx -s reload` **après** que `api` est sain (aucune recréation de `web`).
4. **Plus jamais `docker compose up -d` sans nom de service** (ni `--profile … up`) : `web`, `identity` et `board` ont changé de configuration dans `docker-compose.yml` (volume, arguments de construction), compose les recréerait (identity : coupure et 502, U15/D2).
5. **Disque de l'hôte presque plein** (relevé du 09/12 : `/System/Volumes/Data` à 100 %, 1,3 Gio puis 321 Mio libres ; `Docker.raw` de 64 Go). Une construction peut saturer le volume et bloquer **tous** les conteneurs, base comprise. C'est un **prérequis bloquant** du go (§1.4, §6).

## 1. État de départ et liste exacte de ce qui change

### 1.1 Relevé du 09/12/2026 (lecture seule : `docker ps`, `docker inspect`)
Pile `taskora`, 6 conteneurs en marche, `restarts=0` partout. Tous ont le même `StartedAt` de 08/12 04:34 UTC (redémarrage du démon Docker ou de la machine, cause non établie) ; `Created` date de la dernière recréation.

| Conteneur | Image (étiquette, ID court) | `Created` (UTC) | `StartedAt` (UTC) | Santé |
|---|---|---|---|---|
| `taskora-web-1` | `taskora-web` `f52a65bf8cf7` | 07/12 06:24:16 | 08/12 04:34:43 | — (pas de healthcheck) |
| `taskora-board-1` | `taskora-board` `92c4286b314a` | 07/12 06:22:21 | 08/12 04:34:43 | healthy |
| `taskora-identity-1` | `taskora-identity` `90fcf5c984a8` | 07/12 06:22:06 | 08/12 04:34:43 | healthy |
| `taskora-api-1` | `taskora-api` `489b2ad23034` | 07/12 06:21:50 | 08/12 04:34:43 | healthy |
| `taskora-database-1` | `mariadb:11.8@sha256:e1d5495f…` (`f1ea30997ef1`) | 04/12 14:15:11 | 08/12 04:34:42 | healthy |
| `taskora-converter-1` | `gotenberg/gotenberg:8` (`123be7bb8967`) | 25/11 13:51:44 | 08/12 04:34:42 | — |

Autres éléments relevés :
- Volumes du projet : `taskora_db_data`, `taskora_jwt_keys`, `taskora_uploads` (+ `taskora_sonarqube_*`). **Pas** de `taskora_web_upstreams`.
- Étiquettes compose : répertoire `/Users/macos/Sites/TrelloScoplan`, fichier `docker-compose.yml` seul (aucun override), Compose v2.29.7.
- Amonts effectifs de l'ancien `web` (variables d'environnement du conteneur, non secrètes) : `IDENTITY_UPSTREAM=identity:8080`, `IDENTITY_WRITE_FREEZE=off`, `BOARD_T1_UPSTREAM=board:8080`, `BOARD_T2_UPSTREAM`, `BOARD_T3_UPSTREAM`, `BOARD_T4_UPSTREAM`, `BOARD_T5_UPSTREAM` = `api:80`.
- Noms des variables d'environnement vues dans les conteneurs (noms seulement, valeurs jamais lues) :
  - `api` : `APP_ENV`, `APP_SECRET`, `AWS_*` (clé, secret, bucket, endpoint, préfixe, région, URL publique), `DATABASE_URL`, `DEFAULT_URI`, `INTERNAL_API_SECRET`, `INTERNAL_SECRET_BOARD_TO_SYMFONY`, `INTERNAL_SECRET_IDENTITY_TO_BOARD`, `JWT_PASSPHRASE`, `JWT_PUBLIC_KEY`, `JWT_SECRET_KEY`, `STORAGE_DRIVER`, `VAPID_*` ;
  - `board` : `BOARD_DB_*`, `BOARD_PURGE_ENABLED`, `BOARD_ROUTING_MARKER`, `INTERNAL_SECRET_BOARD_TO_SYMFONY`, `INTERNAL_SECRET_IDENTITY_TO_BOARD`, `JWT_PUBLIC_KEY_PATH`, `LEGACY_ZONE`, `SYMFONY_INTERNAL_URL` ;
  - `identity` : `IDENTITY_DB_*`, `INTERNAL_API_SECRET`, `INVITATION_CLAIM_SECRET`, `INVITATION_CLAIM_URL`, `JWT_*`, `LEGACY_*`, `SYMFONY_INTERNAL_URL` ;
  - `database` : `MARIADB_*`, `IDENTITY_DB_PASSWORD`, `BOARD_DB_PASSWORD`, `BOARD_GRANT_COMMENT_FILES`.
- `.env` et `backend/.env` existent (1 026 et 3 345 octets) ; **non lus**.
- Images locales : `taskora-api:avant-bascule-identity` (`6eb4a6c781fd`) et `taskora-web:avant-bascule-identity` (`78498288d664`) existent déjà (état avant le 04/12) ; plusieurs images de test `taskora-*` (n1, t2-review, compat, schema) occupent de la place.

### 1.2 Relevé à refaire juste avant le go (étape 0.2)
Même format, enregistré dans `~/taskora-backups/deploiement-2026-12-N2-api-T2/avant.txt` (nombres, dates et identifiants seulement, jamais de valeur de variable). Ce relevé fait foi pour tous les « mêmes `Id` / `StartedAt` » des étapes suivantes.

### 1.3 Ce qui change

| Élément | Reconstruire ? | Raison | Remarque |
|---|---|---|---|
| `web` | **Oui** (`docker compose build web`) | lot N2 + m1 (`nginx.conf`, `taskora-upstream`, volume), `ac469a7`, et les changements du front depuis `fe15fd5` | Première recréation : crée le volume `web_upstreams` depuis l'environnement de `web` |
| `api` | **Oui** (`docker compose build api`) | N1 (journaux sans e-mail), `/internal/attachments/{id}/thumbnail` (T2), `/internal/storage/inspect` (T4), rejeu des notifications sur 1020 et 1213 | Aucune migration Doctrine (aucun fichier de `backend/migrations` ne change), `composer.lock` inchangé |
| `board` | **Non** | Aucun fichier de `services/board-service/src/main/resources` (donc aucune migration Flyway) ne change. Le code T2–T4 n'est servi par aucune route tant que T2–T4 restent sur `api:80`. T1 tourne bien sur l'image actuelle | À reconstruire **à la fenêtre de bascule de T2** (§5, Q3), pas ici |
| `identity` | **Non** | Seuls `Dockerfile` (arguments Maven) et `services/pom.xml` changent ; aucun code d'identity | Garder l'image du 04/12 |
| `database`, `converter` | Non | `docker-compose.yml` inchangé pour eux | |
| `db-init` | Non | Inchangé | Utile seulement à T4 (§5) |

**Variables d'environnement** : **aucune nouvelle variable n'est nécessaire** pour ce déploiement. Rappel des variables concernées, par nom, avec leur défaut sûr :

| Nom | Où | Défaut | Rôle ici |
|---|---|---|---|
| `IDENTITY_UPSTREAM` | `web` | `api:80` | **À régler à `identity:8080`** dans `.env` avant la recréation (valeur actuelle de l'ancien `web`) : sert à créer le fichier d'amonts |
| `IDENTITY_WRITE_FREEZE` | `web` | `off` | `off` |
| `BOARD_T1_UPSTREAM` | `web` | `api:80` | **`board:8080`** (état réel) |
| `BOARD_T2_UPSTREAM` … `BOARD_T5_UPSTREAM` | `web` | `api:80` | `api:80` |
| `MAVEN_MIRROR_URL` | arguments de construction `identity`, `board` | vide | Inutilisée ici (ni `identity` ni `board` ne sont reconstruits) |
| `BOARD_GRANT_COMMENT_FILES` | `database`, `db-init` | `off` | **Ne pas toucher** : concerne T4 seulement (§5) |
| `BOARD_ROUTING_MARKER` | `board` | `off` | `off` en exploitation |
| `INTERNAL_SECRET_BOARD_TO_SYMFONY`, `INTERNAL_SECRET_IDENTITY_TO_BOARD`, `INTERNAL_API_SECRET` | `api`, `board`, `identity` | vide | Déjà présents, inchangés ; les deux endpoints internes ajoutés à `api` n'acceptent que `INTERNAL_SECRET_BOARD_TO_SYMFONY` |

`.env.example` n'a que des changements de commentaires entre `fe15fd5` et `8ec276d`. Le jeu de noms de `.env` se relève par `grep -oE '^[A-Za-z_][A-Za-z0-9_]*' .env | sort` (noms seulement) et se compare à `.env.example`.

**Fichier compose** : `docker-compose.yml` de `8ec276d`, **sans** `-f` supplémentaire. Surtout pas `docker-compose.board-dev.yml` : il publierait `8083` et `8088` sur la boucle locale et ajouterait un réseau à `board`.

**Changements visibles côté utilisateur** (image `web`) : `ac469a7` (cartes rechargées après restauration d'une liste ; fiche d'une carte d'un autre tableau refusée), mot-clé de recherche borné à 100 points de code, « Effacer » qui annule le mot-clé en attente du panneau Filtre, compositeur de commentaire rouvert avec son texte après un échec d'envoi (D-T4-6). Aucune route ni aucun corps ne change.

### 1.4 Prérequis de l'hôte (à lever avant tout go)
- Espace libre sur `/System/Volumes/Data` : **au moins 5 Gio** pendant les constructions (relevé : 321 Mio). Sans cela, ne rien construire. Libérer de la place est une action de l'utilisateur ou soumise à son accord : par exemple supprimer les images de test `taskora-n1-*`, `taskora-t2-review-*`, `taskora-compat-*`, `taskora-schema-*` (`docker image rm`, un nom à la fois) ou `docker builder prune` (cache de construction ≈ 10 Go récupérables). **Jamais** `docker volume prune`, `docker system prune --volumes`, ni suppression d'un volume.
- Aucune autre construction lourde ne tourne (verrou de l'étape 2).

## 2. Étapes ordonnées

Conventions :
- `D=~/taskora-backups/deploiement-2026-12-N2-api-T2` (créé en `0700` à l'étape 0.3 ; les fichiers y sont en `0600` : `umask 077`). Ce dossier contient des secrets et des données personnelles : **ne pas lire, ni citer** son contenu (nombres de sortie des contrôles exceptés).
- Toutes les commandes `docker compose` partent de `/Users/macos/Sites/TrelloScoplan`, projet `taskora`, sans `-p` ni `-f`.
- « Retour arrière » = retour à l'état de l'étape précédente ; les images d'avant sont étiquetées à l'étape 2.2.
- Une seule chose change à la fois : chaque étape qui touche la pile est suivie de sa vérification avant la suivante.

### Phase A — Préparation (aucun effet sur le trafic)

**0.1 Disque et verrou** (lecture)
```
df -h /System/Volumes/Data | tail -1          # >= 5 Gio libres exigés (§1.4)
docker system df
```
Verrou des constructions lourdes (même convention que les autres agents : répertoire créé par `mkdir`) :
```
L=/private/tmp/claude-501/s/063802662890/scratchpad/docker-build.lock
until mkdir "$L" 2>/dev/null; do sleep 30; done; trap 'rmdir "$L"' EXIT
```
Effet trafic : aucun. Retour arrière : `rmdir "$L"`.

**0.2 Relevé « avant »** (lecture ; commande `docker inspect` seulement)
```
mkdir -p -m 700 ~/taskora-backups/deploiement-2026-12-N2-api-T2; D=~/taskora-backups/deploiement-2026-12-N2-api-T2
( umask 077; for s in web board identity api database converter; do docker inspect taskora-$s-1 \
  --format '{{.Name}} img={{.Image}} created={{.Created}} started={{.State.StartedAt}} restarts={{.RestartCount}} health={{if .State.Health}}{{.State.Health.Status}}{{else}}-{{end}}'; done > $D/avant.txt )
docker inspect taskora-web-1 --format '{{range .Config.Env}}{{println .}}{{end}}' | grep -E '^(IDENTITY_|BOARD_T)' >> $D/avant.txt   # amonts : non secrets
docker volume ls --filter label=com.docker.compose.project=taskora --format '{{.Name}}' >> $D/avant.txt
git rev-parse HEAD >> $D/avant.txt          # fe15fd5
```
Vérification : la liste de volumes ne contient toujours pas `taskora_web_upstreams`. Effet : aucun.

**0.3 Sauvegarde de la base** : voir §4.1 (dump de `taskora`, `identity`, `board`). Condition d'entrée de la phase B.

**0.4 Contrôle d'alignement de `.env` avant la recréation de `web`** (lecture, aucun secret affiché)
```
env | grep -cE '^(IDENTITY_UPSTREAM|IDENTITY_WRITE_FREEZE|BOARD_T[1-5]_UPSTREAM)='     # attendu 0 : l'environnement du shell l'emporterait sur .env
docker compose config --format json | jq '.services.web.environment'
```
Attendu **exactement** : `IDENTITY_UPSTREAM=identity:8080`, `IDENTITY_WRITE_FREEZE=off`, `BOARD_T1_UPSTREAM=board:8080`, `BOARD_T2_UPSTREAM` à `BOARD_T5_UPSTREAM=api:80`. Si ce n'est pas le cas : **stop**. Corriger `.env` est une modification d'un fichier de secrets : accord de l'utilisateur, jamais en affichant le fichier (sinon la recréation ramènerait identity ou T1 sur Symfony sans bruit : réserve R3 de la revue N2). Effet trafic : aucun.

**0.5 Annonce** (D4) : à T-24 h, ou dispense explicite de l'utilisateur pour la pile locale. Texte : « refus de connexion de 1 à 3 s sur le port 8080 ; puis erreurs 502 possibles pendant quelques dizaines de secondes sur les routes servies par Symfony (cartes, listes, notifications, pièces jointes) ». Fenêtre : hors heures de pointe, hors de toute fenêtre de bascule.

### Phase B — Web (lot N2 + m1)

**1. Amener le checkout sur `8ec276d`** (touche le checkout de production : **accord explicite**)
```
cd /Users/macos/Sites/TrelloScoplan && git status --short | wc -l        # attendu 0 (.env est ignoré)
git cat-file -e 8ec276d^{commit} && git merge-base --is-ancestor ac469a7 8ec276d && echo ok
git checkout --detach 8ec276d
git rev-parse --short HEAD ; git diff --stat fe15fd5 HEAD -- docker/mariadb | wc -l      # attendu 8ec276d ; 0 (le montage ./docker/mariadb/initdb.d de database ne change pas)
```
Ne **pas** construire depuis un autre répertoire (un autre worktree n'a ni `.env` ni `backend/.env` : `env_file` de `api` est `required: false`, donc `api` démarrerait **sans** sa configuration S3 et ses secrets). Effet trafic : aucun (aucun conteneur n'est touché ; seuls les fichiers du dépôt changent). Retour arrière : `git checkout --detach fe15fd5`.

**2.1 Construire `web`** (sous verrou 0.1 ; n'arrête rien)
```
docker tag taskora-web:latest taskora-web:avant-n2          # étape 2.2 faite AVANT la construction
docker tag taskora-api:latest taskora-api:avant-n2          # idem pour api (étape 5 plus loin)
docker compose build web
docker image inspect taskora-web:latest --format '{{.Id}}'   # différent de f52a65bf8cf7
```
Durée estimée 3 à 6 min (HYPOTHÈSE : `npm ci` + `ng build`). Effet trafic : aucun (charge CPU et disque). Vérification :
```
docker compose --dry-run up -d --no-deps --no-build web      # attendu : seule ligne « Container taskora-web-1 Recreate »
docker compose ps --format '{{.Name}} {{.Image}}' | sort      # les 6 conteneurs tournent toujours, mêmes ID qu'en 0.2
```
Retour arrière : `docker tag taskora-web:avant-n2 taskora-web:latest` (l'image construite reste sous son ID, inutilisée).

**2.2 Étiquetage des images d'avant** : faire les deux `docker tag … :avant-n2` ci-dessus **avant** `docker compose build`, sinon l'ancienne image perd son étiquette (elle reste présente, mais sans nom : le retour arrière devient plus long).

**3. Recréer `web`** (seule recréation ; **go de l'utilisateur**)
```
docker compose logs --no-color web > $D/web-avant-n2.log        # le journal est perdu à la recréation (board-migration.md §5.2)
# sonde (10 requêtes/s) lancée en arrière-plan, fichier dans $D :
( while :; do printf '%s ' "$(date -u +%H:%M:%S)"; for u in /api/health /api/me /; do curl -s -m 2 -o /dev/null -w '%{http_code} ' http://127.0.0.1:8080$u; done; echo; sleep 0.1; done > $D/sonde-web.log ) & SONDE=$!
docker compose up -d --no-deps --no-build web
```
- Effet sur le trafic : **refus de connexion sur 8080 de 1 à 3 s** (arrêt gracieux de l'ancien nginx, démarrage du nouveau). Aucun autre conteneur n'est touché.
- Attendu dans la sonde : une courte série de `000` (sans réponse) ≤ 3 s, **0 × 5xx** (les réponses 401 de `/api/me` sans jeton comptent comme des réponses).
- Vérifications, dans l'ordre :
  1. `docker compose logs --no-color web | grep -E 'taskora-upstream|emerg'` : une ligne `WARN : fichier d'amonts créé depuis l'ENVIRONNEMENT` avec les valeurs de 0.4, **aucun** `[emerg]` ;
  2. `docker compose exec -T web taskora-upstream show` = relevé de 0.2 (`BOARD_T1_UPSTREAM=board:8080`, `IDENTITY_UPSTREAM=identity:8080`, le reste `api:80` / `off`) ; `docker volume ls` montre `taskora_web_upstreams` ;
  3. claim (marqueur absent en exploitation), **sans afficher le secret** :
     `docker compose exec -T api sh -c 'curl -s -w " %{http_code}\n" -X POST -H "Content-Type: application/json" -H "X-Internal-Secret: $INTERNAL_SECRET_IDENTITY_TO_BOARD" -d "{\"eventId\":\"00000000-0000-4000-8000-000000000001\",\"userId\":2147483000,\"email\":\"sonde@exemple.test\"}" http://web:8088/internal/invitations/claim'`
     attendu `404` `Utilisateur introuvable.` ; la dernière ligne du journal de l'écoute 8088 (`docker compose logs --tail 3 web`) porte `upstream=<ip>:8080/404` (board) ; un `GET` du même chemin → 404 JSON (m1) ;
  4. `api`, `board`, `identity`, `database` : mêmes `Id` et `StartedAt` qu'en 0.2 ;
  5. arrêter la sonde (`kill $SONDE`), compter : `awk` sur `$D/sonde-web.log` des `000` et des `5xx` (nombres seulement).
- Retour arrière : `docker tag taskora-web:avant-n2 taskora-web:latest && docker compose up -d --no-deps --no-build web` (une nouvelle recréation, coupure 1 à 3 s). Le volume `web_upstreams` reste, inutilisé par l'ancienne image (ne pas le supprimer sans accord). L'ancienne image relit `.env` : l'alignement de 0.4 suffit.

**4. Observation de 30 min** : journal de `web` sans 5xx (`docker compose logs --since 30m web | grep -cE '" 5[0-9]{2} '` = 0), `show` inchangé, `curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:8080/api/health` = 200. **Point d'accord avant la phase C.**

### Phase C — Image `api` (N1, T2, T4, rejeu 1020/1213)

**5. Construire `api`** (sous verrou ; n'arrête rien)
```
docker compose build api
docker image inspect taskora-api:latest --format '{{.Id}}'      # différent de 489b2ad23034
docker compose --dry-run up -d --no-deps --no-build api         # attendu : seule ligne « Container taskora-api-1 Recreate »
```
Durée estimée 1 à 3 min (couches `composer` en cache, `composer.lock` inchangé). Effet trafic : aucun. Retour arrière : `docker tag taskora-api:avant-n2 taskora-api:latest`. Si le `--dry-run` cite **un autre** service (web, database, board, identity) : **stop**, ne pas lancer.

**6. Recréer `api`** (**go de l'utilisateur**)
```
# sonde relancée comme à l'étape 3, fichier $D/sonde-api.log
docker compose up -d --no-deps --no-build api
until [ "$(docker inspect -f '{{.State.Health.Status}}' taskora-api-1)" = healthy ]; do sleep 2; done
docker compose exec -T web sh -c 'nginx -t && nginx -s reload'      # voir §0 point 3 ; pas de recréation de web
```
- Effet sur le trafic : **coupure des routes Symfony** (502) du moment où l'ancien `api` s'arrête jusqu'à sa santé (healthcheck : `start_period` 60 s, ensuite 10 s ; l'entrypoint attend la base, génère les clés **seulement si absentes**, passe les migrations (aucune en attente) et chauffe le cache). Durée attendue : **dizaines de secondes (HYPOTHÈSE, à mesurer par la sonde)**. Sont aussi touchés pendant ce temps : livraison de l'outbox de board vers `/internal/notifications` (différée, rejouée), pièces jointes, `/uploads`. Épargnés : identity (`/api/auth/**`, `/api/me`), T1 (board), le front statique. Le rechargement nginx ne coupe rien.
- Le `nginx -t` échoue si `api` n'est pas résolvable (« host not found in upstream ») : ne le lancer qu'après la santé.
- Vérifications :
  1. `docker inspect` : `api` neuf (`Created` récent, image = nouvel ID) ; `web`, `board`, `identity`, `database`, `converter` : mêmes `Id` et `StartedAt` qu'en 0.2 (et `web` : ceux de l'étape 3) ;
  2. `curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:8080/api/health` = 200, et via `127.0.0.1:8081` = 200 ;
  3. nouveaux endpoints internes (secret lu dans le conteneur, jamais affiché) :
     - `docker compose exec -T api sh -c 'curl -s -o /dev/null -w "%{http_code}\n" -X POST -H "Content-Type: application/json" -d "{\"keys\":[\"sonde.png\"]}" http://127.0.0.1:80/internal/storage/inspect'` → **401** (sans secret) ;
     - même appel avec `-H "X-Internal-Secret: $INTERNAL_SECRET_BOARD_TO_SYMFONY"` → **200** (`{"objects":{"sonde.png":null}}`) ; un **500** signalerait un stockage S3 inaccessible ;
     - `POST /internal/attachments/0/thumbnail` avec ce secret → **404** `Ressource introuvable.`, sans secret → **401** ;
  4. `/internal/**` reste refusé par l'écoute publique : `curl -s -o /dev/null -w '%{http_code}' -X POST http://127.0.0.1:8080/internal/storage/inspect` = 404 ;
  5. journaux d'`api` depuis le démarrage : `docker compose logs --since 10m api | grep -c ' ERROR\|"level_name":"ERROR"'` = 0 ; aucune adresse e-mail dans les lignes INFO (N1) : `… | grep -cE '[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[a-z]{2,}'` = 0 (compter seulement, ne pas afficher) ;
  6. sonde : compter les `5xx` et la durée de la série (secondes) ; consigner (c'est la mesure manquante) ; sondes d'identity (`/api/me`) = 0 × 5xx.
- Retour arrière : `docker tag taskora-api:avant-n2 taskora-api:latest && docker compose up -d --no-deps --no-build api`, attendre la santé, puis **de nouveau** `nginx -t && nginx -s reload` dans `web`. Aucune migration n'est à défaire (aucune n'est appliquée), la table `internal_event_receipt` existe déjà.

**7. Contrôles de sortie** : §4.2 (santé, 0 × 5xx, 0 ERROR, outbox, `verify=check`). **Point d'accord** avant d'armer la surveillance.

### Phase D — Board (conditionnel, recommandé : non)

**8. `board` n'est pas reconstruit dans ce déploiement.** Raison : aucun gain (T2–T4 non routées), et recréer `board` coupe T1 (JVM de 20 à 60 s, 502 sur les routes de T1 et sur le claim 8088), ce qui viole L5 sans commutation préalable. Si l'utilisateur veut quand même l'image T2–T4 maintenant (question Q3) : procédure à réécrire avec lui (retour de T1 sur `api:80`, attente de `PENDING = 0`, recréation, re-commutation), **une seule chose à la fois**, avec ses propres sondes et son accord. Non planifiée ici.

### Phase E — Surveillance
Voir §4.3.

## 3. Points d'accord de l'utilisateur

| # | À quel moment | Ce que l'utilisateur autorise | Rien ne part sans |
|---|---|---|---|
| G0 | Avant 0.1 | Espace disque libéré (ou accord pour supprimer des images de test nommées / vider le cache de construction) | un go explicite |
| G1 | Avant 0.3 | Dump de la base dans `~/taskora-backups/deploiement-2026-12-N2-api-T2/` (lecture seule de la base, `--single-transaction`) | un go explicite |
| G2 | Avant 0.4 si l'écart existe | Correction d'`.env` (fichier de secrets), sans l'afficher | un go explicite |
| G3 | Avant 0.5 | Annonce T-24 h **ou** dispense (D4) ; choix de la fenêtre | la date fixée par l'utilisateur |
| G4 | Avant l'étape 1 | Déplacement du checkout de production de `fe15fd5` à `8ec276d` | un go explicite |
| G5 | Avant 2.1 | Étiquetage des images d'avant + construction de `web` (charge disque et CPU) | un go explicite |
| G6 | Avant 3 | **Recréation de `web`** (refus de connexion 1 à 3 s) | « go web » au moment de lancer |
| G7 | Avant 5 | Construction d'`api`, après les 30 min de l'étape 4 | un go explicite |
| G8 | Avant 6 | **Recréation d'`api`** (502 possibles sur les routes Symfony) puis rechargement de nginx | « go api » au moment de lancer |
| G9 | Avant §4.3 | Création éventuelle d'une tâche planifiée (`launchd`/`cron`) pour la surveillance ; sinon contrôles lancés à la main | un go explicite |
| G10 | Avant toute étape de la phase D | Toute recréation de `board` | un go explicite, procédure dédiée |

Interdits, quelle que soit la réponse : `docker compose down`, `down -v`, `up -d` sans nom de service, suppression d'un volume, arrêt ou redémarrage d'un autre projet Docker (`scoplan-*`, `traefik`, `ubix-*`, `tef-prep-*`), `docker volume prune`, `docker system prune --volumes`, lecture ou affichage de `.env` et `backend/.env`.

## 4. Sauvegarde, critères de réussite, surveillance

### 4.1 Sauvegarde avant (G1)
Dossier `~/taskora-backups/deploiement-2026-12-N2-api-T2/`, créé en `0700`, fichiers en `0600`. Il contient des données personnelles et des secrets : ne pas lire, ne pas citer, ne jamais le copier hors de la machine ni dans le dépôt.
```
( umask 077; docker compose exec -T database sh -c 'exec mariadb-dump -uroot -p"$MARIADB_ROOT_PASSWORD" --single-transaction --quick --routines --triggers --events --databases taskora identity board' > $D/taskora-avant-n2.sql )
ls -l $D/taskora-avant-n2.sql | awk '{print $5}' ; tail -c 200 $D/taskora-avant-n2.sql | grep -c 'Dump completed'      # taille en octets ; attendu 1
```
- Effet trafic : lecture cohérente (`--single-transaction`, InnoDB), pas de verrou de table prolongé ; charge d'E/S. Le mot de passe root est lu **dans le conteneur** et n'apparaît ni dans la commande ni dans la sortie.
- Précédent : `~/taskora-backups/identity-cutover-2026-12-04/taskora-identity.sql` (≈ 3 Mo, mode `0600`). Prévoir plus gros (la base a grossi depuis) ; l'espace disque du §1.4 doit le couvrir.
- Les volumes `jwt_keys` et `uploads` ne sont pas modifiés par ce déploiement ; pas de copie. Les clés JWT ne sont **pas** régénérées (`--skip-if-exists`).
- Restauration (hors plan, seulement si une donnée est corrompue, sur accord) : jamais sur la base vivante sans arrêter les écritures ; procédure à écrire avec l'utilisateur.

### 4.2 Critères de réussite (après l'étape 3, puis après l'étape 6)
| Critère | Mesure | Attendu |
|---|---|---|
| Santé | `curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:8080/api/health` | 200 |
| 5xx | `docker compose logs --since <T0> web \| grep -cE '" 5[0-9]{2} '` (T0 = heure de la recréation de `web`) | 0 en dehors de la fenêtre de recréation d'`api` ; 0 sur `/api/auth/**`, `/api/me` et les routes de T1 en tout temps |
| ERROR | journaux `api`, `board`, `identity` depuis T0 : `grep -c ' ERROR '` | 0 (comme `check-t1.sh`) |
| Conteneurs | `docker ps --filter label=com.docker.compose.project=taskora` | 6 conteneurs, `restarts=0`, `healthy` ; seuls `web` (étape 3) et `api` (étape 6) ont changé de `Created` |
| Amonts | `docker compose exec -T web taskora-upstream show` | `BOARD_T1_UPSTREAM=board:8080`, `IDENTITY_UPSTREAM=identity:8080`, `IDENTITY_WRITE_FREEZE=off`, T2 à T5 = `api:80` |
| Outbox | requêtes de `check-t1.sh` sur `board.outbox_message` et `identity.outbox_message` | `FAILED = 0` ; `PENDING` de board vers Symfony revenu à 0 en quelques minutes après l'étape 6 (retard maximal relevé par la requête, ≤ 60 s à terme) ; claims d'identity `PENDING` ≤ 120 s |
| Invariants | `docker compose --profile board run --rm --no-deps -T -v "$HOME/taskora-backups/identity-cutover-2026-12-04/verify-t1:/verify" board --board.verify=check --board.verify.baseline-file=/verify/baseline.json` | code de sortie 0, aucun `verify.regressed` |
| Coupures mesurées | sondes `$D/sonde-web.log` et `$D/sonde-api.log` | `web` : ≤ 3 s sans réponse, 0 × 5xx ; `api` : durée des 502 consignée |

`run --rm --no-deps board` crée un conteneur jetable depuis l'image `taskora-board` actuelle (inchangée) : il ne touche pas au conteneur `board` en service.

### 4.3 Surveillance à armer après (réutilisation de `check-t1.sh`)
Source lue (non exécutée) : `~/taskora-backups/identity-cutover-2026-12-04/check-t1.sh`. Elle fait, dans l'ordre : `docker ps` du projet, santé 8080, comptage de `board:8080` dans le gabarit de `web`, `StartedAt` et redémarrages d'identity et de board, requêtes et 5xx de `web` depuis `SINCE`, `ERROR` de board et d'identity, outbox de board et d'identity (nombres), puis `verify=check` avec écriture dans un fichier `verify-check-<mmjj-hhmm>.log` du dossier de sauvegarde.

Trois adaptations obligatoires, à faire dans **une copie** (`check-n2.sh`, même dossier, `chmod 700`), jamais dans l'original :
1. **Ligne « gabarit board:8080 »** : elle lit `/etc/nginx/conf.d/*.conf`, où les amonts ne sont plus écrits (ils sont dans `/etc/nginx/taskora-upstreams/upstreams.conf`). Elle renverrait 0 et passerait pour une alerte. Remplacer par :
   `echo "amonts: $(docker exec taskora-web-1 taskora-upstream show | tr '\n' ' ')"`
2. **`SINCE`** : le défaut est `2026-12-07T06:24:00Z` (bascule T1). Utiliser l'heure UTC de l'étape 3 pour `web` (le journal d'un conteneur recréé repart de zéro) et celle de l'étape 6 pour `api`.
3. **Ajouter `api`** : `StartedAt` et redémarrages d'`api` et de `web` à côté de ceux d'identity et de board, et `ERROR` d'`api` :
   `echo "api: $(docker inspect taskora-api-1 --format 'StartedAt={{.State.StartedAt}} restarts={{.RestartCount}}') ; web: $(docker inspect taskora-web-1 --format 'StartedAt={{.State.StartedAt}} restarts={{.RestartCount}}')"`.
Le préfixe `verify-check-` du fichier de sortie, et le `grep` final qui le relit, restent identiques.

Échéances (à partir de l'étape 6, fin du déploiement) : **T+1 h, T+24 h, T+48 h**, plus un contrôle immédiat. Seuils d'alerte : ceux de board-migration.md §9 (5xx ≥ 1, outbox `PENDING` > 60 s ou `FAILED` ≥ 1, claims > 120 s, `verify` ≠ 0). Réaction : arrêt de tout autre changement, analyse, retour arrière de l'étape concernée (§2) sur accord. Aucune bascule T2, D1 ni autre recréation pendant ces 48 h (même règle que la surveillance de T1).
Armement : lancer à la main aux échéances, ou, sur accord (G9), une tâche `launchd`/`cron`. Je n'en crée pas sans accord.

## 5. Hors de ce déploiement : ce qui attend encore l'utilisateur

Questions, avec ma recommandation (les faits viennent de `decisions.md`, du compte rendu du 07/12 §10 et des ordres de travail T2 et T4 ; je n'invente aucune décision).

| # | Question | Ma recommandation |
|---|---|---|
| Q1 (U11, D3) | **Refaire `board-facts.sql` (mesure n° 2)** sur la base réelle, après la surveillance de T1 (porte P7) : lecture seule, agrégats seulement, ≈ 0,7 s. La mesure du 07/12 date d'**avant** la bascule de T1 | Oui, **après** l'étape 7 de ce déploiement (pour ne pas mélanger les causes) et **avant** la répétition. Accord à donner **au moment de la lancer** (un accord général ne suffit pas) |
| Q2 | **Mini-répétition de T1 (P3) puis répétition RB0–RB9 de T2** sur une stack neuve `-p taskora-rehearsal`, avec l'image `web` de `8ec276d` (contient `ac469a7`) ; les portes P1 à P3 et P8. La **mesure de la coupure de N2 sur 5 commutations** (workorder T2 §6.2 point 5) et le **seuil du point 12** (0 × 5xx et ≤ 5 sondes sans réponse), que Paul doit figer avant RB0, ne sont consignés nulle part dans le dépôt : à produire | Oui, mais **seulement une fois l'espace disque assaini** (la répétition construit `board`, `identity`, `api`, `web` et un jeu de données) et après la stabilité de ce déploiement. Ne touche jamais la base `taskora` |
| Q3 | **Bascule de T2, puis T3 et T4** (chacune : annonce T-24 h, go au moment de lancer, `verify` à T+1 h, T+24 h, T+48 h ; T3 et T4 exigent T2 basculée). Prérequis propres : reconstruire et recréer `board` pour embarquer le code T2–T4 (procédure à écrire : recréation de `board` pendant que T1 est dessus) ; **T4** : image `api` avec `/internal/storage/inspect` (livrée par ce déploiement, P3-T4), puis `BOARD_GRANT_COMMENT_FILES=on` appliqué par rejeu de l'init SQL et contrôle des droits (`INSERT` sur `taskora.attachment` pour `board`) **avant** `taskora-upstream set BOARD_T4_UPSTREAM=board:8080` (P5-T4) | Une tranche à la fois, T2 d'abord, 48 h entre chacune ; la procédure de recréation de `board` à valider d'abord en répétition |
| Q4 (D1) | **Mots de passe des bases (root, `taskora`, `identity`) et `APP_SECRET` restés aux valeurs par défaut du dépôt**, sur une pile qui contient des données personnelles. Paul recommande de les changer **après** T+48 h et **avant N1** : or N1 est dans l'image `api` de ce déploiement | À trancher : soit D1 **avant** l'étape 6 (opération annoncée à part : `ALTER USER`, puis recréation d'`api`, `identity`, `board`, coupure à mesurer), soit D1 **juste après** ce déploiement, avant toute bascule. Je recommande de **ne pas mélanger** les deux (une seule chose à la fois) : ce déploiement d'abord, D1 comme opération séparée immédiatement après |
| Q5 (D2) | Coupure U15 de ≈ 12 s avec 31 × 502 sur 39 sondes, au lieu des ≈ 7 s acceptées : l'accepter a posteriori ? | Accepter (événement unique, rien de durable) ; toute recréation d'identity ou d'`api` passe désormais par des sondes, avec annonce des 502 possibles |
| Q6 (D4) | **Annonce à T-24 h** pour ce déploiement, ou dispense explicite pour la pile locale ? (P6 et le README CI parlent d'une recréation « annoncée ») | Dispense possible **pour ce déploiement** si l'utilisateur est seul sur la pile, avec un message aux éventuels utilisateurs avant. Garder T-24 h pour les bascules T2 à T4 (P9) |
| Q7 (D5) | Cette pile locale reste-t-elle la cible de T2 à T5 ? | Les relevés du jour appellent à la prudence : disque de l'hôte à 100 %, démon redémarré le 08/12 à 04:34 sans cause établie, mots de passe par défaut. Je recommande de désigner un autre environnement **avant** la bascule de T2 ; à défaut, assainir le disque et traiter D1 |
| Q8 | Déploiement de l'image `web` avec `ac469a7` : confirme-t-il l'option (a) de la question Q1 de la livraison T2 ? | Oui, le plan la met en œuvre à l'étape 3 |
| Q9 | Moment du déploiement et ordre : le plan fait `web` puis `api` (comme demandé). L'ordre inverse (`api` puis `web`, celui de l'avenant §14) évite le rechargement manuel de nginx de l'étape 6 mais place la recréation de `web` en dernier | Garder `web` puis `api` avec le rechargement, qui est sans coupure |
| Q10 | Déplacer le checkout de production sur `8ec276d` (étape 1) | Oui, c'est la seule manière sûre de garder `.env` et `backend/.env` ; retour par `git checkout --detach fe15fd5` |
| Q11 | Décisions de T4 appliquées par défaut (D-T4-1 à D-T4-6, D-F-T4-1), à confirmer **avant la bascule de T4** seulement | Confirmer les défauts a ; sans effet sur ce déploiement |

Hors périmètre, non touché : attachment-service T0 (PR #31), T5, Q4 du workorder T2 (retrait d'`INTERNAL_API_SECRET` sur le claim : pas dans une fenêtre de bascule), le déplacement des tables.

## 6. Risques et incertitudes

**Constatés (relevés lecture seule du 09/12)**
1. **Disque de l'hôte plein** : `/System/Volumes/Data` à 100 % (1,3 Gio puis 321 Mio libres pendant la rédaction ; mon propre outil a refusé une commande pour manque de place). `Docker.raw` (64 Go) peut grossir pendant une construction ; un disque saturé bloque les écritures de la base et de tous les autres projets Docker. **Prérequis bloquant** (§1.4). Les 10 Go de cache de construction ne rendent pas d'espace à l'hôte tant que `Docker.raw` n'est pas compacté : ils évitent seulement qu'il grossisse.
2. **`proxy_pass http://api:80;` en dur** : sans le rechargement de l'étape 6, `/api/` et `/uploads/` peuvent répondre 502 après la recréation d'`api` (adresse IP changée).
3. **`.env` non vérifié par moi** (interdit de le lire) : l'alignement avec les amonts réels (`identity:8080`, `board:8080`) est le point le plus dangereux de l'étape 3 (retour silencieux d'identity et de T1 sur Symfony) ; la commande 0.4 le contrôle sans ouvrir le fichier.
4. **Démon redémarré le 08/12 à 04:34 UTC** (même `StartedAt` pour tous les conteneurs) : cause non établie.

**Non vérifiés faute d'exécution (rien n'a été lancé)**
5. Réussite des constructions de `web` et `api` depuis `8ec276d` sur ce Mac, leur durée, et l'espace réellement consommé (la CI les construit, pas cette machine).
6. Sortie exacte de `docker compose --dry-run up -d --no-deps --no-build <service>` en Compose 2.29.7 : j'en attends une seule ligne « Recreate », à contrôler à l'étape 2.1 et 5.
7. Que le hash de configuration de compose inclut les arguments de construction (qui m'a fait écrire « jamais `up -d` sans nom ») : HYPOTHÈSE, la prudence reste valable même si c'est faux (`web` change sûrement).
8. Durée de la coupure d'`api` pour cette image ; constat du 07/12 : 1 × 502 sur 9 sondes (intervalle inconnu). Le retard d'outbox de board pendant ce temps est attendu mais non mesuré.
9. **La recréation de `web` sur un volume neuf n'a été exercée que sur des bancs jetables** (revue N2, CI `board-compat`), pas sur cette pile ; la mesure formelle de la coupure N2 (5 commutations) n'est pas dans le dépôt.
10. `taskora-upstream show` suppose le script de l'image construite, pas celui lu dans le dépôt ; contrôlé à l'étape 3.
11. Le claim de contrôle (étape 3.3) suppose que `curl` existe dans l'image `api` (le healthcheck l'utilise : vrai) et que l'`eventId` UUID de la sonde n'écrit rien (le `userId` est inconnu → 404 sans effet) ; à relire sur le journal.
12. Les endpoints internes testés (étape 6.3) appellent le stockage S3 (`FileStorage::info`) : un 500 peut venir de la sortie réseau d'`api` et non du code.
13. Le verrou `docker-build.lock` ne protège que les agents qui l'utilisent ; il se trouve dans un dossier de travail temporaire qui peut être nettoyé.
14. Le front livré change légèrement l'usage (recherche bornée, « Effacer », compositeur) ; non testé ici (CI verte selon les revues, pas relue par moi).

**Écarts de ma mission**
- Le worktree fourni à cet agent appartient à un autre dépôt (`ubix-solar`). J'ai donc créé, par `git worktree add` sur `origin/main`, la branche `manuel/plan-deploiement-2026-12` dans `/Users/macos/Sites/TrelloScoplan/.claude/worktrees/manuel-plan-deploiement`. Seules des métadonnées git du dépôt TrelloScoplan ont été écrites ; le checkout de production reste détaché sur `fe15fd5`, propre.
- Aucun `.env`, `backend/.env` ni contenu de `~/taskora-backups` n'a été lu. Seuls `check-t1.sh`, les fichiers du dépôt et les sorties de `docker ps` / `docker inspect` ont été lus.
