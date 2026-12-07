# Revue BackReviewer — lot N2 + m1 : rechargement de nginx sans recréation de `web` (07/12/2026)

- Périmètre : `8bbe259` (test, BackTesteur) et `a733379` (code, Manuel) sur `4bb1030`, branche `ci/nginx-rechargement-n2`.
- Références :
  - [phase-3-board-workorder-t2.md §6.2](../specs/phase-3-board-workorder-t2.md) ;
  - [revue U14, m1](2026-12-01-board-u14-claim-routing.md) ;
  - [phase-3-board-workorder-t0-t1.md §14.1](../specs/phase-3-board-workorder-t0-t1.md), A1 à A7 ;
  - [board-migration.md §5.2](../architecture/board-migration.md).

## 1. Verdict

**ACCEPTÉ AVEC RÉSERVES.**

Le mécanisme fait ce que demande le §6.2, points 1 à 4. La commutation passe par l'écriture du fichier persistant, puis `nginx -t`, puis `nginx -s reload`. La valeur du fichier prime après un redémarrage **et** après une recréation. m1 est corrigé : POST seul, 404 JSON pour les autres méthodes, URI fixe sans chaîne de requête. Le test a été durci, sans aucun affaiblissement.

Aucun point bloquant dans le code. Les réserves R1 à R3 doivent être levées **avant** la mini-répétition de T1 et le déploiement en exploitation. Les mineurs m1 à m6 sont à corriger par Manuel dans un commit de suite ; ils ne demandent pas de nouvelle revue complète.

## 2. Contrôles outillés

| Contrôle | Commande | Statut | Problèmes |
|---|---|---|---|
| Test ciblé | `./mvnw -pl board-service test -Dtest=NginxClaimListenerStaticTest -Djacoco.skip=true -Dsurefire.failIfNoSpecifiedTests=false` (conteneur `eclipse-temurin:25-jdk`) | vert | 16 tests, 0 échec, 0 erreur, 0 ignoré (8 avant le lot) |
| Formatage | `./mvnw -pl board-service spotless:check` | vert | 0 |
| Style | `./mvnw -pl board-service checkstyle:check` | vert | 0 violation |
| Workflows | `rhysd/actionlint` (tous les workflows, shellcheck intégré) | vert | 0 |
| Scripts shell | `shellcheck -s sh frontend/docker/taskora-upstream frontend/docker/15-taskora-upstreams.sh` ; `shellcheck -s bash` sur `web-switch.sh`, extrait de `board-compat.yml` | vert | 0 |
| Compose | `docker compose --env-file .env.example -f docker-compose.yml -f docker-compose.board-dev.yml --profile board --profile identity config --quiet` | vert | 0 ; `web` monte `web_upstreams:/etc/nginx/taskora-upstreams` |
| Image | `docker build -t taskora-rehearsal-n2-review-web:t frontend` | vert | base `nginx:1.29-alpine` épinglée par digest, inchangée |
| Checker, rewrite, Sonar, `verify` complet, Dependency-Check | — | non lancés | Le lot ne modifie aucun code Java de production ni aucune dépendance. Seuls un fichier de test et de l'infrastructure changent. |

## 3. Comportement réel

Banc jetable : réseau, volume et conteneurs `taskora-rehearsal-n2-review-*`, avec deux amonts factices `api` et `board` qui renvoient leur nom, la méthode et l'URI reçue. Tout a été supprimé à la fin. Aucune ressource `taskora`, `taskora-ci-*` ni `taskora-rehearsal-n2` n'a été touchée.

| Cas | Résultat |
|---|---|
| Volume neuf, `BOARD_T1_UPSTREAM=api:80` | Fichier créé depuis l'environnement, 7 lignes `map "" $… { default "…"; }`. |
| `set BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080` | Routes T1 et T2 et claim 8088 vers `board` ; `/api/me` reste sur `api`. Même `Id`, même `StartedAt`, `RestartCount` inchangé. |
| `set` sans changement | Pas de rechargement, code 0. |
| `docker restart` avec l'environnement `T1=api:80` | Fichier conservé : T1 et claim restent sur `board`. Un WARN par variable divergente. |
| Recréation (`rm -f` puis `run`) avec l'environnement `T1=api:80` | Même résultat : la garde tient aussi à la recréation. |
| Valeurs `x;`, `x"; }`, `$host:80`, vide, `Board:80`, clé inconnue, `IDENTITY_WRITE_FREEZE=yes`, argument sans `=` | Refusées, code 1, fichier inchangé. |
| Valeurs `a:99999` et `a:0` | **Acceptées** et rechargées, voir m1. |
| `nginx -t` en échec (fichier `conf.d` invalide ajouté exprès) | Code 1, ancien fichier restauré (même empreinte md5), pas de rechargement, trafic inchangé. |
| `nginx -s reload` en échec après un `nginx -t` réussi (pid du maître masqué) | Code 1, mais le fichier garde la **nouvelle** valeur alors que nginx sert l'ancienne. Voir m2. |
| Deux `set` concurrents (T4 et T5) | Sérialisés par le verrou, les deux valeurs sont appliquées. |
| Valeur corrompue dans le fichier | `web` refuse de démarrer (boucle de redémarrage visible, message explicite). |
| Ligne `map` en double ajoutée à la main | `nginx -t` passe. `show` affiche `board:8080`, mais nginx sert `api` (la dernière définition gagne). Voir m3. |
| Fichier supprimé, volume conservé | Recréé depuis l'environnement, journalisé en simple information. Voir m4. |
| m1, port 8088 | `POST` → amont ; `GET`, `PUT`, `DELETE`, `HEAD`, `OPTIONS`, `PATCH` → 404 `application/json` `{"error":"Ressource introuvable."}`. `?x=1&y=%2e%2e`, `//claim` et `%63laim` → l'amont reçoit exactement `POST /internal/invitations/claim`, sans chaîne de requête. `claimX` → 404. `POST /internal/…` sur le port 80 → 404. |
| Gel d'identité | `set IDENTITY_WRITE_FREEZE=on` : `POST /api/auth/register` → 503, `GET /api/me` → 200. Retour à `off` : 200. |
| Sonde | 155 requêtes `GET /api/boards` (environ 13/s) pendant 6 rechargements de T1 : 155 × 200, aucune erreur ni aucun délai dépassé. La mesure formelle (§6.2 point 5) reste à faire par Manuel. |
| Secrets | Un secret factice dans l'environnement de `web` n'apparaît jamais dans les journaux. Le script ne lit et n'écrit que les 7 clés d'amont. |

## 4. Points bloquants

Aucun dans le code.

### Réserves (à lever avant la mini-répétition de T1 et le déploiement)

- **R1 — Procédures périmées et devenues dangereuses** (BackAli, §6.2 point 6). Plusieurs documents prescrivent encore « changer `.env`, puis `docker compose up -d web` » :
  - `docs/architecture/board-migration.md:178`, `:202` et §6 (RB2, retour arrière) ;
  - `docs/ci/README.md:121` et `:170` ;
  - `docs/specs/identity.md:357` ;
  - `docs/ci/requests/backend.md` et `docs/ci/requests/frontend.md`, dans leurs passages descriptifs.

  Depuis ce lot, cette commande **ne commute plus rien**. Elle produit seulement un WARN dans les journaux de `web`. Un retour arrière fait selon l'ancienne procédure serait donc sans effet. Correction attendue : remplacer cette commande par `docker compose exec -T web taskora-upstream set …`, suivie de `show` et du contrôle par le marqueur. Il faut aussi ajouter la règle « garder `.env` aligné sur `show` » et la procédure de récupération décrite en m6.
- **R2 — Texte des décisions** (Paul, §6.2 point 3). Les décisions A1, A3 et A7 du §14.1 de `phase-3-board-workorder-t0-t1.md` (lignes 394 à 400) et les points de contrôle des lignes 465 à 470 citent encore `${BOARD_T1_UPSTREAM}`, le gabarit et « la même recréation de `web` ». Correction attendue :
  - A1 : écrire « POST seul, 404 sinon ; URI fixe » ;
  - A3 : remplacer la variable par `$upstream_board_t1`, fichier inclus ;
  - A7 : marquer la micro-coupure comme supprimée par N2, sous réserve de la mesure du point 5.
- **R3 — Déploiement en exploitation** (Manuel, §6.2 point 7). Le premier démarrage avec la nouvelle image crée le volume `web_upstreams` **depuis `.env`**. Avant de recréer `web`, `.env` doit donc refléter l'état réel des bascules : T1 sur `board:8080` si la bascule est faite, `IDENTITY_UPSTREAM` et `IDENTITY_WRITE_FREEZE` à leurs valeurs actuelles. Sinon, cette unique recréation ramène sans bruit l'ancien amont. Après le déploiement, consigner `taskora-upstream show` et le contrôle par le marqueur. Exporter aussi le journal d'accès avant la recréation (board-migration.md §5.2).

## 5. Points mineurs

- **m1 — Valeurs non bornées** (`frontend/docker/taskora-upstream:51`). L'expression `^[a-z0-9][a-z0-9.-]{0,62}:[0-9]{1,5}$` accepte un port hors de 1 à 65535, un hôte inexistant ou une faute de frappe (`bord:8080`). `nginx -t` ne voit rien, puisque l'amont est une variable résolue à la requête. Le rechargement réussit, puis **chaque requête de la tranche reçoit un 502**, ce qui viole L5. Ce n'est pas une régression : l'ancien mécanisme ne validait rien. Correction proposée : une liste fermée par clé, `api:80|board:8080` pour `BOARD_T*` et `api:80|identity:8080` pour `IDENTITY_UPSTREAM`, dans l'esprit des listes d'hôtes autorisés. À défaut, borner le port et vérifier la résolution (`nslookup <hôte> 127.0.0.11`) avant l'écriture.
- **m2 — Échec du rechargement : fichier et nginx divergent** (`frontend/docker/taskora-upstream:154-167`). Si `nginx -s reload` échoue, `set -e` sort sans restaurer `.prev` et sans message propre au script. Le fichier, et donc `show`, annonce la nouvelle valeur alors que nginx sert l'ancienne. Le prochain redémarrage appliquera la nouvelle valeur sans bruit, ce qui est l'inverse de la garde voulue. Le délai de 10 s sans nouveau worker laisse le même état ambigu. Correction proposée :
  - `nginx -s reload || { mv -f "$UPSTREAMS_FILE.prev" "$UPSTREAMS_FILE"; die "reload en échec : ancien fichier restauré"; }` ;
  - en cas de délai dépassé, un message qui dit explicitement que le fichier contient la nouvelle valeur ;
  - supprimer `.prev` après un succès.
- **m3 — Fichier non canonique accepté** (`frontend/docker/taskora-upstream:72-80`, `read_value`). `load` lit la première ligne qui correspond et ignore tout le reste. Une ligne en double, ou n'importe quelle directive ajoutée à la main, passe donc la validation au démarrage. `show` peut alors mentir : c'est démontré au §3, où `show` affiche `board` pendant que nginx sert `api`. Correction proposée : dans `load`, comparer le fichier octet pour octet à `render` après lecture, et refuser sinon (au démarrage comme dans `set`).
- **m4 — Recréation depuis l'environnement trop discrète** (`frontend/docker/taskora-upstream:118`). Sur un volume neuf ou un fichier supprimé, l'ancien amont peut revenir si `.env` n'est pas à jour, et ce cas n'est journalisé qu'en information. Correction proposée : passer ce message en `WARN` et rappeler le contrôle `show` et marqueur ; ajouter ce cas à la procédure (R1).
- **m5 — CI : un contrôle par le marqueur manque, et la recréation n'est pas exercée** (`.github/workflows/board-compat.yml:266`). En passe 2, la commutation est suivie immédiatement du redémarrage. Le marqueur n'est donc contrôlé qu'après le redémarrage, alors que le §6.2 point 2 demande un contrôle après **chaque** commutation et **chaque** redémarrage. De plus, la recréation de `web` (`up -d --force-recreate --no-deps web`), annoncée comme sûre dans `docker-compose.yml:101`, n'est jamais jouée. Elle a été vérifiée à la main dans cette revue. Correction proposée :
  - en passe 2, un `RoutingCompatTest` court (ou une sonde du marqueur sur une route de T1) entre la commutation et le redémarrage ;
  - une recréation en passe 3 ou 4, avec la même assertion `effective`.
- **m6 — Aucune voie de récupération documentée quand le fichier est invalide.** `web` boucle au démarrage, et `exec` est alors impossible. Correction proposée :
  - documenter `docker compose run --rm --no-deps --entrypoint sh web -c '…'` pour réécrire le fichier depuis l'environnement (ou supprimer `upstreams.conf`) ;
  - ou ajouter `taskora-upstream init --from-env` exécutable sans nginx.

  Côté documentation, ce point relève de BackAli (R1).

## 6. Intégrité des tests

- `git diff --name-only 4bb1030..HEAD` : un seul fichier de test touché, `services/board-service/src/test/java/com/taskora/board/config/NginxClaimListenerStaticTest.java`, et seulement par `8bbe259`. `a733379` ne touche **aucun** fichier de test. Il n'y a ni `@Disabled`, ni hypothèse, ni exclusion Surefire, ni seuil modifié.
- Modification autorisée (docs/ci/requests/backend.md §B8 point 5 ; workorder T2 §6.2 point 4) : elle **durcit** le test, qui passe de 8 à 16 méthodes, sans aucune méthode retirée.
  - `proxy_pass` qui correspondait à `\$\w+`, avec un `set` vers `http://${BOARD_T1_UPSTREAM}` : remplacé par `claimProxyPassHasFixedUri`. Cette méthode exige un seul `proxy_pass` à toute profondeur, enfant direct, d'argument **exactement** `$claim_upstream/internal/invitations/claim`. `claimUsesT1Upstream` exige en plus que **toute** définition de `$claim_upstream` (location ou server) vaille exactement `http://$upstream_board_t1`. C'est plus strict que l'ancien contrôle, qui acceptait n'importe quelle variable et un `set` parmi d'autres.
  - « `${BOARD_T1_UPSTREAM}` × 2 » : remplacé par `upstreamVariableCounts`. On y retrouve `$upstream_board_t1` × 2, auquel s'ajoutent `t2` à `t5` × 1, `$upstream_identity` × 2 et `$identity_write_freeze` × 1, avec une borne de mot qui exclut `$upstream_board_t10`.
  - Nouveaux contrôles : POST seul, avec `if` placé avant le `proxy_pass` ; aucun motif envsubst ; `include` unique au premier niveau, avant tout `map` et tout `server` ; aucune variable d'amont définie dans `nginx.conf` ; clé du `map` de gel ; relais de chaque tranche et d'identity par `set` puis `proxy_pass`.
  - Les contrôles A1 et A2 (écoute 8088, refus de `/internal/` sur le port 80, journaux sans secret) sont inchangés.
- Une remarque sans incidence sur le verdict. `assertRelaysThrough` appelle `d.args().getFirst()` sans vérifier que la liste n'est pas vide, dans le prédicat de `indexOf`. Un `set` sans argument lèverait une exception au lieu d'un échec d'assertion lisible. Le test échouerait de toute façon.
