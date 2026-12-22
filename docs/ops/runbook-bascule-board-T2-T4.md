# Runbook d'exploitation — bascules T2, T3 et T4 de board-service — pile locale `taskora`

Auteur : Manuel (DevOps), 10/12/2026. Statut : **runbook rédigé, rien n'est lancé**. Aucune étape marquée **[GO]** ne s'exécute sans le « go » de l'utilisateur donné **au moment de la lancer**.

- Cible : pile Docker locale `taskora` du Mac de l'utilisateur, checkout `/Users/macos/Sites/TrelloScoplan`, détaché sur **`8ec276d`** (PR #30, T4). Ce commit ne contient **pas** T5 (PR #36) : ce runbook ne déploie pas T5.
- Suite de [plan-deploiement-2026-12-N2-api-T2.md](plan-deploiement-2026-12-N2-api-T2.md) (même format, mêmes conventions, mêmes interdits).
- Références : [board-migration.md](../architecture/board-migration.md) §3, §5.2, §6, §7, §8, §9 ; [workorder T2](../specs/phase-3-board-workorder-t2.md) §1, §1.3 point 12, §9 ; [workorder T3](../specs/phase-3-board-workorder-t3.md) §1 ; [workorder T4](../specs/phase-3-board-workorder-t4.md) §1 et §10 ; [decisions.md](../specs/decisions.md) ; `docker-compose.yml` et `docker/mariadb/initdb.d/10-taskora-init.sh` **lus à `8ec276d`**.
- **État au 11/12/2026, après la [répétition U9a2 du 11/12](../reviews/2026-12-11-board-t2-t4-rehearsal-u9a2.md)** : RB0–RB9 de T2 réussi en un seul passage sous D-U9-a-2 (**P8 franchie**, 0 × 5xx, aucun défaut de board) ; T3 réussie (**P4-T3 franchie**) ; T4 : RB0–RB9 tenus, mais le rejeu de l'init (variante A) fait servir 3 × 500 par board (T1, T2) : **P4-T4 non déclarée franchie**, variante B recommandée (N-SQL). **14/12/2026 : G-T4-SQL tranchée (variante B), exercée sur pile neuve ([répétition G-T4-SQL du 14/12](../reviews/2026-12-14-board-t4-grant-variante-b.md)) : 0 × 5xx pendant le `GRANT`, seul droit ajouté `INSERT`, RB0–RB9 de T4 rejoués en un passage : P4-T4 franchie (Paul).** Avant le go de T2 restent : PC et ses contrôles (D-SURV-PC), P7, Q7, go de l'utilisateur.
- *Historique* : **Aucun go de T2 n'était possible avec ce document au 11/12 matin.** La répétition de T2, rejouée le 11/12 avec une charge réaliste ([répétition du 11/12](../reviews/2026-12-11-board-t2-rehearsal-rb2-replay.md)), ne montre **aucun défaut de board-service** (6 commutations sous charge, 0 × 5xx servi par board, positions contiguës sur toutes les listes servies par board). Mais **aucun passage RB0–RB9 complet** n'a été obtenu : Symfony seul produit encore des 500 (1020) et un doublon de position à 8 op/s (RUN5 : RB7 non probant ; RUN6 : V1 = 1 en RB4, créé par Symfony après le retour). **P8 non franchie.** **Décision de l'utilisateur du 11/12/2026 (D-U9-a-2 = option 1, [decisions.md](../specs/decisions.md))** : RB2, RB4 et RB7 sont jugés sur ce que sert board-service seul (workorder T2 §9, « Critère D-U9-a-2 ») ; les 500 et doublons de position servis par Symfony sont consignés à part (R-SYM), sans arrêt. Répétition RB0–RB9 de T2 à rejouer en un seul passage, puis T3 et T4.
- **Décision de l'utilisateur du 10/12/2026 (D-T2T4-SURV, [decisions.md](../specs/decisions.md))** : pour T2, T3 et T4, `verify=check` à **T+1 h et T+4 h** après chaque bascule (au lieu de T+1 h, T+24 h, T+48 h) ; **plus d'annonce T-24 h** (aucun utilisateur) ; la tranche suivante peut partir dès que ces deux contrôles sont conformes. Le go explicite au moment de lancer chaque bascule reste dû. **Phase commune (D-SURV-PC, 11/12/2026)** : alignée sur T+1 h et T+4 h (recommandation de Paul, passée sans objection de l'utilisateur, non confirmée expressément ; redevient T+24 h sur sa demande).
- Mesures reportées par Paul le 10/12/2026 depuis la [répétition du 10/12](../reviews/2026-12-10-board-t2-t4-rollback-rehearsal.md) (index au §11). Les marqueurs `À CONFIRMER (répétition)` restants portent sur des points **non exercés** par cette répétition (arrêtée en RB2 de T2) : ils doivent être levés par la prochaine répétition, avant le go de T2.

## 0. Ce qu'il faut savoir avant de lire

1. **L'image `board` d'exploitation ne contient pas le code T2–T4** (image `92c4286b314a`, construite le 07/12 depuis `fe15fd5`). Basculer T2 sur `board:8080` aujourd'hui enverrait les listes et les cartes à un service qui ne les connaît pas. Il faut d'abord la **phase commune** (§3) : recréer `board` pendant que T1 est dessus.
2. **`taskora-upstream` n'impose aucun ordre** (constaté dans le script à `8ec276d` : liste fermée de valeurs par clé, aucune règle entre tranches). Rien n'empêche `set BOARD_T3_UPSTREAM=board:8080` alors que T2 est sur `api:80`, ni un retour de T1 avant T2. La règle LIFO et les dépendances (T3 et T4 exigent T2 basculée) sont **de la discipline de procédure** : chaque étape ci-dessous contient la garde à contrôler à la main.
3. **En exploitation, pas de marqueur d'amont.** `X-Taskora-Backend` n'existe que si `BOARD_ROUTING_MARKER=on` (CI, recette) ; ce n'est pas le cas ici et on ne recrée pas `board` pour cela. Le journal de l'écoute 8088 (`upstream=`) ne prouve que **T1** (il relaie seulement le claim). Pour T2 à T4, la preuve d'amont se fait par le **comportement** d'une route (§2.7). Le texte de board-migration.md §5.2 (« journal 8088 et comportement des routes ») est donc insuffisant à lui seul pour T2–T4.
4. **Rejouer `db-init` n'est pas neutre.** Le script fait `REVOKE ALL PRIVILEGES` puis `GRANT` pour **`identity` et `board`** dans une même session, sans transaction (SQL de `10-taskora-init.sh`). Il existe donc une fenêtre de quelques millisecondes pendant laquelle ces deux comptes n'ont plus leurs droits sur `taskora.*` (HYPOTHÈSE : les droits de table et de colonne se révoquent à la requête suivante, sans attendre la reconnexion). À mesurer (§6.3). Et **tout rejeu ultérieur sans `BOARD_GRANT_COMMENT_FILES=on` retire le droit `INSERT` sur `attachment`** accordé pour T4.
5. **`docker compose config` sans filtre `jq` affiche les secrets de `.env`.** Toujours `… --format json | jq '<service>.environment.<clé>'`, jamais seul.
6. **Deux redémarrages du démon ou de la machine en 3 jours** (08/12 04:34 UTC, 10/12 08:55 UTC, cause non établie). Chaque go est précédé d'un pré-contrôle de stabilité (§2.2). Après un redémarrage, `web` relit le fichier d'amonts du volume `web_upstreams` : une bascule en cours survit, ce qui est voulu mais doit être **constaté** (`show`).
7. **`taskora-upstream show` affiche 7 clés** avec l'image `web` de `8ec276d` (pas de `TRASH_PURGE_OWNER`, qui arrive avec T5). Les passages de board-migration.md §5.2 sur l'interrupteur de purge ne s'appliquent pas ici.
8. **Un changement visible pour l'utilisateur à T2 : les heures d'échéance (E31).** board-service lit et écrit `card.due_date` en UTC ; Symfony les relit avec un décalage (−1 h l'hiver, −2 h l'été). Après T2, les échéances existantes peuvent s'afficher avec 1 h d'écart par rapport à aujourd'hui (3 902 échéances à 08 h stockées, mesure n° 2). Un retour arrière rend l'ancien affichage. À annoncer (§2.9).

## 1. Principes

1. **Une seule chose à la fois.** Ordre : phase commune (PC) → T2 → (T+1 h et T+4 h conformes) → T3 → (idem) → T4 → (idem). Aucune autre recréation (`api`, `web`, `board`, `identity`), aucun D1, aucune autre commutation pendant la surveillance d'une tranche (jusqu'au contrôle de T+4 h conforme). Hors périmètre : T5. **Décision de l'utilisateur du 10/12/2026 (D-T2T4-SURV, [decisions.md](../specs/decisions.md))** : la surveillance de 48 h est remplacée par deux contrôles, T+1 h et T+4 h.
2. **Dépendances.** T3 et T4 exigent T2 basculée **et ses contrôles de T+1 h et T+4 h conformes** (P3-T3, P3-T4, lues avec D-T2T4-SURV : « 48 h stables » devient « T+1 h et T+4 h conformes »). T4 ne dépend techniquement que de T2, mais l'ordre T2 → T3 → T4 est maintenu pour garder la règle LIFO simple.
3. **Pas d'annonce pour T2, T3 et T4** (**Décision de l'utilisateur du 10/12/2026 (D-T2T4-SURV, [decisions.md](../specs/decisions.md))** : l'application n'a pas d'utilisateurs ; dispense D4 donnée). Le texte du §2.9 reste en réserve si des utilisateurs arrivent avant une bascule. **Le go explicite au moment de lancer chaque bascule reste dû.**
4. **Go de l'utilisateur au moment de lancer** toute étape marquée **[GO]**. Un accord général ne suffit pas. Les points d'accord sont numérotés G… (§8).
5. **`verify`** : `baseline` à T-10 min de chaque tranche (fichier dédié, hors dépôt), puis `check` à T0+1 min (contrôle à chaud de la bascule), puis **T+1 h et T+4 h** (D-T2T4-SURV ; remplace T+1 h, T+24 h, T+48 h). La tranche suivante peut partir dès que les deux contrôles sont conformes. Code 0 = vert ; 2 = invariant violé ou écart en hausse ; 1 = erreur technique (board-migration.md §8).
6. **Règle LIFO (retour arrière).** T4 avant T3, T3 avant T2, T2 avant T1. Les configurations « T1 sur Symfony, T2 sur board » et « T2 sur Symfony, T3 sur board » ne sont ni répétées ni autorisées. « T1, T2, T4 sur board et T3 sur Symfony » est autorisée (workorder T4 §1).
7. **Interdits, quelle que soit la réponse** : `docker compose up -d` sans nom de service (et `--profile … up` sans nom), `down`, `down -v`, `docker volume prune`, `docker system prune --volumes`, suppression d'un volume, arrêt ou redémarrage d'un autre projet Docker (`scoplan-*`, `traefik`, `ubix-*`, `tef-prep-*`, `taskora-rehearsal`, `taskora-e2e`), lecture ou affichage de `.env` et `backend/.env`, `docker compose config` sans filtre `jq`, `docker-compose.board-dev.yml` (publierait 8083 et 8088), commuter en passant par `.env` puis `up -d web` (ne commute plus rien depuis N2).
8. **Aucune modification de `.env` sans accord**, jamais en l'affichant (§2.8).

## 2. Conventions, outils et contrôles communs

### 2.1 Dossier, session, verrou
```
cd /Users/macos/Sites/TrelloScoplan
D=~/taskora-backups/bascule-board-2026-12          # 0700 ; contient des secrets et des données : ne pas lire, ne pas citer (nombres de sortie exceptés)
mkdir -p -m 700 "$D"
```
Toutes les commandes `docker compose` partent de ce répertoire, projet `taskora`, sans `-p` ni `-f`.

**Verrou des commandes Docker lourdes** (build, dump, `verify`, `run`) : même convention que le plan N2 (§0.1) et le workorder T4 §1.2, répertoire créé par `mkdir`, avec `timeout 20 docker version` avant. Le chemin du verrou cité dans ces documents est un dossier de travail **de session** (`/private/tmp/claude-501/s/…/scratchpad/docker-build.lock`) qui peut avoir disparu : prendre le chemin en vigueur le jour J. Aucune répétition (`-p taskora-rehearsal`) ni build d'un autre agent ne doit tourner pendant une étape lourde (incident du 07/12 : builds parallèles, Docker Desktop bloqué).

### 2.2 Pré-contrôle de stabilité (avant **chaque** go ; lecture seule)
```
timeout 20 docker version >/dev/null && echo docker-ok
sysctl -n kern.boottime ; uptime
df -h /System/Volumes/Data | tail -1                      # >= 5 Gio libres exigés (relevé du 10/12 : 146 Gio)
docker ps --filter label=com.docker.compose.project=taskora --format '{{.Names}} {{.Status}}'
for s in web board identity api database converter; do docker inspect taskora-$s-1 \
  --format '{{.Name}} started={{.State.StartedAt}} restarts={{.RestartCount}} health={{if .State.Health}}{{.State.Health.Status}}{{else}}-{{end}}'; done
docker compose exec -T web taskora-upstream show
```
Critères de go : 6 conteneurs en marche, `restarts=0`, `healthy` partout où il y a un healthcheck ; `StartedAt` de `database` et `converter` **inchangés** depuis le dernier relevé (sinon le démon a redémarré : **stop**, cause à chercher avant tout go) ; `show` conforme à l'état attendu de l'étape ; disque suffisant ; `timeout 20 docker version` répond.
**Proposition à valider (Q7)** : au moins **24 h sans redémarrage du démon** avant chaque go, et aucune bascule si la machine a redémarré depuis la fin de la surveillance précédente sans cause connue.

Relevé d'identifiants, à refaire avant chaque étape qui touche la pile (sert de référence pour les « mêmes `Id` et `StartedAt` ») :
```
ids() { for s in web board identity api database converter; do echo "$s $(docker inspect taskora-$s-1 --format '{{.Image}} {{.Created}} {{.State.StartedAt}}')"; done; }
ids > "$D/<etape>-ids-avant.txt"          # puis, après l'étape : ids | diff "$D/<etape>-ids-avant.txt" -
```
Le relevé complet (nombres, dates, identifiants ; jamais de valeur de variable) suit le format du plan N2 §0.2 : `docker inspect … --format 'img=… created=… started=… restarts=… health=…'`, `show`, `git rev-parse HEAD`, dans `$D/<etape>-avant.txt` (`umask 077`).

### 2.3 Fonctions de session (à coller une fois par session ; aucun secret)
```
BASE=http://127.0.0.1:8080
dbq() { docker compose exec -T database sh -c 'exec mariadb -uroot -p"$MARIADB_ROOT_PASSWORD" -N -e "$0"' "$1"; }   # le mot de passe reste dans le conteneur
amonts() { docker compose exec -T web taskora-upstream show; }
outbox() {
  dbq 'select concat("outbox board ",destination," ",status,"=",count(*)," plus_ancien_s=",coalesce(max(timestampdiff(second,available_at,utc_timestamp())),0)) from board.outbox_message where status<>"DELIVERED" group by destination,status'
  dbq 'select concat("outbox identity ",destination," ",status,"=",count(*)," plus_ancien_s=",coalesce(max(timestampdiff(second,available_at,utc_timestamp())),0)) from identity.outbox_message where status<>"DELIVERED" group by destination,status'
  dbq 'select concat("FAILED total=",(select count(*) from board.outbox_message where status="FAILED")+(select count(*) from identity.outbox_message where status="FAILED"))'
}
# Trois nombres : board PENDING, board FAILED, claims identity PENDING (requêtes de check-t1.sh / check-n2.sh)
attente_outbox() { # attente_outbox SECONDES_MAX ; code 0 si les trois nombres sont à 0
  n=0; while [ "$n" -lt "$1" ]; do
    p=$(dbq 'select count(*) from board.outbox_message where status="PENDING"'); f=$(dbq 'select count(*) from board.outbox_message where status="FAILED"')
    c=$(dbq 'select count(*) from identity.outbox_message where status="PENDING" and destination="symfony-invitations"')
    echo "$(date -u +%H:%M:%S) board PENDING=$p FAILED=$f ; claims identity PENDING=$c"
    [ "$p" = 0 ] && [ "$f" = 0 ] && [ "$c" = 0 ] && return 0; n=$((n+5)); sleep 5; done; return 1; }
claim() { # claim sans effet (userId inconnu) : montre l'amont de T1 dans le journal de l'écoute 8088
  EID=$(uuidgen | tr 'A-Z' 'a-z')
  docker compose exec -T -e EID="$EID" api sh -c 'curl -s -w " %{http_code}\n" -X POST -H "Content-Type: application/json" -H "X-Internal-Secret: $INTERNAL_SECRET_IDENTITY_TO_BOARD" -d "{\"eventId\":\"$EID\",\"userId\":2147483000,\"email\":\"sonde@exemple.test\"}" http://web:8088/internal/invitations/claim'
  docker compose logs --no-color --tail 20 web | grep 'upstream=' | tail -1; }
```
Attendu de `claim` : `404` « Utilisateur introuvable. » et une ligne de journal `upstream=<ip>:8080/404` (T1 sur board) ou `upstream=<ip>:80/404` (T1 sur Symfony). Le secret est lu dans le conteneur, jamais affiché. Réserve du plan N2 (risque 11) : l'effet exact du claim de sonde sur la table de reçus de Symfony n'a pas été relu ; HYPOTHÈSE : aucun effet.

`outbox` affiche aussi les lignes `HELD` (événements de domaine gardés, **normaux**, pas une alerte). Les seuils portent sur `PENDING` et `FAILED`.

### 2.4 Sondes continues et seuil de coupure
Méthode (**identique à la répétition du 10/12** : 10 requêtes/s par route, de 3 s avant à 15 s après la commande ; routes `/api/boards` (T1), `/api/me`, `/api/health` et, pour T2, `GET /api/lists/{id}/cards` — `GET /api/boards/{id}/lists` n'existe pas, 405) : une boucle `curl` par route, environ 10 requêtes/s, délai 2 s, **tout code HTTP est une réponse** (401 compris), `000` = sans réponse.
```
SONDES=""
sonde_start() { # sonde_start ETIQUETTE chemin... ; fichiers $D/sonde-ETIQUETTE-<k>.log
  e=$1; shift; k=0
  for u in "$@"; do k=$((k+1))
    ( while :; do echo "$(date -u +%H:%M:%S) $(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE$u")"; sleep 0.1; done > "$D/sonde-$e-$k.log" ) &
    SONDES="$SONDES $!"; echo "sonde $k : $u"
  done; }
sonde_stop() { kill $SONDES 2>/dev/null; SONDES=""; }
sonde_bilan() { # sonde_bilan ETIQUETTE ; nombres seulement, par route
  for f in "$D"/sonde-"$1"-*.log; do awk -v f="$(basename "$f")" '$2=="000"{z++} $2 ~ /^5/{e++} END{print f, "total="NR, "sans_reponse="z+0, "5xx="e+0}' "$f"; done; }
```
Routes sondées (sans jeton : un 401 prouve que nginx et l'amont répondent ; la sonde ne teste pas la logique) :

| Étiquette | Routes |
|---|---|
| PC, T2 | `/api/boards` (T1), `/api/boards/0/cards` (T2), `/api/me` (identity), `/api/health` |
| T3 | les précédentes + `/api/boards/0/labels` (T3) |
| T4 | les précédentes + `/api/cards/0/comments` (T4) |

Exemple : `sonde_start t2 /api/boards /api/boards/0/cards /api/me /api/health`.

**SEUIL FIGÉ par Paul le 10/12/2026** (workorder T2 §1.3 point 12) : **0 × 5xx et ≤ 5 sondes sans réponse par route** (0,5 s à 10 requêtes/s) à chaque commutation ; au-delà, aucune nouvelle commutation sans analyse. Mesure (workorder T2 §6.2 point 5, [répétition du 10/12](../reviews/2026-12-10-board-t2-t4-rollback-rehearsal.md) §3) : **10 commutations** par `taskora-upstream set` (5 de T1 à vide, 3 de T2 dont 2 sous charge d'écriture, 2 de T1 pendant la recréation de `board`) : **0 × 5xx et 0 sonde sans réponse** sur chaque route ; commande de 0,26 à 0,41 s ; charge de l'hôte sur 1 min de 2,5 à 5,7. A7 (≤ 2,0 s) ne s'applique plus qu'à une **recréation** de `web`.
Pendant que ce seuil n'est pas figé, **aucun go de bascule** : c'est une condition d'entrée de PC et de chaque tranche.

### 2.5 Requêtes de contrôle de `verify`
Première exécution d'une série : dossier de baseline dédié, droits à reprendre à l'identique de ce qui a servi pour `verify-t1` (le conteneur tourne en 10001 ; la répétition a utilisé un dossier en `0777` hors dépôt : en exploitation, préférer `chown 10001` du dossier, à défaut `0777` sur ce seul dossier, jamais sur `~/taskora-backups`).
```
mkdir -p -m 700 "$D/verify-t2"        # idem verify-t3, verify-t4
docker compose --profile board run --rm --no-deps -T -v "$D/verify-t2:/verify" board \
  --board.verify=baseline --board.verify.baseline-file=/verify/baseline.json ; echo "exit=$?"
docker compose --profile board run --rm --no-deps -T -v "$D/verify-t2:/verify" board \
  --board.verify=check --board.verify.baseline-file=/verify/baseline.json   > "$D/verify-check-t2-$(date -u +%m%d-%H%M).log" 2>&1 ; echo "exit=$?"
```
`run --rm --no-deps board` crée un conteneur jetable depuis l'image `taskora-board` courante : il ne touche pas au conteneur en service. Il charge une seconde JVM (mem_limit 768 Mio) : ne pas le lancer pendant une recréation. Pas de `-p`. Durée mesurée en répétition : 3,5 à 3,7 s (jeu synthétique ; plus long sur la base réelle de 15 000 cartes, HYPOTHÈSE < 30 s).
Lecture : V1 à V8 ; **V3, V4, V5, V7 = 0 avant toute tranche** (board-migration.md §8) ; écarts hérités tolérés tant qu'ils n'augmentent pas ; T3 : V6 sans hausse ; pas de V9. Seuls des nombres sont écrits.

### 2.6 Surveillance : script `check-t2.sh` (copie adaptée de `check-n2.sh`)
Source lue : `~/taskora-backups/identity-cutover-2026-12-04/check-n2.sh` (non exécuté). Copie dans `$D/check-t2.sh`, `chmod 700`, **jamais** modification de l'original. Adaptations par rapport à `check-n2.sh` :
1. **Étiquette** (`pc`, `t2`, `t3`, `t4`) et **instant T0** passés en arguments : plus de valeurs par défaut figées sur une date.
2. **Dossier de baseline** par tranche (`verify-t2`, `verify-t3`, `verify-t4`) ; pour `pc`, la baseline de T1 (`identity-cutover-2026-12-04/verify-t1/baseline.json`).
3. **Sortie** `verify-check-<étiquette>-<mmjj-hhmm>.log` et grep final sur **le fichier créé** (et non un motif de date : `check-n2.sh` ratait les fichiers à cheval sur minuit UTC).
4. `Id` d'image, `StartedAt`, `restarts` et santé des **six** conteneurs.
5. Outbox : `PENDING` et `FAILED` ; `HELD` compté à part (normal).
6. Compteur d'interblocages abandonnés (`board.tx.retry.exhausted`) lu sur le port de gestion de `board` : À CONFIRMER (répétition) pour le nom exact de la métrique et son exposition (la forme Prometheus n'est pas produite ; forme `actuator/metrics/…`).
7. Les 5xx de `web` sont comptés **depuis T0**, par route (chemin seulement) ; le journal de `web` repart de la recréation du 09/12 13:33 UTC et inclut les sondes.

```
#!/bin/bash
# Surveillance des bascules board T2-T4 (copie adaptée de check-n2.sh). Nombres seulement.
# Usage : check-t2.sh ETIQUETTE(pc|t2|t3|t4) T0_UTC(2026-12-14T09:00:00Z) [DOSSIER_BASELINE]
set -u -o pipefail
cd /Users/macos/Sites/TrelloScoplan || exit 1
LABEL="${1:?etiquette pc|t2|t3|t4}"; SINCE="${2:?T0 UTC, ex. 2026-12-14T09:00:00Z}"
D="$HOME/taskora-backups/bascule-board-2026-12"
if [ "$LABEL" = pc ]; then BASEDIR="${3:-$HOME/taskora-backups/identity-cutover-2026-12-04/verify-t1}"; else BASEDIR="${3:-$D/verify-$LABEL}"; fi
db() { docker exec taskora-database-1 sh -c 'exec mariadb -uroot -p"$MARIADB_ROOT_PASSWORD" -N -e "$0"' "$1"; }
echo "controle $LABEL a $(date -u +%H:%M:%S) UTC, depuis $SINCE"
docker ps --filter label=com.docker.compose.project=taskora --format '{{.Names}} {{.Status}}'
echo "sante: $(curl -s -m 5 -o /dev/null -w '%{http_code}' http://127.0.0.1:8080/api/health)"
echo "amonts: $(docker exec taskora-web-1 taskora-upstream show 2>&1 | tr '\n' ' ')"
for s in web api board identity database converter; do
  echo "$s: img=$(docker inspect taskora-$s-1 --format '{{.Image}}' | cut -c8-19) $(docker inspect taskora-$s-1 --format 'StartedAt={{.State.StartedAt}} restarts={{.RestartCount}} health={{if .State.Health}}{{.State.Health.Status}}{{else}}-{{end}}')"
done
echo "requetes web: $(docker logs --since "$SINCE" taskora-web-1 2>&1 | grep -cE '" [0-9]{3} ') ; 5xx: $(docker logs --since "$SINCE" taskora-web-1 2>&1 | grep -cE '" 5[0-9]{2} ')"
docker logs --since "$SINCE" taskora-web-1 2>&1 | grep -E '" 5[0-9]{2} ' | sed -E 's/^.*"([A-Z]+ [^ ?]+)[^"]*" (5[0-9]{2}).*/\1 \2/' | sort | uniq -c | head
echo "404: $(docker logs --since "$SINCE" taskora-web-1 2>&1 | grep -cE '" 404 ') ; 403: $(docker logs --since "$SINCE" taskora-web-1 2>&1 | grep -cE '" 403 ')"
echo "ERROR: board $(docker logs --since "$SINCE" taskora-board-1 2>&1 | grep -c ' ERROR ') identity $(docker logs --since "$SINCE" taskora-identity-1 2>&1 | grep -c ' ERROR ') api $(docker logs --since "$SINCE" taskora-api-1 2>&1 | grep -ciE 'error|critical|exception')"
db 'select concat("outbox board ",destination," ",status,"=",count(*)," plus_ancien_s=",coalesce(max(timestampdiff(second,available_at,utc_timestamp())),0)) from board.outbox_message where status in ("PENDING","FAILED") group by destination,status'
db 'select concat("outbox board HELD (normal)=",count(*)) from board.outbox_message where status="HELD"'
db 'select concat("outbox identity ",destination," ",status,"=",count(*)," plus_ancien_s=",coalesce(max(timestampdiff(second,available_at,utc_timestamp())),0)) from identity.outbox_message where status in ("PENDING","FAILED") group by destination,status'
db 'select concat("FAILED total=",(select count(*) from board.outbox_message where status="FAILED")+(select count(*) from identity.outbox_message where status="FAILED"))'
# À CONFIRMER (répétition) : nom exact de la métrique d'interblocages abandonnés
docker exec taskora-board-1 bash -c 'exec 3<>/dev/tcp/127.0.0.1/8091; printf "GET /actuator/metrics/board.tx.retry.exhausted HTTP/1.0\r\nHost: localhost\r\n\r\n" >&3; cat <&3' 2>&1 | tail -1 | cut -c1-200
OUT="$D/verify-check-$LABEL-$(date -u +%m%d-%H%M).log"
docker compose --profile board run --rm --no-deps -T -v "$BASEDIR:/verify" board --board.verify=check --board.verify.baseline-file=/verify/baseline.json > "$OUT" 2>&1
echo "verify=check exit=$?"
grep -hE 'V[0-9]\.|verify\.regressed' "$OUT" | tail -13 | sed -E 's/^.*: //' | tr '\n' ' '; echo
```
Échéances (à partir de T0, ou de la fin de PC pour `pc`) : contrôle immédiat à T0+15 min, puis **T+1 h et T+4 h** pour `t2`, `t3`, `t4` (D-T2T4-SURV) et pour `pc` (D-SURV-PC, 11/12/2026). Lancement à la main, ou tâche `launchd`/`cron` **seulement sur accord (G-S)**. Je n'en crée pas sans accord.

### 2.7 Preuve de l'amont en exploitation (T2, T3, T4)
Faute de marqueur (§0 point 3), on prouve l'amont par une réponse que **seul board-service** donne. Il faut un compte de recette et un **tableau de recette** dédié (G-R) ; le jeton est obtenu **sans saisie en session d'agent** par `source docs/ops/scripts/recette.sh; jeton_recette` (mot de passe lu dans le trousseau macOS, entrée `taskora-recette`, compte `$RECETTE_EMAIL` ; variante `jeton_recette 2` : `taskora-recette-2`, `$RECETTE_EMAIL_2`, exporte `TOKEN2`), jamais affiché, écrit ni passé en argument. L'utilisateur crée l'entrée une fois, dans son terminal : `security add-generic-password -s taskora-recette -a "$RECETTE_EMAIL" -w`. Le tableau de recette se prépare par `bash docs/ops/scripts/recette-prepare.sh` (idempotent, tableau `RECETTE-T2-T5`, écrit en production : à lancer après le go de G-R) et se retire par `recette-nettoie.sh`. Variante manuelle (terminal de l'utilisateur) :
```
read -rs -p 'mot de passe du compte de recette : ' PW; echo
TOKEN=$(printf '{"email":"%s","password":"%s"}' "$RECETTE_EMAIL" "$PW" | curl -s -X POST -H 'Content-Type: application/json' -d @- $BASE/api/auth/login | jq -r '.token'); unset PW   # À CONFIRMER (répétition) : nom du champ du jeton
api() { curl -s -m 5 -w ' %{http_code}\n' -H "Authorization: Bearer $TOKEN" "$@"; }
```
Preuves candidates (À CONFIRMER (répétition) : **mesurer le couple code/corps renvoyé par chaque amont avec ces requêtes, puis figer ici la valeur attendue de board-service et celle de Symfony**) :

| Tranche | Requête sur le tableau de recette | board-service (attendu) | Symfony (pour comparaison) |
|---|---|---|---|
| T1 | `claim` (§2.3) | journal `upstream=<ip>:8080/404` | `…:80/404` |
| T2 | `GET /api/cards/{id}` d'une carte de recette avec échéance `2026-12-01T16:00:00.000Z` | `dueDate` en `…+00:00` (E31) | décalage de Paris |
| T2 | `GET /api/cards/abc` | 404 `{"error":"Ressource introuvable."}` (E12) | À CONFIRMER (non mesuré le 11/12 ; Symfony attendu sur le modèle de T4 : 404 avec un message de paramètre de route) |
| T3 | `POST /api/boards/{recette}/labels` avec `{"name":"x","color":"<21 caractères>"}` | 400 `{"error":"Couleur invalide."}` (E22), **mesuré le 11/12** | 500 `{"error":"Erreur interne du serveur."}`, aucune écriture, **mesuré le 11/12** |
| T4 | `DELETE /api/comments/abc` | 404 `{"error":"Ressource introuvable."}` (E12), **mesuré le 11/12** | 404 `{"error":"The value for the \"id\" route parameter is invalid."}`, **mesuré le 11/12** |

N'utiliser **aucune** preuve qui écrirait si l'amont était le mauvais (par exemple `content` non chaîne sur un commentaire : Symfony le convertirait et créerait un commentaire). En plus : le journal `board` (`docker compose logs --since <T0> board`) et les métriques du port 8091 doivent montrer du trafic de la tranche ; méthode exacte À CONFIRMER (répétition).

### 2.8 Alignement de `.env` après chaque commutation (règle de board-migration.md §5.2)
`.env` doit refléter `show`, pour qu'un volume `web_upstreams` recréé (`down -v`, perte du volume) reparte sur le bon amont. **Action de l'utilisateur, ou soumise à son accord (G-ENV) ; le fichier n'est jamais lu ni affiché.** Variables concernées : `BOARD_T2_UPSTREAM`, `BOARD_T3_UPSTREAM`, `BOARD_T4_UPSTREAM` (à `board:8080` après la commutation, à `api:80` après un retour arrière) ; `BOARD_GRANT_COMMENT_FILES` pour T4 (§6.3).
Si l'utilisateur donne son accord pour que je modifie le fichier, sans l'afficher :
```
( umask 077; cp -p .env "$D/env-avant-<etape>" )            # copie 0600 dans le dossier 0700 ; ne pas lire
grep -c '^BOARD_T2_UPSTREAM=' .env                           # 1 attendu (nombre seulement)
sed -i '' 's/^BOARD_T2_UPSTREAM=.*/BOARD_T2_UPSTREAM=board:8080/' .env     # si le compte vaut 0 : printf '\nBOARD_T2_UPSTREAM=board:8080\n' >> .env
```
Contrôle (aucun secret : une seule clé filtrée) :
```
env | grep -cE '^(IDENTITY_UPSTREAM|IDENTITY_WRITE_FREEZE|BOARD_T[1-5]_UPSTREAM|BOARD_GRANT_COMMENT_FILES)='      # attendu 0 : l'environnement du shell l'emporterait sur .env
docker compose config --format json | jq '.services.web.environment'
```
Attendu **exactement** : `IDENTITY_UPSTREAM=identity:8080`, `IDENTITY_WRITE_FREEZE=off`, `BOARD_T1_UPSTREAM=board:8080`, puis T2 à T5 égaux à `show` (T5 reste `api:80`). Une divergence n'a aucun effet sur les conteneurs en marche (ils n'ont pas été recréés) : c'est un **risque de retour silencieux** si `web_upstreams` est perdu. Modifier `.env` ne recrée rien tant qu'on n'exécute pas `up`.

### 2.9 Annonce (texte)
**PC (courte, si l'utilisateur ne dispense pas)** : « Maintenance technique du service des tableaux le <date> vers <heure> (heure de Paris), environ 10 minutes. Aucune coupure attendue ; une erreur isolée au chargement d'une page est possible : recharger la page. »
**Tranche T2** : « Le <date> à <heure> (heure de Paris), la gestion des listes et des cartes (création, déplacement, archivage, corbeille, historique) passe sur le nouveau service. Aucune coupure attendue ; au pire, une erreur isolée pendant quelques secondes : recharger la page. **Les heures d'échéance des cartes peuvent s'afficher avec 1 h d'écart par rapport à aujourd'hui (correction d'un décalage de fuseau).** Surveillance pendant 4 h ; retour à l'ancien fonctionnement possible en quelques secondes, avec retour à l'ancien affichage des échéances. »
**Tranche T3** : « … étiquettes, champs personnalisés et listes de tâches (checklists) … » (même forme, sans la phrase sur les échéances).
**Tranche T4** : « … commentaires, mentions et fichiers joints aux commentaires … Un envoi de fichier dans un commentaire peut afficher une erreur « réessayez » si le stockage de fichiers ne répond pas. »

### 2.10 Seuils d'alerte (board-migration.md §9) et réaction
| Signal | Source | Seuil d'alerte | Réaction |
|---|---|---|---|
| 5xx de la tranche | journal de `web` (`check-t2.sh`, sondes) | ≥ 1 | arrêt de tout autre changement ; analyse ; retour arrière proposé si répété |
| 404 / 403 inhabituels | journal de `web`, comparés aux 24 h précédant T0 (pas de semaine de référence : risque 21) | × 2 | vérifier la politique d'accès (spec §5.3) |
| Outbox board `PENDING` | `outbox`, `check-t2.sh` | plus ancien > 60 s | Symfony joignable ? secret ? |
| Outbox board `FAILED` | idem | ≥ 1 | idem |
| Claims d'identity `PENDING` / `FAILED` | `identity.outbox_message`, destination `symfony-invitations` (claim par `web:8088`, servi par l'amont de T1) | > 120 s ; ≥ 1 | `web` joignable ? amont de T1 sain ? empreintes des secrets ? |
| Interblocages abandonnés | `board.tx.retry.exhausted` (À CONFIRMER (répétition)) | ≥ 1 | analyse des verrous (B-ADR-4) |
| `verify` | T0+1 min, T+1 h, T+4 h (D-T2T4-SURV ; PC : idem, D-SURV-PC) | code ≠ 0 ; V1 ou V2 > 0 sous charge | retour arrière proposé ; V1/V2 > 0 = arrêt et remontée à l'utilisateur |
| Conteneurs | `check-t2.sh` | `restarts` ≠ 0, `StartedAt` ou `Id` inattendu, santé ≠ `healthy`, `database` ou `converter` redémarrés (démon) | arrêt, analyse avant toute étape suivante |
| Disque | `df` | < 5 Gio | aucune construction ni dump |
| Latence p95 | journal de `web` | suivi seulement (U5) | — |
Les journaux ne contiennent jamais de jeton, secret, mot de passe, contenu de commentaire ou de description : ne citer que des nombres.

## 3. Phase commune (PC) : recréer `board` avec le code T2–T4 pendant que T1 est dessus

**Objectif.** Embarquer le code T2–T4 dans l'image `board` d'exploitation, **sans changer de routage** (T2–T5 restent sur `api:80`). À faire **une seule fois**, avant la bascule de T2.

**Principe.** Recréer `board` coupe ses routes (JVM de 20 à 60 s, 502 possibles sur T1 et sur le claim 8088, ce qui violerait L5). On remet donc T1 sur Symfony (`api:80`) **avant**, on attend que les outbox soient vides, on recrée, on revient. `api:80` est le **port d'abri** : tant que T1 est sur Symfony, un échec de `board` n'a aucun effet visible.

**Séparée de T2 (recommandation ferme).** PC et T2 ne se font **pas** dans la même fenêtre :
- une seule chose à la fois : si T1 ou le claim se dégradent après PC, la cause est l'image (code T2–T4 chargé, JVM, mémoire), sans mélange avec le routage de T2 ;
- T2 démarre ensuite avec un `board` déjà éprouvé sous T1 (contrôles de T+1 h et T+4 h conformes, D-SURV-PC) ; **aucune recréation de `board` pendant la surveillance de T2** (le retour arrière de T2 ne se complique pas d'un retour d'image) ;
- la baseline de T2 est prise **après** PC ;
- conséquence sur la surveillance : PC a sa propre surveillance (`check-t2.sh pc`, T0+15 min, **T+1 h, T+4 h**, D-SURV-PC) ; la bascule de T2 n'a lieu qu'après le contrôle de T+4 h conforme. (Annonce de T2 supprimée par D-T2T4-SURV.)
Faite dans la même fenêtre que T2, PC ajouterait 2 commutations de T1, une recréation et un `verify` avant T0, et rendrait ambigu tout incident de la surveillance de T2.

### 3.1 Conditions d'entrée
1. Surveillance de N2 + `api` terminée et verte (**au plus tôt le 11/12/2026 ~14:09 UTC**, `check-n2.sh` à T+48 h sans alerte). Aucune autre recréation pendant ces 48 h.
2. Pré-contrôle de stabilité (§2.2) vert.
3. Checkout : `git rev-parse --short HEAD` = `8ec276d`, `git status --short | wc -l` = 0, `git diff --stat fe15fd5 8ec276d -- services/board-service/src/main/resources docker/mariadb | wc -l` = 0 (**constaté le 10/12** : aucune migration Flyway, init SQL inchangé ; `board` démarre donc sans migration).
4. Alignement `.env` (§2.8) : `docker compose config --format json | jq '.services.web.environment'` conforme ; `docker compose config --format json | jq '.services["db-init"].environment.BOARD_GRANT_COMMENT_FILES'` = `"off"`.
5. **seuil du §2.4 (figé)** (§2.4) : fixé.
6. Plus aucune répétition ni build lourd sur le même démon.

### 3.2 Étapes
**PC.1 Relevé « avant »** (lecture) : `releve` du §2.2 vers `$D/pc-avant.txt` ; `ids > $D/pc-ids-avant.txt` ; `docker inspect taskora-board-1 --format '{{.Image}}'` (attendu `sha256:92c4286b314a…`). Effet trafic : aucun.

**PC.2 Sauvegarde** **[GO G-PC1]** : dump de `taskora`, `identity`, `board`, comme le plan N2 §4.1 (`--single-transaction --quick --routines --triggers --events`, `umask 077`, fichier `$D/taskora-avant-pc.sql`, taille en octets, `Dump completed` = 1). Taille et durée : non mesurables en répétition (base synthétique) ; précédent du 04/12 ≈ 3 Mo. Effet trafic : charge d'E/S seulement.

**PC.3 Annonce** **[GO G-PC2]** (ou dispense). Fenêtre hors heures de pointe.

**PC.4 Étiqueter l'image actuelle, puis construire** **[GO G-PC3]** (sous verrou ; n'arrête rien)
```
docker tag "$(docker inspect taskora-board-1 --format '{{.Image}}')" taskora-board:avant-t2      # l'image RÉELLEMENT utilisée, pas « :latest »
docker image inspect taskora-board:avant-t2 --format '{{.Id}}'                                   # commence par sha256:92c4286b314a
docker compose build board
docker image inspect taskora-board:latest --format '{{.Id}} {{.Created}} {{.Size}}'              # Id différent de 92c4286b314a
```
Le tag se fait **avant** la construction (sinon l'ancienne image perd son nom). Durée du build et espace consommé : non relevés par la répétition du 10/12 (à consigner au go ; prévoir ≥ 5 Gio libres comme pour le plan N2). Le build télécharge Maven Central (`MAVEN_MIRROR_URL` vide) : réseau requis. Effet trafic : charge CPU et disque ; aucun conteneur touché.
Contrôle du contenu (À CONFIRMER (répétition) : commande exacte) : `docker run --rm --entrypoint sh taskora-board:latest -c 'find /app -ipath "*comment*" -name "*.class" | wc -l'` > 0 ; la même commande sur `taskora-board:avant-t2` donne 0. À défaut : `Created` de l'image postérieur à l'heure du go et `git rev-parse` du checkout = `8ec276d`.
`--dry-run` :
```
docker compose --dry-run up -d --no-deps --no-build board          # attendu : UNE seule ligne « Container taskora-board-1 Recreate »
ids | diff "$D/pc-ids-avant.txt" -                                 # attendu : aucune différence
```
Si le `--dry-run` cite un autre service : **stop**. Retour arrière : `docker tag taskora-board:avant-t2 taskora-board:latest` (l'image construite reste sous son Id).

**PC.5 Fenêtre de recréation** **[GO G-PC4, « go board »]**
Pré-contrôle (§2.2) refait juste avant. Démarrer les sondes : `sonde_start pc /api/boards /api/boards/0/cards /api/me /api/health` (et garder les boucles **pendant toute la fenêtre**, jusqu'à 5 min après (f)).

(a) **Retour de T1 sur Symfony**
```
amonts                                                       # attendu avant : T1=board:8080, T2..T5=api:80
docker compose exec -T web taskora-upstream set BOARD_T1_UPSTREAM=api:80
amonts ; claim                                               # attendu : T1=api:80 ; claim 404, journal upstream=…:80/404
```
Effet trafic : un rechargement nginx ; T1 et le claim sont servis par Symfony (aucun effet visible, U8-a). Mesuré en répétition : `set` 0,41 s, 0 sonde sans réponse, 0 × 5xx. Seuil du §2.4 (figé). Attendre 15 s (requêtes en cours sur les anciens workers : HYPOTHÈSE).

(b) **Attente des outbox**
```
attente_outbox 300 ; echo "rc=$?"                           # board PENDING=0 FAILED=0 ; claims identity PENDING=0
```
Si `rc` ≠ 0 après 5 min : **ne pas recréer** ; analyser (Symfony joignable ? secret ?) ; si besoin, retour **immédiat** à l'état précédent : `set BOARD_T1_UPSTREAM=board:8080` (l'ancien `board` tourne toujours). Durée constatée en répétition : 0,14 s (outbox déjà à 0).

(c) **Recréation**
```
ids > "$D/pc-ids-avant-recreation.txt"
docker compose up -d --no-deps --no-build board
```
`--no-deps` : ni `db-init` ni `api` ne sont touchés (`board` en dépend dans le fichier compose). Effet trafic : aucun si T1 est bien sur `api:80` (le contrôle (a) l'a prouvé).

(d) **Attente de la santé**
```
n=0; until [ "$(docker inspect -f '{{.State.Health.Status}}' taskora-board-1)" = healthy ]; do n=$((n+2)); [ $n -gt 240 ] && { echo "pas healthy en 240 s"; break; }; sleep 2; done; echo "healthy après ~${n}s"
```
`start_period` 60 s. Durée mesurée en répétition : recréation 0,81 s, puis `healthy` en 5,57 s (jeu synthétique). Si pas `healthy` en 240 s : **ne pas revenir sur `board:8080`** ; lire `docker compose logs --no-color --tail 80 board` (sans citer de contenu) ; retour d'image : `docker tag taskora-board:avant-t2 taskora-board:latest && docker compose up -d --no-deps --no-build board`, puis reprendre en (d).

(e) **Contrôles avant de rendre T1**
1. `ids | diff "$D/pc-ids-avant-recreation.txt" -` : seule la ligne `board` change (nouvelle image, `Created`, `StartedAt`) ; `web`, `identity`, `api`, `database`, `converter` identiques.
2. `docker inspect taskora-board-1 --format '{{.RestartCount}}'` = 0 ; `docker compose logs --no-color --since 10m board | grep -c ' ERROR '` = 0 ; `… | grep -ciE 'Migrating schema|Successfully applied'` = 0 (aucune migration ; À CONFIRMER (répétition) : libellé exact de Flyway).
3. `verify=check` (§2.5) avec la baseline de T1 : `docker compose --profile board run --rm --no-deps -T -v "$HOME/taskora-backups/identity-cutover-2026-12-04/verify-t1:/verify" board --board.verify=check --board.verify.baseline-file=/verify/baseline.json` : code 0, aucun `verify.regressed`. Si code 1 (erreur technique) à cause du **format de baseline** entre l'ancienne et la nouvelle image : À CONFIRMER (répétition) ; ne pas improviser, remonter à Paul.
4. Secrets alignés entre `api` et `board`, sans les afficher (empreinte courte) :
   `for c in api board; do docker exec taskora-$c-1 sh -c 'printf %s "$INTERNAL_SECRET_BOARD_TO_SYMFONY" | sha256sum | cut -c1-8'; done` : les deux lignes égales et non vides (`e3b0c442` = secret vide : **stop**).
5. `board` joint `api` : `docker exec taskora-board-1 bash -c 'exec 3<>/dev/tcp/api/80 && echo ok'` = `ok`.

(f) **Retour de T1 sur `board`**
```
docker compose exec -T web taskora-upstream set BOARD_T1_UPSTREAM=board:8080
amonts ; claim                                               # T1=board:8080 ; journal upstream=…:8080/404
```
Garder les sondes 5 min, puis `sonde_stop ; sonde_bilan pc` (nombres : sans réponse et 5xx par route). Vérifications : `identity` mêmes `Id`/`StartedAt` qu'en PC.1 ; `/api/me` = 0 × 5xx. Fenêtre totale (a) → (f) mesurée en répétition : **10,9 s** (T1 servie par Symfony 10,5 s ; `board` arrêté ou en démarrage 6,4 s sans requête routée vers lui), 0 × 5xx, 0 sonde sans réponse, `web` et identity inchangés, claim servi par Symfony 87/87 pendant la fenêtre.

**PC.6 Retour arrière** (à tout moment de PC.5, avec le go de l'utilisateur) :
- avant (c) : `set BOARD_T1_UPSTREAM=board:8080` ; rien d'autre ;
- après (c) : T1 reste sur `api:80` ; `docker tag taskora-board:avant-t2 taskora-board:latest && docker compose up -d --no-deps --no-build board`, attendre `healthy`, contrôler (e) 1 à 3, puis (f). L'image `avant-t2` n'a pas de code T2–T4 : état identique à aujourd'hui ;
- après (f) : refaire (a) et (b), puis le retour d'image ci-dessus, puis (f).
`.env` : **aucun alignement nécessaire** (T1 revient à `board:8080`, état déjà reflété par `.env`) ; contrôle quand même du §2.8, par prudence.

### 3.3 Critères de sortie de PC et surveillance
- `show` identique à PC.1 ; 0 × 5xx, sans réponse ≤ seuil ; outbox `FAILED=0`, `PENDING=0` ; `verify=check` 0 ; `ERROR` = 0 sur `board`, `identity`, `api`.
- `check-t2.sh pc <T0_UTC>` à T0+15 min, **T+1 h et T+4 h** (D-SURV-PC, 11/12/2026 ; auparavant T+24 h). T0 = fin de (f).
- Seuils d'alerte : §2.10. Aucune bascule de T2 avant le contrôle de T+4 h conforme.

## 4. T2 — listes, cartes, archives, corbeille douce, historique

Routes basculées par `BOARD_T2_UPSTREAM` (board-migration.md §5.2) : `^/api/boards/[^/]+/(lists|lists/reorder|cards|archived|archived-lists|trash)$`, `^/api/lists/[^/]+(/(cards|archive|restore))?$`, `^/api/cards/[^/]+$`, `^/api/cards/[^/]+/(move|archive|restore|assignees|activity)$`, `^/api/trash/(cards|lists)/[^/]+/restore$`. Restent sur Symfony : `/api/cards/{id}/attachments`, `/api/attachments/**`, `/api/uploads`, `/uploads/**`, `/api/boards/{id}/trello-files/**`, notifications, push.
Sorties : `card_assigned`, `card_moved`, `card_due` par l'outbox (`/internal/notifications`) ; miniature synchrone (`/internal/attachments/{id}/thumbnail`, présent dans l'image `api` du 09/12). Tables écrites : `board_list`, `card`, `card_assignee`, `card_label`, `activity`. **Positions : board-service devient le seul écrivain** (R7).

### 4.1 Portes (workorder T2 §1)
| Porte | Condition | État connu au 10/12/2026 |
|---|---|---|
| P4 | Bascule de T1 faite **et** 48 h stables | **Franchie** : T1 le 07/12 06:24 UTC, surveillance sans incident le 09/12 |
| P5 | N1 déployé (recréation d'`api`, annoncée) | **Franchie par le déploiement du 09/12** (`api` recréée 14:08 UTC, image avec N1) ; **sous réserve** de la fin de surveillance (11/12 ~14:09 UTC) |
| P6 | Lot N2 + m1 déployé | **Franchie par le déploiement du 09/12** (`web` recréé 13:33 UTC) ; même réserve |
| P7 | Mesure n° 2 de `board-facts.sql` **après** T1 : V3, V4, V5, V7 = 0 ; F3–F5 sans hausse ; F0 et F10 identiques | **Non franchie** : la mesure du 07/12 précède la bascule de T1. **Décision de l'utilisateur (Q1)** ; **Manuel seulement**, accord **au moment de la lancer** (U11), agrégats seulement, commande en tête de `docs/architecture/board-facts.sql`, nombres recopiés dans board-migration.md §1.4 |
| P8 | Répétition RB0–RB9 de T2 réussie (avec `ac469a7`), compte rendu `docs/reviews/<date>-board-t2-rollback-rehearsal.md`, critères du §10 tenus | **Franchie le 11/12/2026** (Paul) : passage complet sous D-U9-a-2, [répétition U9a2 du 11/12](../reviews/2026-12-11-board-t2-t4-rehearsal-u9a2.md) |
| P9 | Annonce T-24 h (**supprimée, D-T2T4-SURV**) ; `web` d'exploitation construite depuis un commit contenant `ac469a7`, déployée avant la fenêtre | Image `web` du 09/12 : `git merge-base --is-ancestor ac469a7 8ec276d` **vrai (constaté le 10/12)** ; annonce sans objet |
Portes propres à ce runbook : PC faite et ses contrôles de **T+1 h et T+4 h conformes** (D-SURV-PC) ; seuil de coupure figé (§2.4) ; pré-contrôle de stabilité vert ; aucun autre changement en cours.

### 4.2 Étapes

**T2.1 Annonce : supprimée** (D-T2T4-SURV, aucun utilisateur ; G-T2-1 sans objet). Fenêtre au choix de l'utilisateur, au moment du go.

**T2.2 Mesure `board-facts.sql` n° 2 (P7)** **[GO G-T2-2, au moment de la lancer]** : si l'utilisateur la retient (Q1). Recommandé **après** PC et son contrôle de T+4 h, avant T-10 min. Lecture seule, quelques secondes. Rien n'est lancé sans cet accord.

**T2.3 T-30 min : dump** **[GO G-T2-3]** : `$D/taskora-avant-t2.sql` (procédure PC.2). Effet trafic : E/S seulement.

**T2.4 T-15 min : pré-contrôle et relevé** : §2.2 ; `releve` → `$D/t2-avant.txt` ; `ids > $D/t2-ids-avant.txt` ; `amonts` attendu : `BOARD_T1_UPSTREAM=board:8080`, `BOARD_T2_UPSTREAM=api:80`, T3 à T5 `api:80`, `IDENTITY_UPSTREAM=identity:8080`, `IDENTITY_WRITE_FREEZE=off` ; `outbox` : `FAILED=0`, `PENDING` board = 0, claims = 0 ; référence 404/403 des dernières 24 h : `docker logs --since 24h taskora-web-1 2>&1 | grep -cE '" (404|403) '`.

**T2.5 T-10 min : baseline** (§2.5)
```
mkdir -p -m 700 "$D/verify-t2"
docker compose --profile board run --rm --no-deps -T -v "$D/verify-t2:/verify" board --board.verify=baseline --board.verify.baseline-file=/verify/baseline.json ; echo "exit=$?"
```
Attendu : code 0 ; **V3, V4, V5, V7 = 0**, V8 = 0. Sinon : **stop**, pas de T0. Fichier de base **dédié à T2**, hors dépôt (`$D/verify-t2/baseline.json`, jamais la baseline de T1).

**T2.6 T0 : commutation** **[GO G-T2-4, « go T2 »]**
```
sonde_start t2 /api/boards /api/boards/0/cards /api/me /api/health
amonts | grep -c '^BOARD_T1_UPSTREAM=board:8080$'             # garde : 1 (T1 est sur board)
date -u +%Y-%m-%dT%H:%M:%SZ                                     # T0, à noter
time docker compose exec -T web taskora-upstream set BOARD_T2_UPSTREAM=board:8080
amonts
```
- Effet sur le trafic : un rechargement nginx, sans recréer ni redémarrer `web`. Les requêtes déjà parties vers Symfony se terminent pendant que board-service écrit déjà (positions : risque V1/V2, d'où le `verify` à T0+1 min). **seuil du §2.4 (figé)** : 0 × 5xx et sans réponse ≤ seuil par route. Mesure en répétition (RB2, sous charge) : `set` 0,37 s, 0 × 5xx et 0 sonde sans réponse sur les sondes ; **mais `verify=check` V1 = 2** (voir §0 et le compte rendu §4 : 500 de Symfony par interblocage avant la commutation, sous une charge de ≈ 450 opérations/s). **Rejouée le 11/12 à 8 op/s ([répétition du 11/12](../reviews/2026-12-11-board-t2-rehearsal-rb2-replay.md))** : RB2 tenu 3 fois (`set` 0,48 à 0,52 s, 0 × 5xx, 0 sonde sans réponse, V1 = V2 = 0, positions contiguës) ; RB4 et RB7 rendus non concluants par Symfony seul. **Critère depuis le 11/12 (D-U9-a-2 = option 1)** : RB2, RB4 et RB7 jugés sur ce que sert board seul ; R-SYM consigné à part. En exploitation, le critère de T2.7 point 5 (V1 et V2 = 0) est **inchangé** : D-U9-a-2 ne vaut que pour la répétition.
- Attendu : `show` = T1 `board:8080`, T2 `board:8080`, T3 à T5 `api:80`, identité inchangée.

**T2.7 Contrôles à chaud (T0 → T0+15 min)**
1. `ids | diff "$D/t2-ids-avant.txt" -` : **aucune différence** (`web` ni recréé ni redémarré ; `identity`, `api`, `board`, `database` identiques).
2. `claim` : journal `upstream=…:8080/404` (le claim, donc T1, est toujours servi par `board`).
3. **Preuve d'amont de T2** (§2.7) : `dueDate` en `+00:00` sur la carte de recette ; E12 sur `/api/cards/abc`.
4. **Parcours de recette sur le tableau de recette** **[GO G-R]** (par l'utilisateur ou avec son compte de recette) : créer une liste ; créer une carte (numéro suivant, position en bas) ; la déplacer ; l'assigner à un autre membre (notification) ; poser une échéance ; archiver puis restaurer ; lire l'historique ; ouvrir une carte d'un autre tableau (404) ; vérifier qu'une pièce jointe de la carte (route Symfony) reste visible. Ne rien faire sur un tableau réel. Nettoyer le tableau de recette ensuite (corbeille, purge à 30 jours).
5. `verify=check` à **T0+1 min** (§2.5, `verify-t2`) : code 0 ; **V1 et V2 = 0**. Si V1 ou V2 > 0 : **arrêt**, retour arrière de T2 proposé (§7), analyse par BackAli ; revenir sur U9-a (gel court des écritures) est une décision de l'utilisateur.
6. `outbox` : `PENDING` retombe à 0 en quelques secondes (`plus_ancien_s` ≤ 60), `FAILED=0`.
7. Journaux : `docker compose logs --no-color --since <T0> board | grep -c ' ERROR '` = 0 ; `identity` 0 ; `api` : `grep -ciE 'error|critical|exception'` = 0 (hors lignes déjà connues). Compte des 5xx de `web` depuis T0 : `docker logs --since <T0> taskora-web-1 2>&1 | grep -cE '" 5[0-9]{2} '` = 0.
8. Après 15 min : `sonde_stop ; sonde_bilan t2` (nombres) ; `check-t2.sh t2 <T0>`.

**T2.8 Alignement `.env`** **[GO G-ENV-T2]** : action de l'utilisateur (ou accord pour que je le fasse, §2.8) : `BOARD_T2_UPSTREAM=board:8080`. Contrôle : `docker compose config --format json | jq '.services.web.environment'` = `show`. Aucun conteneur n'est recréé.

**T2.9 Surveillance** : `check-t2.sh t2 <T0>` à **T+1 h et T+4 h** (avec `verify=check`, D-T2T4-SURV). Seuils : §2.10. Aucune autre recréation ni bascule avant le contrôle de T+4 h conforme ; pas de D1, pas de Q4 d'identity. T3 peut partir dès que les deux contrôles sont conformes (go explicite).

**T2.10 Retour arrière RB (T2)** (**[GO G-RB]**, §7)
```
docker compose exec -T web taskora-upstream set BOARD_T2_UPSTREAM=api:80
amonts ; ids | diff "$D/t2-ids-avant.txt" -                   # aucune différence
attente_outbox 300                                              # board PENDING=0 FAILED=0 (card_assigned, card_moved, card_due livrés à Symfony)
docker compose --profile board run --rm --no-deps -T -v "$D/verify-t2:/verify" board --board.verify=check --board.verify.baseline-file=/verify/baseline.json   # V1, V2 = 0 ; V3, V4, V5, V7 = 0
```
`board` reste démarré jusqu'à `PENDING = 0` (s'il devait s'arrêter avant : `--board.outbox-drain`, relais seul). Effet : Symfony reprend sans verrou ; échéances réaffichées avec son décalage (E31, rien de pire qu'avant) ; positions contiguës. `.env` réaligné : `BOARD_T2_UPSTREAM=api:80`. **Avant** une nouvelle bascule : refaire T2.4 à T2.7 depuis la baseline.

## 5. T3 — étiquettes, champs personnalisés, checklists

Routes (`BOARD_T3_UPSTREAM`) : `^/api/boards/[^/]+/(labels|custom-fields)$`, `^/api/labels/[^/]+$`, `^/api/custom-fields/[^/]+$`, `^/api/cards/[^/]+/custom-fields/[^/]+$`, `^/api/cards/[^/]+/checklist$`, `^/api/checklist/[^/]+$`. Tables : `label`, `card_label`, `custom_field(_value)`, `checklist_item`, `activity`. **Aucune outbox, aucune notification** (T3 n'a aucun appel sortant). Valeurs JSON écrites en encodage PHP (R5).

### 5.1 Portes (workorder T3 §1)
| Porte | Condition | État connu |
|---|---|---|
| P3-T3 | **T2 basculée et 48 h de surveillance stables** ; lot N2 + m1 déployé. **Lue avec D-T2T4-SURV : T2 basculée, contrôles de T+1 h et T+4 h conformes** | À franchir : T+4 h de T2 conforme |
| P4-T3 | Répétition RB0–RB9 de T3 réussie (workorder T3 §8), critères du §9 tenus | **Franchie le 11/12/2026** (Paul), [répétition U9a2 du 11/12](../reviews/2026-12-11-board-t2-t4-rehearsal-u9a2.md) §3 |
| P5-T3 | Annonce T-24 h (**supprimée, D-T2T4-SURV**) ; `taskora-upstream set BOARD_T3_UPSTREAM=board:8080` ; accord au moment de la lancer | **[GO G-T3-3]** |
Gardes de procédure (nginx ne les impose pas) : `show` doit montrer `BOARD_T2_UPSTREAM=board:8080` ; seuil figé ; stabilité (§2.2) ; `.env` aligné pour T2 (§2.8).

### 5.2 Étapes
**T3.1 Annonce : supprimée** (D-T2T4-SURV ; G-T3-1 sans objet).
**T3.2 T-30 min : dump** **[GO G-T3-2]** → `$D/taskora-avant-t3.sql` (même procédure).
**T3.3 T-15 min : pré-contrôle, relevé** (`t3-avant.txt`, `t3-ids-avant.txt`) ; `amonts` attendu : T1 et T2 `board:8080`, T3 à T5 `api:80` ; `outbox` : `FAILED=0`, `PENDING`=0 ; compte 404/403 des 24 h.
**T3.4 T-10 min : baseline** : `verify-t3/baseline.json` (§2.5) ; V3, V4, V5, V7 = 0 ; V6 relevé (T3 : **V6 sans hausse** ensuite).
**T3.5 T0** **[GO G-T3-3, « go T3 »]**
```
sonde_start t3 /api/boards /api/boards/0/cards /api/boards/0/labels /api/me /api/health
amonts | grep -c '^BOARD_T2_UPSTREAM=board:8080$'                # garde : 1
time docker compose exec -T web taskora-upstream set BOARD_T3_UPSTREAM=board:8080
amonts
```
Effet trafic : un rechargement ; **seuil du §2.4 (figé)** ; mesure ([répétition U9a2 du 11/12](../reviews/2026-12-11-board-t2-t4-rehearsal-u9a2.md)) : `set` 0,46 s et 0,35 s, retour 0,36 s ; 5 routes, 0 × 5xx, 0 sonde sans réponse.
**T3.6 Contrôles à chaud**
1. `ids | diff` : aucune différence ; `claim` : `upstream=…:8080/404`.
2. Preuve d'amont (§2.7) : `POST …/labels` avec `color` de 21 caractères sur le tableau de recette → 400 `Couleur invalide.` (et non 500).
3. Parcours de recette **[GO G-R]** : créer une étiquette (nom non-ASCII), l'assigner, la renommer, la supprimer ; créer un champ `select` à options non-ASCII, poser une valeur, relire la fiche ; ajouter, cocher, supprimer un élément de checklist (compteur de l'aperçu). Aucune écriture sur un tableau réel.
4. `verify=check` à T0+1 min : code 0 ; **V6 sans hausse** ; V1 et V2 = 0.
5. `outbox` **inchangée** (T3 n'écrit aucun message) : `PENDING`/`FAILED` identiques à T3.3.
6. Journaux et 5xx : comme T2.7 points 7 et 8.
**T3.7 Alignement `.env`** **[GO G-ENV-T3]** : `BOARD_T3_UPSTREAM=board:8080`.
**T3.8 Surveillance** : `check-t2.sh t3 <T0>` à **T+1 h et T+4 h** (D-T2T4-SURV). Seuils §2.10. T4 peut partir dès que les deux contrôles sont conformes (go explicite).
**T3.9 Retour arrière RB (T3)** (**[GO G-RB]**) :
```
docker compose exec -T web taskora-upstream set BOARD_T3_UPSTREAM=api:80
amonts ; ids | diff "$D/t3-ids-avant.txt" -
docker compose --profile board run --rm --no-deps -T -v "$D/verify-t3:/verify" board --board.verify=check --board.verify.baseline-file=/verify/baseline.json
```
- **Aucune outbox à vider** (T3 n'en produit pas) : `outbox` inchangée.
- **Constat E25** (rien de pire qu'avant) : après le retour, Symfony reprend ses positions par **comptage** (doublons possibles de position de checklist et de champ après une suppression) ; l'ordre `position, id` reste stable. Constat par **l'API** : relire la fiche d'une carte de recette dont la checklist a été complétée par Symfony après T0 (ordre inchangé, aucun élément perdu). Une mesure chiffrée des doublons (F5 de `board-facts.sql`) exige l'accord explicite de l'utilisateur au moment de la lancer (U11) ; **ne pas improviser de requête sur `taskora`**. Valeur initiale de référence : F5 = 0 / 0 / 0 (mesure n° 2).
- Valeurs, options et activités écrites par board-service sont relues à l'identique par Symfony (fiche, tableau, historique, filtres `cf[...]`, `q`) : contrôler sur le tableau de recette. `.env` : `BOARD_T3_UPSTREAM=api:80`.

## 6. T4 — commentaires, mentions, fichiers de commentaire

Routes (`BOARD_T4_UPSTREAM`) : `^/api/cards/[^/]+/comments$` (POST) et `^/api/comments/[^/]+$` (DELETE). Restent sur Symfony : `/api/cards/{id}/attachments`, `/api/attachments/**`, `/api/uploads`, `/uploads/**`. Tables : `comment`, `activity`, **`attachment` (INSERT, B-ADR-6)**. Sortie : `card_comment` par l'outbox ; **inspection synchrone du stockage** (`POST /internal/storage/inspect` sur `api`, délai 3 s, avant la transaction).

### 6.1 Portes (workorder T4 §1)
| Porte | Condition | État connu |
|---|---|---|
| P3-T4 | **T2 basculée et 48 h stables** ; image `api` avec `/internal/storage/inspect` déployée **avant** toute bascule de T4 | Image `api` : déployée le 09/12 (**P3-T4 pour cette moitié : franchie**, à recontrôler au §6.2). T2 stable : à franchir (**D-T2T4-SURV : T+1 h et T+4 h conformes**). T3 : par ordre de ce runbook, contrôles T+1 h et T+4 h de T3 conformes aussi |
| P4-T4 | Répétition RB0–RB9 de T4 réussie (workorder T4 §8), critères du §9 | **Franchie** (Paul, 14/12/2026) : variante B exercée et RB0–RB9 de T4 rejoués en un passage, 0 × 5xx ([répétition G-T4-SQL du 14/12](../reviews/2026-12-14-board-t4-grant-variante-b.md)). *Historique* : non déclarée franchie le 11/12 (variante A non conforme, [répétition U9a2](../reviews/2026-12-11-board-t2-t4-rehearsal-u9a2.md) §4.1, §6) |
| P5-T4 | Annonce T-24 h (**supprimée, D-T2T4-SURV**) ; **droit `INSERT` sur `taskora.attachment` accordé par la variante B (G-T4-SQL, décision du 14/12/2026) puis** `set BOARD_T4_UPSTREAM=board:8080` | **[GO G-T4-5]** pour le rejeu, **[GO G-T4-6]** pour la commutation |
Gardes de procédure : `show` doit montrer T1 et T2 sur `board:8080` (T3 aussi, par l'ordre retenu) ; seuil figé ; stabilité (§2.2).

### 6.2 Prérequis à contrôler **avant** la commutation
1. **Image `api` avec `/internal/storage/inspect`** (secret lu dans le conteneur, jamais affiché) :
```
docker compose exec -T api sh -c 'curl -s -o /dev/null -w "%{http_code}\n" -X POST -H "Content-Type: application/json" -d "{\"keys\":[\"sonde.png\"]}" http://127.0.0.1:80/internal/storage/inspect'      # 401 (sans secret)
docker compose exec -T api sh -c 'curl -s -w "\n%{http_code}\n" -X POST -H "Content-Type: application/json" -H "X-Internal-Secret: $INTERNAL_SECRET_BOARD_TO_SYMFONY" -d "{\"keys\":[\"sonde.png\"]}" http://127.0.0.1:80/internal/storage/inspect'   # 200 {"objects":{"sonde.png":null}}
curl -s -o /dev/null -w '%{http_code}\n' -X POST http://127.0.0.1:8080/internal/storage/inspect                                           # 404 (écoute publique : /internal/ jamais relayé)
```
Un **500** signale un stockage S3 inaccessible ou un droit IAM insuffisant (sans `s3:ListBucket`, un objet absent donne 403, donc une erreur et non `null`, décision Q3 du 09/12) : dans ce cas **tout commentaire avec un fichier nouveau répondrait 503** après T4 : **ne pas basculer**. Le résultat du contrôle du 09/12 n'est pas dans mes sources : ce contrôle est à refaire.
2. **Secret identique côté `board` et `api`** (empreinte courte, comme PC.5 (e) 4) et `board` joint `api:80`.
3. **D-T4-1 à D-T4-6 et D-F-T4-1** confirmés par l'utilisateur **avant** la bascule (Q11, §9) : D-T4-1 troncature du nom à 255 (a) ; D-T4-2 hôte des URL de fichiers, parité (a) ; D-T4-3 droit `INSERT` absent → 503 et `ERROR` (a) ; **D-T4-4 droit conservé au retour arrière (a)** ; D-T4-5 mentions comme mbstring (a) ; D-T4-6 compositeur rouvert avec le texte (a) ; D-F-T4-1 bouton « Supprimer » inchangé (a). Les valeurs par défaut sont appliquées tant que l'utilisateur n'a pas tranché ; elles sont réversibles.
4. **Droit `INSERT` sur `taskora.attachment`** : §6.3.

### 6.3 Rejeu de l'init SQL pour `BOARD_GRANT_COMMENT_FILES=on` (sans recréer la base)

**Comment la variable arrive (constaté à `8ec276d`).** `10-taskora-init.sh` lit `BOARD_GRANT_COMMENT_FILES` (`on` ou `off`, défaut `off` ; autre valeur : le script s'arrête). Le service `db-init` (profils `identity` et `board`, `restart: "no"`, `user: 999:999`, `entrypoint` = le script, réseau `backend`) la reçoit par `BOARD_GRANT_COMMENT_FILES: ${BOARD_GRANT_COMMENT_FILES:-off}`, donc de `.env` ou du shell, avec `off` par défaut. Le service `database` reçoit la même variable, mais le script n'y est exécuté qu'à l'initialisation d'un **volume vide** : sans effet ici. `db-init` dépend de `database` et `api` sains (ignoré par `--no-deps`).
**Conséquence.** `docker compose run --rm --no-deps -e BOARD_GRANT_COMMENT_FILES=on db-init` suffit **sans changer `.env`** : `-e` l'emporte sur l'environnement du service, et les autres variables (mots de passe) viennent toujours de `.env` par l'interpolation de compose. Le script termine par `FLUSH PRIVILEGES`. `.env` à `on` n'est **pas nécessaire** pour appliquer le droit ; il l'est seulement pour qu'un rejeu futur ne le retire pas (point ci-dessous). Changer `.env` est une décision de l'utilisateur (G-T4-ENV).

**Ce que le script fait réellement (à lire avant le go).**
- Pour **`identity`** : `CREATE DATABASE IF NOT EXISTS`, `ALTER USER … IDENTIFIED BY` (même mot de passe), **`REVOKE ALL PRIVILEGES, GRANT OPTION`**, puis `GRANT` de ses droits (`identity.*`, `taskora.user`), base `taskora_test`.
- Pour **`board`** (seulement si `BOARD_DB_PASSWORD` est non vide) : idem, puis les `GRANT` de board-migration.md §3 sur `taskora`, et **seulement avec `on`** : `GRANT INSERT ON taskora.attachment`.
- Le tout dans **une seule session `mariadb`**, sans transaction : micro-fenêtre sans droits pour `identity` et `board` (§0 point 4). Durée de la fenêtre et effet sur les sondes (mesurés, [répétition U9a2 du 11/12](../reviews/2026-12-11-board-t2-t4-rehearsal-u9a2.md)) : rejeu 0,90 s ; **1 × 500 servi par board sur T1 et 1 sur T2** aux sondes 10/s (1 sur 4 591 en sonde dense de T1), 0 sur `/api/me` ; 3 lignes `ERROR` « SELECT command denied » dans board. **La variante A ne tient pas le seuil**
- Si `BOARD_DB_PASSWORD` est vide dans l'environnement, le script écrit « schéma et compte board ni créés ni modifiés » et **n'accorde rien** : un rejeu « OK » sans droit.

**Commande exacte** (exercée en [répétition du 10/12](../reviews/2026-12-10-board-t2-t4-rollback-rehearsal.md) §5, avec `-p taskora-rehearsal --env-file <fichier éphémère> --profile identity --profile board`) :
```
docker compose --profile identity --profile board run --rm --no-deps -T -e BOARD_GRANT_COMMENT_FILES=on db-init
```
Résultat en répétition : 0,44 s, code 0, dernière ligne conforme, `database` inchangé (`Id`, `StartedAt`, `RestartCount`) ; droits de `'board'@'%'` de 54 à 55 lignes dans `TABLE_PRIVILEGES`, seule différence `taskora.attachment` (`SELECT` → `INSERT,SELECT`) ; `COLUMN_PRIVILEGES` (5), `SCHEMA_PRIVILEGES` (8), `USER_PRIVILEGES` (1) inchangés. **Non mesuré** : la fenêtre sans droits pendant le rejeu (aucune sonde dédiée sur identity ni T1 à ce moment) ; à mesurer à la prochaine répétition, sondes `/api/me` et T1 actives.
Sortie attendue (dernière ligne, **à lire**) : `taskora-init: OK (schéma board, compte board, droits sur taskora selon board-migration.md §3, fichiers de commentaire : on)`. Tout autre libellé (« OK partiel », « BOARD_DB_PASSWORD absent », « fichiers de commentaire : off ») = **échec** : ne pas basculer.

**Variante B — RETENUE (décision de l'utilisateur du 14/12/2026, G-T4-SQL, [decisions.md](../specs/decisions.md))** : un `GRANT` unique, additif, sans `REVOKE`, qui aboutit au même état que le script avec `on` :
```
dbq "GRANT INSERT ON taskora.attachment TO 'board'@'%'; FLUSH PRIVILEGES"
```
Forme **exercée** le 14/12 (guillemets simples autour du compte ; la forme `"board"@"%"` écrite auparavant n'a pas été exercée, ne pas l'utiliser). Mesure ([répétition G-T4-SQL du 14/12](../reviews/2026-12-14-board-t4-grant-variante-b.md)) : 0,24 s, code 0 ; droits de `board` et `identity` de 80 à 81 lignes, seule différence `+ taskora.attachment INSERT (board)` ; sondes 10/s T1, T2, `/api/me`, santé : 307 chacune, **0 × 5xx, 0 sans réponse** ; sondes denses T1 3 744 et `/api/me` 3 719, 0 × 5xx ; 0 `ERROR` sur board et identity ; aucun conteneur recréé ; `verify` code 0.
Elle remplace « le rejeu de l'init SQL » de P5-T4. La variante A (ci-dessus) n'est plus utilisée pour T4 ; elle reste décrite parce que tout rejeu ultérieur de `db-init` (D1) passe par elle. Raison : la répétition du 11/12 a mesuré des 5xx sur T1 et T2 pendant le rejeu ([répétition U9a2 du 11/12](../reviews/2026-12-11-board-t2-t4-rehearsal-u9a2.md) §4.1). Exercice exigé fait le 14/12 : conforme.

**Étapes** (le rejeu **n'est pas fait le jour de T0** : veille ou matinée, avec son propre go et ses propres sondes)
1. **[GO G-T4-5]** Pré-contrôle (§2.2) ; relevé des droits **avant** (noms de droits seulement) :
```
for g in board identity; do dbq "select concat(TABLE_SCHEMA,\".\",TABLE_NAME,\" \",PRIVILEGE_TYPE) from information_schema.TABLE_PRIVILEGES where REPLACE(GRANTEE,CHAR(39),\"\")=\"$g@%\" order by 1" ; done > "$D/t4-droits-avant.txt"
for g in board identity; do dbq "select concat(TABLE_SCHEMA,\".\",TABLE_NAME,\".\",COLUMN_NAME,\" \",PRIVILEGE_TYPE) from information_schema.COLUMN_PRIVILEGES where REPLACE(GRANTEE,CHAR(39),\"\")=\"$g@%\" order by 1" ; done >> "$D/t4-droits-avant.txt"
for g in board identity; do dbq "select concat(TABLE_SCHEMA,\" \",PRIVILEGE_TYPE) from information_schema.SCHEMA_PRIVILEGES where REPLACE(GRANTEE,CHAR(39),\"\")=\"$g@%\" order by 1" ; done >> "$D/t4-droits-avant.txt"
for g in board identity; do dbq "select concat(\"USER \",PRIVILEGE_TYPE) from information_schema.USER_PRIVILEGES where REPLACE(GRANTEE,CHAR(39),\"\")=\"$g@%\" order by 1" ; done >> "$D/t4-droits-avant.txt"
wc -l "$D/t4-droits-avant.txt"
```
Attendu avant : `taskora.attachment SELECT` pour `board`, **pas** de `INSERT`.
2. Dump à jour **[GO G-T4-4]** (`$D/taskora-avant-t4-droit.sql`) si celui de la veille a plus de quelques heures.
3. Sondes : `sonde_start t4droit /api/boards /api/me /api/health /api/boards/0/cards`.
4. `GRANT` variante B **[GO G-T4-5]** (G-T4-SQL, 14/12/2026). Noter l'heure UTC.
5. Contrôle `information_schema.TABLE_PRIVILEGES` : refaire le relevé vers `$D/t4-droits-apres.txt`, puis `diff "$D/t4-droits-avant.txt" "$D/t4-droits-apres.txt"` : **seule différence attendue** : `+ taskora.attachment INSERT` pour `board`. Toute autre ligne : **stop** (« aucun autre droit nouveau »). Contrôle direct : `dbq 'select PRIVILEGE_TYPE from information_schema.TABLE_PRIVILEGES where REPLACE(GRANTEE,CHAR(39),"")="board@%" and TABLE_SCHEMA="taskora" and TABLE_NAME="attachment" order by 1'` = `INSERT` et `SELECT`.
6. `sonde_stop ; sonde_bilan t4droit` : 0 × 5xx ; `identity` : `/api/me` sans 5xx ; `docker compose logs --no-color --since <heure> board identity | grep -c ' ERROR '` = 0 (une erreur 1142 ou 1044 sur `board` ou `identity` indiquerait la fenêtre).
7. `ids | diff` : aucun conteneur recréé ; `docker ps -a --filter name=db-init` **identique avant et après** (en production, un `taskora-db-init-1` `Exited (0)` ancien existe déjà : on compare, on n'attend pas zéro ; la variante B ne lance pas `db-init`).
8. `verify=check` (baseline de T3 ou de T2) : code 0.
**Retour arrière (D-T4-4 = a)** : le droit est **conservé** (sans effet tant que T4 est sur Symfony ; au retour arrière de T4, Symfony écrit avec son propre compte). Le retirer serait une décision de l'utilisateur (D-T4-4 = b) : `REVOKE INSERT ON taskora.attachment FROM board@%`, jamais pendant un retour arrière.
**Piège à faire connaître** : tout rejeu **ultérieur** de `db-init` sans `-e BOARD_GRANT_COMMENT_FILES=on` (par exemple pour D1, ou un `up` de `board` sans `--no-deps`, qui relance `db-init`) fait `REVOKE ALL` puis re-`GRANT` **sans** `INSERT` : le droit disparaît, et chaque commentaire avec un fichier nouveau répond 503 (SC-COMMENT-022). D'où la décision G-T4-ENV : aligner `.env` sur `BOARD_GRANT_COMMENT_FILES=on` après T4 (recommandé : `.env` = état réel), au prix d'un `database` qui devient « périmé » par rapport au fichier compose (aucun effet tant qu'il n'est pas recréé, ce qui reste interdit hors D1).

### 6.4 Étapes de la bascule de T4
**T4.1 Annonce : supprimée** (D-T2T4-SURV ; G-T4-1 sans objet). **Le rejeu du §6.3 est fait avant T-10 min**, sur son propre go (G-T4-5).
**T4.2 T-30 min : dump** **[GO G-T4-4]** → `$D/taskora-avant-t4.sql`.
**T4.3 T-15 min : pré-contrôle, relevé** (`t4-avant.txt`, `t4-ids-avant.txt`) ; `amonts` attendu : T1, T2, T3 `board:8080`, T4 et T5 `api:80` ; prérequis du §6.2 verts ; droit contrôlé de nouveau (`INSERT` et `SELECT` sur `attachment`) ; `outbox` : `PENDING`=0, `FAILED`=0.
**T4.4 T-10 min : baseline** : `verify-t4/baseline.json` ; V3, V4, V5, V7 = 0.
**T4.5 T0** **[GO G-T4-6, « go T4 »]**
```
sonde_start t4 /api/boards /api/boards/0/cards /api/boards/0/labels /api/cards/0/comments /api/me /api/health
amonts | grep -cE '^BOARD_T(1|2)_UPSTREAM=board:8080$'          # garde : 2
time docker compose exec -T web taskora-upstream set BOARD_T4_UPSTREAM=board:8080
amonts
```
**seuil du §2.4 (figé)** ; mesure ([répétition U9a2 du 11/12](../reviews/2026-12-11-board-t2-t4-rehearsal-u9a2.md)) : `set` 0,38 s et 0,38 s, retour 0,54 s ; 6 routes, 0 × 5xx, 0 sonde sans réponse.
**T4.6 Contrôles à chaud**
1. `ids | diff` : aucune différence ; `claim` : `upstream=…:8080/404`.
2. Preuve d'amont (§2.7) : `DELETE /api/comments/abc` → 404 `Ressource introuvable.`.
3. Parcours de recette **[GO G-R]** sur le tableau de recette : commentaire de texte (201) ; commentaire avec mention d'un membre (notification) ; **commentaire avec une image collée** (201, `attachments[0]`) : c'est la preuve **de bout en bout** du droit `INSERT` et de l'inspection du stockage ; suppression par l'auteur (204, la pièce jointe part par cascade) ; suppression par un autre membre non gestionnaire : **403** (E2). Les objets du stockage restent (E11) : un fichier de recette reste orphelin (D-ATT-12 : conservés et mesurés).
4. `verify=check` à T0+1 min : code 0.
5. `outbox` : messages `card_comment` livrés (`PENDING` → 0 en quelques secondes), `FAILED=0`.
6. Journaux : `board` `ERROR` = 0 (en particulier aucun 1142) ; `api` : aucune erreur sur `/internal/storage/inspect` ; aucun 503 sur `POST /api/cards/*/comments` (un 503 = « Service de fichiers indisponible », compté comme 5xx).
**T4.7 Alignement `.env`** **[GO G-ENV-T4]** : `BOARD_T4_UPSTREAM=board:8080` ; et, selon G-T4-ENV, `BOARD_GRANT_COMMENT_FILES=on`.
**T4.8 Surveillance** : `check-t2.sh t4 <T0>` à **T+1 h et T+4 h** (D-T2T4-SURV). Seuils §2.10, plus : 0 erreur 1142 sur `board`, 0 × 503 de commentaire, 0 erreur de `/internal/storage/inspect` dans `api`.
**T4.9 Retour arrière RB (T4)** (**[GO G-RB]**)
```
docker compose exec -T web taskora-upstream set BOARD_T4_UPSTREAM=api:80
amonts ; ids | diff "$D/t4-ids-avant.txt" -
attente_outbox 300                                              # messages card_comment livrés : PENDING=0 FAILED=0
docker compose --profile board run --rm --no-deps -T -v "$D/verify-t4:/verify" board --board.verify=check --board.verify.baseline-file=/verify/baseline.json
```
Pièces jointes créées par board-service identiques à celles de Symfony (mêmes colonnes) : contrôle sur le tableau de recette (fiche relue, pièce jointe renommée et supprimée par Symfony). **Droit `INSERT` conservé** (D-T4-4 = a). `.env` : `BOARD_T4_UPSTREAM=api:80`.

## 7. Retour arrière : règle LIFO et urgence

| Situation | Commande (puis : `amonts`, comparaison des `Id`, `attente_outbox 300`, `verify=check`) |
|---|---|
| T4 seule | `set BOARD_T4_UPSTREAM=api:80` |
| T3 seule (T4 déjà sur Symfony, ou configuration « T1, T2, T4 sur board, T3 sur Symfony » acceptée) | `set BOARD_T3_UPSTREAM=api:80` |
| T2 (T3 et T4 **déjà** sur Symfony) | `set BOARD_T2_UPSTREAM=api:80` |
| Urgence, tout sauf T1, **en un seul rechargement** (aucun état intermédiaire interdit) | `set BOARD_T4_UPSTREAM=api:80 BOARD_T3_UPSTREAM=api:80 BOARD_T2_UPSTREAM=api:80` |
| T1 (**dernier**, seulement si T2 à T4 sont sur Symfony ; U14 : identity n'est pas redémarré, le claim suit) | `set BOARD_T1_UPSTREAM=api:80`, après `attente_outbox` |
Toutes les commandes : `docker compose exec -T web taskora-upstream set …`. Ne **jamais** passer par `.env` puis `up -d web`. Après chaque retour : `.env` réaligné (§2.8) ; `board` reste démarré jusqu'à `PENDING = 0` ; avant une nouvelle bascule, refaire l'étape « T-15 min » de la tranche.
Le retour arrière est **proposé tout de suite** par Manuel dès qu'un seuil du §2.10 est franchi ; il n'est lancé qu'avec le go de l'utilisateur (G-RB). **Proposition** : l'utilisateur peut donner à l'avance un go conditionnel pour la seule commutation inverse (« 5xx répétés ou V1/V2 > 0 »), la commutation durant quelques secondes.
Retour d'image de `board` : voir PC.6 (T1 d'abord sur `api:80`).

## 8. Points d'accord de l'utilisateur (G…)

Rien ne part sans le go indiqué. Les accords sont donnés **au moment de lancer** l'étape.

| # | À quel moment | Ce que l'utilisateur autorise |
|---|---|---|
| G-S | Avant la première surveillance | Création éventuelle d'une tâche planifiée (`launchd`/`cron`) pour `check-t2.sh` ; sinon contrôles lancés à la main aux échéances |
| G-ENV-… | Après chaque commutation (T2, T3, T4) | **Alignement de `.env`** sur `show` : action de l'utilisateur ou accord pour que Manuel modifie le fichier **sans l'afficher** (copie `0600` préalable) |
| G-R | Avant chaque parcours de recette | Compte et tableau de recette dédiés ; jeton saisi par l'utilisateur, jamais affiché ; nettoyage après |
| G-RB | Au franchissement d'un seuil | Retour arrière (commutation inverse) ; éventuellement go conditionnel donné à l'avance |
| **PC** | | |
| G-PC1 | Avant PC.2 | Dump de `taskora`, `identity`, `board` dans `$D` |
| G-PC2 | Avant PC.3 | Annonce courte **ou** dispense ; date et heure de la fenêtre (au plus tôt le 11/12 ~14:09 UTC, hors pointe) |
| G-PC3 | Avant PC.4 | Tag `avant-t2` + **construction de `board`** (CPU, disque, réseau) ; disque ≥ 5 Gio |
| G-PC4 | Avant PC.5 | **Go board** : retour de T1 sur `api:80`, recréation de `board`, retour de T1 |
| **T2** | | |
| G-T2-1 | — | **Sans objet** (D-T2T4-SURV : pas d'annonce) ; date et heure fixées au go |
| G-T2-2 | Au moment de la lancer | **Mesure `board-facts.sql` n° 2** (P7) par Manuel ; un accord antérieur ne vaut pas |
| G-T2-3 | T-30 min | Dump avant T2 |
| G-T2-4 | T0 | **Go T2** : `set BOARD_T2_UPSTREAM=board:8080` |
| **T3** | | |
| G-T3-1, -2, -3 | —, T-30 min, T0 | Annonce **sans objet** (D-T2T4-SURV) ; dump ; **go T3** (`BOARD_T3_UPSTREAM`) |
| **T4** | | |
| G-T4-1 | — | **Sans objet** (D-T2T4-SURV : pas d'annonce) |
| G-T4-2 | Avant le rejeu | **Confirmation de D-T4-1 à D-T4-6 et D-F-T4-1** (Q11) |
| G-T4-SQL | Avant le rejeu | **Tranché le 14/12/2026 : variante B** (`GRANT` unique, sans `REVOKE`) |
| G-T4-4 | Avant le dump T4 | Dump(s) T4 |
| G-T4-5 | Veille ou matin | **`GRANT` du droit** `INSERT` sur `attachment` (variante B) |
| G-T4-ENV | Après le rejeu | `BOARD_GRANT_COMMENT_FILES=on` dans `.env` (recommandé) ou `off` conservé avec `-e` à chaque rejeu |
| G-T4-6 | T0 | **Go T4** : `set BOARD_T4_UPSTREAM=board:8080` |

## 9. Décisions encore dues à l'utilisateur

| # | Question | Ma recommandation |
|---|---|---|
| Q1 (U11, D3) | **Refaire `board-facts.sql` (mesure n° 2)** après T1 (porte P7), ou accepter la mesure du 07/12 ? | La refaire (Manuel, lecture seule, ≈ 0,7 s), **après** PC et son contrôle de T+4 h, avant T-10 min de T2 ; accord au moment de la lancer |
| Q4 / D1 | **Mots de passe des bases (root, `taskora`, `identity`) et `APP_SECRET` aux valeurs par défaut du dépôt** : avant ou après la série ? D1 recrée `api`, `identity` et `board` et, si `BOARD_DB_PASSWORD` change, passe par un rejeu de `db-init` (`ALTER USER`) | **Ne pas mélanger.** Soit D1 **avant PC** (opération annoncée à part, coupure mesurée, puis surveillance courte), soit **après T4 et son contrôle de T+4 h conforme**. Jamais pendant une surveillance de tranche (jusqu'au contrôle de T+4 h, D-T2T4-SURV). Si D1 vient après T4, **rejouer `db-init` avec `-e BOARD_GRANT_COMMENT_FILES=on`** |
| Q6 (D4) | **Annonce** à T-24 h pour PC, T2, T3, T4, ou dispense pour la pile locale ? | **Tranchée le 10/12/2026 pour T2 à T4 : pas d'annonce** (D-T2T4-SURV, aucun utilisateur). PC : G-PC2 reste ouvert (la même raison plaide pour la dispense) |
| Q7 (D5) | La pile locale reste-t-elle la cible de T2 à T4, vu 2 redémarrages en 3 jours (08/12, 10/12) sans cause ? | Chercher la cause **avant T2** ; à défaut, désigner un autre environnement, ou adopter le critère « 24 h sans redémarrage avant chaque go » (§2.2) |
| Q11 | **D-T4-1 à D-T4-6 et D-F-T4-1** (valeurs par défaut a) à confirmer **avant T4** | Confirmer les défauts a (réversibles) |
| N-ENV | **Alignement de `.env`** après chaque commutation (T2, T3, T4), et `BOARD_GRANT_COMMENT_FILES` | Aligner (l'utilisateur, ou Manuel avec accord, sans afficher) ; sans cela, un volume `web_upstreams` perdu repartirait sur Symfony |
| N-SQL | Rejeu de l'init pour T4 : **A** (`db-init`, fenêtre sans droits de quelques ms pour `identity` et `board`) ou **B** (`GRANT` unique) | **Tranchée le 14/12/2026 : B** (G-T4-SQL, [decisions.md](../specs/decisions.md)) ; à exercer une fois avant de déclarer P4-T4 |
| N-SEUIL | **Seuil de coupure** à figer (Paul) | Cible 0 × 5xx et ≤ 5 sondes sans réponse par route ; mesure sur 5 commutations à consigner |
| N-D-T3 | **D-T3-1 à D-T3-5** (workorder T3 §10) : `decisions.md` ne les consigne ni comme tranchées ni comme ouvertes | À faire confirmer **avant T3** (défauts : b, b, a, b, a) |
| N-PC | PC **séparée** de T2 (au moins jusqu'au contrôle de T+4 h de la PC, D-SURV-PC) | Oui (§3) |
| **U9-a-2** | **Critère de la répétition de T2** : à 8 op/s, Symfony seul produit des 500 (1020) et un doublon de position ; les critères de RB4 et RB7 mesurent donc aussi ce défaut connu, que T2 ne corrige pas. Options ([répétition du 11/12](../reviews/2026-12-11-board-t2-rehearsal-rb2-replay.md) §6) : 1. juger sur les listes servies par board et consigner Symfony à part ; 2. réduire la charge côté Symfony ; 3. gel court des écritures (développement) ; 4. accepter la preuve cumulée | **Tranchée le 11/12/2026 : option 1 (D-U9-a-2, [decisions.md](../specs/decisions.md))** ; RB0–RB9 de T2 rejoué en un passage, puis T3 et T4 |
| Q-SURV-PC | D-T2T4-SURV vise T2, T3, T4. **La porte de PC (contrôle de T+24 h vert avant T2) doit-elle aussi passer à T+1 h et T+4 h ?** | **Appliquée le 11/12/2026 (D-SURV-PC)** : T+1 h et T+4 h. Recommandation de Paul passée sans objection, **non confirmée expressément** : l'utilisateur peut la refuser, T+24 h revient alors |
| T5 | **Hors périmètre** : PR #36, `TRASH_PURGE_OWNER`, nouvelle image `web`, `api` et `board`. Aucune recréation de ce runbook ne doit l'embarquer : le checkout reste sur `8ec276d` | Procédure à part, après T4 et sa surveillance (T+4 h conforme, D-T2T4-SURV) |

## 10. Risques et incertitudes

**Constatés (lecture seule, 10/12/2026)**
1. Production sur `8ec276d` ; `board` sans code T2–T4 (image du 07/12) ; `identity` image du 07/12 ; `web` (09/12 13:33 UTC) et `api` (09/12 14:08 UTC) à jour.
2. Aucune migration Flyway ni changement d'init SQL entre `fe15fd5` et `8ec276d` (`git diff --stat` vide sur `services/board-service/src/main/resources` et `docker/mariadb`).
3. `taskora-upstream` (script à `8ec276d`) : liste fermée par clé, **aucune dépendance entre tranches** ; `show` à 7 clés.
4. nginx résout les amonts de tranche **à la requête** (`resolver 127.0.0.11 valid=10s`) : une recréation de `board` (nouvelle adresse) est prise en compte en ≤ 10 s, sans rechargement. Les `proxy_pass http://api:80` en dur de `/api/` et `/uploads/` n'interviennent pas dans PC.
5. Le journal de l'écoute 80 n'a **pas** de champ `upstream=` ; seule l'écoute 8088 l'a (claim, T1).
6. `db-init` : `REVOKE ALL` puis `GRANT` pour `identity` **et** `board`, sans transaction ; un rejeu avec `off` retire le droit T4.
7. Les 6 conteneurs ont `StartedAt` = 10/12 08:55:21 UTC, `restarts=0` : 2ᵉ redémarrage du démon ou de la machine en 3 jours, cause non établie. 146 Gio libres.
8. `docker-compose.yml` : `board` en `read_only`, `mem_limit` 768 Mio, healthcheck sur le port 8091 (`bash` + `/dev/tcp`, pas de `curl` dans l'image) ; `BOARD_PURGE_ENABLED: "off"`.
9. Les décisions D-T3-1 à D-T3-5 n'apparaissent pas dans `decisions.md` (écart documentaire).

**Non vérifié (aucune commande Docker lancée pour ce document)**
10. Que l'image `board` construite depuis `8ec276d` **démarre** sur cette pile avec la configuration actuelle (aucune variable nouvelle dans compose ; défauts d'`application.yml` non relus) : à voir en PC.5 (d), d'où le port d'abri `api:80`.
11. Durées sur la **base réelle** (dump, `verify`, recréation → `healthy` avec 15 000 cartes) et durée/espace du build de `board` : la [répétition du 10/12](../reviews/2026-12-10-board-t2-t4-rollback-rehearsal.md) donne les valeurs sur jeu synthétique (PC : 10,9 s ; `healthy` 5,6 s ; `verify` 3,5 s), à reconsigner au go.
12. Compatibilité du **format de baseline** de `verify` entre l'ancienne et la nouvelle image (PC.5 (e) 3).
13. Que `docker compose run --rm --no-deps -e … db-init` s'exécute tel quel (profil, sortie, code) et **la durée réelle de la fenêtre sans droits** (HYPOTHÈSE sur la prise d'effet immédiate des droits de table).
14. Les **preuves d'amont** du §2.7 (valeurs attendues de Symfony pour E12, nom du champ du jeton, forme exacte des réponses).
15. Le nom et l'exposition de la métrique d'interblocages abandonnés (`board.tx.retry.exhausted`) et du libellé de Flyway.
16. Le droit IAM de `api` pour `FileStorage::info` d'une clé absente (404 attendu ; 403 sans `ListBucket`) : le résultat du contrôle du 09/12 n'est pas dans mes sources.
17. Le comportement du claim de sonde sur la table de reçus de Symfony (risque 11 du plan N2).
18. La reprise après un redémarrage du démon **pendant** une surveillance : le fichier d'amonts est persistant (volume), mais l'ordre de redémarrage de `board` et de `database` n'a pas été exercé hors des deux redémarrages subis (tous revenus, `restarts=0`).
19. L'état des répétitions de T3 et T4 (P4-T3, P4-T4) et la clôture de celle de T2 (P8).
20. Chemin du verrou Docker : dossier de session, peut avoir disparu (§2.1).
21. Journal de `web` : l'historique `docker logs` dépend de la rotation du pilote de journaux ; le journal repart de la recréation du 09/12 13:33 UTC (comparaison « semaine précédente » de board-migration.md §9 impossible : on compare aux 24 h précédant T0).

- **R-CLAIM (répétition du 11/12)** : si `INVITATION_CLAIM_SECRET` est défini dans `.env` avec une valeur distincte de `INTERNAL_SECRET_IDENTITY_TO_BOARD`, identity signe ses claims avec ce secret ; Symfony et board les refusent, et ils passent tous en `FAILED`. Il ne faut pas le définir, ou lui donner la même valeur. Contrôle à ajouter au pré-contrôle (§2.2) : comparer l'**empreinte** des deux valeurs vues dans le conteneur identity, sans les afficher ; vérifier aussi qu'aucun message `symfony-invitations` n'est en `FAILED`. En exploitation, le claim a été constaté fonctionnel le 07/12.
- **Métrique d'interblocages** : `board_tx_retry_exhausted_total` est **illisible à `8ec276d`** (port de gestion limité à `health`, filtre JWT en 401). Le contrôle se fait par comptage des lignes `WARN` « Transaction abandonnée » dans le journal de board (0 à chaque phase le 11/12). Pour lire la métrique, il faut un changement de board-service (BackAli).

## 11. État des marqueurs (Paul, 10/12/2026)
- **Seuil** : figé au §2.4 (0 × 5xx, ≤ 5 sondes sans réponse par route) ; workorder T2 §1.3 point 12 mis à jour.
- **Remplis** depuis la [répétition du 10/12](../reviews/2026-12-10-board-t2-t4-rollback-rehearsal.md) : §2.4 (10 commutations), §2.5 (durée de `verify`), PC.5 (a), (b), (d), (f), T2.6 (avec l'échec V1 de RB2), §6.3 (commande exacte du rejeu).
- **Restent ouverts** (non exercés, répétition arrêtée en RB2 de T2) : `À MESURER (prochaine répétition)` : T3.5, T4.5, fenêtre sans droits du rejeu (§6.3) ; `À CONFIRMER (répétition)` : métrique d'interblocages (le port de gestion répond 401 sans justificatif), preuves d'amont du §2.7, contenu de l'image (PC.4), libellé Flyway (constaté : « validated 2 migrations »), compatibilité du format de baseline entre l'ancienne et la nouvelle image (en répétition, la baseline a été reprise avec la nouvelle image avant la fenêtre : faire de même en PC).
- **`À CONFIRMER PAR PAUL`** : P4-T3, P4-T4 : **non franchies** (répétitions de T3 et T4 non jouées) ; P8 (T2) : **non franchie** (RB2 en échec, V1 = 2). D-T3-1 à D-T3-5 : à consigner dans `decisions.md`.

## 12. État des marqueurs (Paul, 11/12/2026, après la [répétition U9a2](../reviews/2026-12-11-board-t2-t4-rehearsal-u9a2.md))
- **Levés** : T3.5, T4.5, fenêtre sans droits du rejeu (§6.3), preuves d'amont du §2.7 pour T3 et T4.
- **Portes** : P8 et P4-T3 franchies ; P4-T4 non déclarée franchie (variante A non conforme, G-T4-SQL et exercice de la variante B dus).
- **Restent ouverts** : preuve d'amont de T2 côté Symfony (`GET /api/cards/abc`) ; métrique d'interblocages (illisible à `8ec276d`, repli par le journal) ; contenu de l'image (PC.4) ; compatibilité du format de baseline (PC.5 (e) 3) ; D-T3-1 à D-T3-5 à consigner.
- Le §11 ci-dessus est l'état du 10/12, conservé pour l'historique.

## 13. État des marqueurs (Paul, 14/12/2026, après la [répétition G-T4-SQL du 14/12](../reviews/2026-12-14-board-t4-grant-variante-b.md))
- **G-T4-SQL tranchée** par l'utilisateur : variante B (`GRANT` seul, sans `REVOKE`) ; consignée dans [decisions.md](../specs/decisions.md).
- **Exercée** sur pile neuve `-p taskora-rehearsal` (images de `8ec276d`) : 0 × 5xx aux sondes T1, T2, `/api/me` pendant le `GRANT`, seul droit ajouté `INSERT` ; RB0–RB9 de T4 rejoués en un passage, sans relance ni arrêt.
- **Portes** : **P4-T4 franchie**. P8 et P4-T3 l'étaient déjà. Le go de T4 reste soumis à P3-T4 (T2 et T3 basculées, contrôles de T+1 h et T+4 h conformes), Q11, G-T4-4, G-T4-5, G-T4-ENV, G-T4-6.
- **Corrigés au §6.3** : relevé des droits complété par `USER_PRIVILEGES` ; étape 7 (comparer les restes `db-init`, ne pas attendre zéro) ; forme exercée du `GRANT` (`'board'@'%'`).
