#!/bin/bash
# Répétition RB0-RB9 de T5 de board (porte P4-T5, SC-TRASH-012) sur PILE JETABLE, jamais « taskora ».
# Images construites depuis le commit en production (état de départ : T1 à T4 sur board, api d'avant T5),
# puis GO-T5-0 (nouvelle image api), GO-T5-1 (route T5 et purge), retour arrière, re-bascule.
# Compte rendu : docs/reviews/2026-12-23-board-t5-rehearsal.md (~37 min pour « run »).
#
#   docs/ops/scripts/rehearsal-board-t5.sh build   # exporte les sources et construit les images t5reh/*
#   docs/ops/scripts/rehearsal-board-t5.sh run     # répétition, « down -v » final même en échec
#   docs/ops/scripts/rehearsal-board-t5.sh clean   # supprime les seules images t5reh/*
#
# Variables facultatives : WORK (dossier des sources et mesures), PROD_SHA, OLD_API_SHA, LOCK.
# Prérequis : Node >= 22 et Chromium de Playwright sur l'hôte (e2e), réseau (Maven, Composer, npm).
# Secrets générés ici, jamais affichés ; aucun .env lu ; stockage local. Code de sortie : 0 si tout tient.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
# shellcheck disable=SC2015 # « test && ok || ko » : ok et ko réussissent toujours
# shellcheck disable=SC2086,SC2154,SC2329 # PIDS en liste ; variables posées par eval ; fonctions appelées par trap
set -u -o pipefail

P=taskora-t5-rehearsal
PROD_SHA="${PROD_SHA:-a2b018a}"
# Dernier commit d'avant la construction de l'image api en service (09/12 14:08 UTC).
OLD_API_SHA="${OLD_API_SHA:-9ed2c0a}"
W_PORT=19580
A_PORT=19581
D_PORT=19507
MODE="${1:?build | run | clean}"

REPO="$(cd "$(dirname "$0")/../../.." && pwd)"
SCRIPTS="$REPO/docs/ops/scripts"
WORK="${WORK:-/private/tmp/claude-501/s/063802662890/scratchpad/t5reh}"
SRC="$WORK/src"
OUT="$WORK/out"
LOCK="${LOCK:-/private/tmp/claude-501/s/063802662890/scratchpad/docker-build.lock}"
mkdir -p "$SRC" "$OUT"
IMAGES=(t5reh/api:old t5reh/api:new t5reh/api:latest t5reh/api:avant-t5 t5reh/web:latest t5reh/identity:latest t5reh/board:latest)
unset COMPOSE_FILE COMPOSE_PROJECT_NAME COMPOSE_PROFILES

FAILS=0
LOCKED=0
STARTED=0
PIDS=""
log() { echo "$(date -u +%H:%M:%S) $*" | tee -a "$OUT/journal-$MODE.txt"; }
ok() { log "OK    $*"; }
ko() { log "ECHEC $*"; FAILS=$((FAILS + 1)); }
die() { ko "$* (arrêt)"; exit 1; }
expect() { if [ "$2" = "$3" ]; then ok "$1 = $2"; else ko "$1 = $2, attendu $3"; fi; }
now() { perl -MTime::HiRes=time -e 'printf "%.3f", time'; }
elapsed() { awk -v a="$1" -v b="$(now)" 'BEGIN{printf "%.2f", b - a}'; }
utc() { date -u +%Y-%m-%dT%H:%M:%SZ; }

FILES=(-f "$SRC/prod/docker-compose.yml" -f "$SCRIPTS/rehearsal-board-t5.override.yml")
DC=(docker compose --env-file /dev/null -p "$P" --project-directory "$SRC/prod" "${FILES[@]}" --profile identity --profile board)
DC_AVANT=(docker compose --env-file /dev/null -p "$P" --project-directory "$SRC/prod" "${FILES[@]}" -f "$SCRIPTS/rehearsal-board-t5-api-avant.override.yml" --profile identity --profile board)

take_lock() {
  timeout 30 docker version > /dev/null || die "docker muet"
  until mkdir "$LOCK" 2> /dev/null; do log "verrou Docker pris, attente"; sleep 15; done
  LOCKED=1
}
mem_avail_mib() { docker run --rm --name "$P-mem" --memory 32m --network none alpine:3 awk '/MemAvailable/{printf "%d", $2/1024}' /proc/meminfo; }
disk_gib() { df -g /System/Volumes/Data | awk 'NR==2{print $4}'; }
guard_resources() { # libellé, minimum de mémoire disponible en Mio
  m="$(mem_avail_mib)"
  d="$(disk_gib)"
  log "ressources ($1) : mémoire disponible de la VM ${m} Mio, disque libre ${d} Gio"
  [ "$m" -ge "$2" ] || die "mémoire insuffisante (${m} Mio < $2) : la production passe d'abord"
  [ "$d" -ge 15 ] || die "moins de 15 Gio de disque libre"
}
# Lecture seule : liste des conteneurs et images de la production, pour prouver qu'ils n'ont pas bougé.
prod_snapshot() {
  docker ps -a --no-trunc --filter label=com.docker.compose.project=taskora --format '{{.Names}} {{.ID}}' | sort
  docker images --no-trunc --format '{{.Repository}}:{{.Tag}} {{.ID}}' | grep '^taskora-' | sort
}

cleanup() {
  status=$?
  trap - EXIT INT TERM
  for pid in $PIDS; do kill "$pid" 2> /dev/null; done
  rm -f "$OUT"/h-*
  if [ "$STARTED" = 1 ]; then
    "${DC[@]}" logs --no-color > "$OUT/compose-logs.txt" 2>&1
    log "--- nettoyage : down -v de $P"
    "${DC[@]}" down -v --remove-orphans > "$OUT/down.log" 2>&1 || log "down -v en échec : voir $OUT/down.log"
    log "restes : conteneurs=$(docker ps -aq --filter "label=com.docker.compose.project=$P" | wc -l | tr -d ' ') volumes=$(docker volume ls -q --filter "label=com.docker.compose.project=$P" | wc -l | tr -d ' ') réseaux=$(docker network ls -q --filter "label=com.docker.compose.project=$P" | wc -l | tr -d ' ')"
  fi
  [ "$LOCKED" = 1 ] && rmdir "$LOCK" 2> /dev/null
  log "échecs : $FAILS ; mesures : $OUT"
  [ "$status" -ne 0 ] || [ "$FAILS" = 0 ] || status=1
  exit "$status"
}

# ================================================================== images
export_sources() {
  rm -rf "$SRC/prod" "$SRC/avant"
  mkdir -p "$SRC/prod" "$SRC/avant"
  git -C "$REPO" archive "$PROD_SHA" | tar -x -C "$SRC/prod"
  git -C "$REPO" archive "$OLD_API_SHA" backend | tar -x -C "$SRC/avant"
}
timed() { # libellé commande...
  lib=$1
  shift
  t0="$(now)"
  "$@" > "$OUT/build-$lib.log" 2>&1 || die "construction $lib en échec : $OUT/build-$lib.log"
  ok "construction $lib : $(elapsed "$t0") s"
}
if [ "$MODE" = build ]; then
  : > "$OUT/journal-build.txt"
  trap cleanup EXIT
  take_lock
  guard_resources "avant construction" 3000
  export_sources
  timed api-avant docker build -t t5reh/api:old "$SRC/avant/backend"
  timed api-t5 docker build -t t5reh/api:new "$SRC/prod/backend"
  docker tag t5reh/api:old t5reh/api:latest
  for s in web identity board; do
    timed "$s" "${DC[@]}" build "$s"
    guard_resources "après $s" 2000
  done
  exit 0
fi
if [ "$MODE" = clean ]; then
  : > "$OUT/journal-clean.txt"
  for i in "${IMAGES[@]}"; do docker image inspect "$i" > /dev/null 2>&1 && docker rmi "$i" > /dev/null && log "supprimée : $i"; done
  log "images t5reh restantes : $(docker images --format '{{.Repository}}' | grep -c '^t5reh/')"
  exit 0
fi
[ "$MODE" = run ] || die "mode inconnu"

# ================================================================== répétition
: > "$OUT/journal-run.txt"
rm -rf "$OUT/e2e-state" "$OUT/reports" "$OUT/verify" "$OUT"/sonde-* "$OUT"/api-logs.txt
mkdir -p "$OUT/e2e-state" "$OUT/reports" "$OUT/verify"
chmod 700 "$OUT/e2e-state"
for port in $W_PORT $A_PORT $D_PORT; do
  lsof -nP -iTCP:"$port" -sTCP:LISTEN > /dev/null 2>&1 && die "port $port déjà utilisé"
done
[ -z "$(docker ps -aq --filter "label=com.docker.compose.project=$P")" ] || die "des conteneurs du projet $P existent déjà"
for i in t5reh/api:old t5reh/api:new t5reh/web:latest t5reh/identity:latest t5reh/board:latest; do
  docker image inspect "$i" > /dev/null 2>&1 || die "image $i absente : lancer « build »"
done
trap cleanup EXIT
trap 'exit 130' INT TERM
take_lock
guard_resources "avant la pile" 3000
prod_snapshot > "$OUT/prod-avant.txt"

SECRETS=(APP_SECRET JWT_PASSPHRASE INTERNAL_API_SECRET INTERNAL_SECRET_IDENTITY_TO_BOARD INTERNAL_SECRET_BOARD_TO_SYMFONY DB_PASSWORD DB_ROOT_PASSWORD IDENTITY_DB_PASSWORD BOARD_DB_PASSWORD)
for n in "${SECRETS[@]}"; do export "$n=$(openssl rand -hex 32)"; done
export WEB_PORT=$W_PORT API_PORT=$A_PORT DB_PORT=$D_PORT WEB_BIND=127.0.0.1 API_BIND=127.0.0.1 DB_BIND=127.0.0.1
# Écart voulu avec la production : marqueur d'amont « on » (seule preuve de l'amont pour les e2e).
export BOARD_ROUTING_MARKER=on IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 TRASH_PURGE_OWNER=api
BASE="http://127.0.0.1:$W_PORT"
"${DC[@]}" config -q || die "configuration compose invalide"
docker tag t5reh/api:old t5reh/api:latest

# ------------------------------------------------------------------ outils
sql() { "${DC[@]}" exec -T database sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -uroot -N -B -e "$1"' sh "$1"; }
cid() { "${DC[@]}" ps -q "$1"; }
health() { docker inspect -f '{{.State.Health.Status}}' "$(cid "$1")" 2> /dev/null; }
state() { docker inspect -f '{{.Id}} {{.State.StartedAt}} {{.RestartCount}}' "$(cid "$1")"; }
ids() { for s in web board identity api database; do echo "$s $(state "$s")"; done; }
wait_healthy() {
  end=$((SECONDS + 600))
  for svc in "$@"; do
    until [ "$(health "$svc")" = healthy ]; do
      [ "$SECONDS" -lt "$end" ] || die "$svc pas « healthy » après 10 min"
      sleep 0.5
    done
  done
}
wait_200() { # chemin : cinq 200 de suite par web
  end=$((SECONDS + 300))
  good=0
  while [ "$good" -lt 5 ]; do
    [ "$SECONDS" -lt "$end" ] || die "web ne répond pas 200 sur $1"
    [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE$1")" = 200 ] && good=$((good + 1)) || good=0
    sleep 0.3
  done
}
show() { "${DC[@]}" exec -T web taskora-upstream show | grep -E '^(IDENTITY_UPSTREAM|BOARD_T[1-5]_UPSTREAM|TRASH_PURGE_OWNER)=' | tr '\n' ' '; }
upstream() {
  t0="$(now)"
  "${DC[@]}" exec -T web taskora-upstream set "$@" > /dev/null || die "taskora-upstream set $* refusé"
  ok "set $* : $(elapsed "$t0") s"
}
sonde_start() { # étiquette, puis « METHODE chemin » par route
  local e=$1 k=0 r m u
  shift
  PIDS=""
  for r in "$@"; do
    k=$((k + 1))
    m=${r%% *}
    u=${r#* }
    (while :; do
      echo "$(now) $(curl -s -m 2 -o /dev/null -w '%{http_code}' -X "$m" -H @"$OUT/h-probe" "$BASE$u")"
      sleep 0.1
    done > "$OUT/sonde-$e-$k.log") &
    PIDS="$PIDS $!"
    echo "$k $r" >> "$OUT/sonde-$e-routes.txt"
  done
}
sonde_stop() { # étiquette [502-admis] : bilan par route
  local pid k r res codes z
  for pid in $PIDS; do kill "$pid" 2> /dev/null; done
  wait $PIDS 2> /dev/null
  PIDS=""
  while read -r k r; do
    res="$(awk '$2=="000"{z++} $2 ~ /^5/{e++; if($2!="502")o++; if(!a)a=$1; b=$1} END{printf "total=%d sans_reponse=%d 5xx=%d autres_que_502=%d fenetre_s=%.2f", NR, z, e, o, (e? b-a : 0)}' "$OUT/sonde-$1-$k.log")"
    codes="$(awk '{print $2}' "$OUT/sonde-$1-$k.log" | sort | uniq -c | awk '{printf "%s:%d ", $2, $1}')"
    log "sonde $1 [$r] $res codes $codes"
    z="${res#*sans_reponse=}"
    [ "${z%% *}" -le 5 ] || ko "sonde $1 [$r] : plus de 5 sondes sans réponse (seuil du runbook)"
    if [ "${2:-}" = 502-admis ]; then
      case "$res" in *autres_que_502=0\ *) ;; *) ko "sonde $1 [$r] : 5xx autre que 502" ;; esac
    else
      case "$res" in *\ 5xx=0\ *) ;; *) ko "sonde $1 [$r] : 5xx" ;; esac
    fi
  done < "$OUT/sonde-$1-routes.txt"
}
save_api_logs() { "${DC[@]}" logs --no-color api >> "$OUT/api-logs.txt" 2>&1; }
verify() { # baseline|check étiquette
  mkdir -p "$OUT/verify/$2"
  chmod 777 "$OUT/verify/$2"
  t0="$(now)"
  "${DC[@]}" run --rm --no-deps -T -v "$OUT/verify/$2:/verify" board "--board.verify=$1" --board.verify.baseline-file=/verify/baseline.json > "$OUT/verify-$1-$2.log" 2>&1
  rc=$?
  summary="$(grep -hE 'V[0-9]+[^A-Za-z]|verify\.regressed' "$OUT/verify-$1-$2.log" | sed -E 's/^.*(V[0-9]|verify)/\1/' | tr '\n' ' ')"
  log "verify=$1 $2 : code $rc ($(elapsed "$t0") s) $summary"
  [ "$rc" = 0 ] || ko "verify=$1 $2 en code $rc"
}
outbox() { sql "SELECT CONCAT(destination,':',status,'=',COUNT(*)) FROM board.outbox_message WHERE status <> 'DELIVERED' AND status <> 'HELD' GROUP BY destination,status" | tr '\n' ' '; }
failed() { sql "SELECT (SELECT COUNT(*) FROM board.outbox_message WHERE status='FAILED') + (SELECT COUNT(*) FROM identity.outbox_message WHERE status='FAILED')"; }
pending() { sql "SELECT COUNT(*) FROM board.outbox_message WHERE status='PENDING'"; }
storage() { sql "SELECT CONCAT(status,'=',COUNT(*)) FROM board.outbox_message WHERE destination='symfony-storage' GROUP BY status" | tr '\n' ' '; }
wait_pending0() { # libellé
  t0="$(now)"
  end=$((SECONDS + 300))
  until [ "$(pending)" = 0 ]; do
    [ "$SECONDS" -lt "$end" ] || die "$1 : PENDING non vidé en 300 s"
    sleep 1
  done
  ok "$1 : outbox board PENDING=0 en $(elapsed "$t0") s, FAILED=$(failed)"
}
passes() { # côté issue depuis
  if [ "$1" = board ]; then
    "${DC[@]}" logs --no-color --since "$3" board 2> /dev/null | grep -c "trash-purge pass side=board outcome=$2"
  else
    "${DC[@]}" logs --no-color --no-log-prefix --since "$3" api 2> /dev/null | grep -c "^trash-purge pass side=api outcome=$2"
  fi
}
switch_lines() { "${DC[@]}" logs --no-color --no-log-prefix --since "$1" "$2" 2> /dev/null | grep -o "trash-purge switch side=$2.*" | tail -1; }
status_api() { "${DC[@]}" exec -T api php bin/console app:trash:purge-pass --status 2>&1 | grep -o 'trash-purge switch.*' | head -1; }

# ---- API par web (données synthétiques)
PW="reh-$(openssl rand -hex 16)"
register() { # étiquette -> $OUT/h-<étiquette>
  curl -fsS -m 30 -H 'Content-Type: application/json' \
    --data "$(jq -nc --arg e "t5reh-$1-$(openssl rand -hex 4)@exemple.test" --arg p "$PW" --arg n "Repetition $1" '{name:$n,email:$e,password:$p}')" \
    "$BASE/api/auth/register" | jq -er '.token' | { read -r t && (umask 077; echo "Authorization: Bearer $t" > "$OUT/h-$1"); }
}
post() { curl -fsS -m 30 -H @"$OUT/h-seed" -H 'Content-Type: application/json' --data "$2" "$BASE$1"; }
del() { curl -s -m 30 -o /dev/null -w '%{http_code}' -H @"$OUT/h-seed" -X DELETE "$BASE$1"; }
mk_board() { post /api/boards "{\"title\":\"$1\"}" | jq -er .id; }
mk_list() { post "/api/boards/$1/lists" '{"title":"Liste"}' | jq -er .id; }
mk_card() { # liste -> id d'une carte avec une image jointe
  c="$(post "/api/lists/$1/cards" '{"title":"Carte"}' | jq -er .id)" || return 1
  curl -fsS -m 30 -o /dev/null -H @"$OUT/h-seed" -F "file=@$OUT/pixel.png;type=image/png" "$BASE/api/cards/$c/attachments" || return 1
  echo "$c"
}
keys_of() { sql "SELECT k FROM (SELECT storage_key k FROM taskora.attachment WHERE card_id IN ($1) UNION SELECT thumb_key FROM taskora.attachment WHERE card_id IN ($1) UNION SELECT preview_key FROM taskora.attachment WHERE card_id IN ($1)) t WHERE k IS NOT NULL"; }
files() { "${DC[@]}" exec -T api find /app/public/uploads -type f; }
present() { # fichier de clés -> nombre de clés encore stockées
  files > "$OUT/files.txt"
  n=0
  while read -r k; do
    grep -qF "/$k" "$OUT/files.txt" && n=$((n + 1))
  done < "$1"
  echo "$n"
}
antedate() { # table jours id
  sql "UPDATE taskora.$1 SET deleted_at = DATE_SUB(NOW(), INTERVAL $2 DAY) WHERE id = $3 AND deleted_at IS NOT NULL"
}

# ---- e2e @board, mêmes variables que frontend.yml
e2e() { # nom config t1 t2 t3 t4 t5 [fichier...]
  name=$1
  shift
  cfg=$1 t1=$2 t2=$3 t3=$4 t4=$5 t5=$6
  shift 6
  (cd "$SRC/prod/frontend" && rm -rf reports &&
    E2E_BASE_URL="$BASE" E2E_BACKEND="$cfg" E2E_BOARD_CONFIG="$cfg" E2E_BOARD_BACKEND="$t1" \
      E2E_BOARD_T2_BACKEND="$t2" E2E_BOARD_T3_BACKEND="$t3" E2E_BOARD_T4_BACKEND="$t4" E2E_BOARD_T5_BACKEND="$t5" \
      E2E_BOARD_STATE_DIR="$OUT/e2e-state" CI=true timeout 900 npx playwright test "$@" --grep @board --project=chromium --workers=2 \
      > "$OUT/e2e-$name.log" 2>&1
  )
  rc=$?
  head="$(grep -m1 '<testsuites ' "$SRC/prod/frontend/reports/e2e-junit.xml" 2> /dev/null)"
  res="$(echo "$head" | grep -oE '(tests|failures|skipped|errors)="[0-9]+"' | tr -d '"' | tr '\n' ' ')"
  log "e2e $name ($cfg) : code $rc $res durée $(grep -oE 'passed \([0-9.]+[ms]+\)' "$OUT/e2e-$name.log" | tail -1)"
  cp -R "$SRC/prod/frontend/reports" "$OUT/reports/$name" 2> /dev/null
  [ "$rc" = 0 ] || ko "e2e $name en échec : $OUT/e2e-$name.log"
}

printf 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR4nGNgYGD4DwABBAEAHnOcQAAAAABJRU5ErkJggg==' | base64 -d > "$OUT/pixel.png"
(cd "$SRC/prod/frontend" && { [ -d node_modules ] || npm ci --no-audit --no-fund > "$OUT/npm-ci.log" 2>&1; } && npx playwright install chromium > "$OUT/pw-install.log" 2>&1) || die "préparation des e2e en échec"

# ================================================================== RB0
log "=== RB0 : pile neuve (api d'avant T5 $OLD_API_SHA ; web, identity, board $PROD_SHA)"
STARTED=1
"${DC_AVANT[@]}" up -d --no-build database api web identity board > "$OUT/up.log" 2>&1 || die "up en échec : $OUT/up.log"
wait_healthy database api identity board
wait_200 /api/health
sql "ALTER TABLE identity.user_account AUTO_INCREMENT = 1000000"
IDENTITY_STATE="$(state identity)"
log "amonts : $(show)"
register seed || die "inscription impossible"
register probe || die "inscription impossible"
guard_resources "pile démarrée" 1000

log "=== RB1 : référence verify, puis e2e C1 (jeux croisés, T1 seule sur board)"
verify baseline rb1
e2e c1 C1 board symfony symfony symfony symfony

# ================================================================== T2 à T4 (état de la production)
log "=== T2, T3, T4 sur board (état de la production)"
PROBES=("GET /api/boards" "GET /api/me" "GET /api/health" "GET /api/boards/0/cards" "GET /api/cards/0/comments")
ids > "$OUT/ids-ref.txt"
for k in 2 3; do
  sonde_start "t$k" "${PROBES[@]}"
  sleep 3
  upstream "BOARD_T${k}_UPSTREAM=board:8080"
  sleep 5
  sonde_stop "t$k"
done
# Droit de T4 (variante B, comme en production).
sql "GRANT INSERT ON taskora.attachment TO 'board'@'%'; FLUSH PRIVILEGES"
sonde_start t4 "${PROBES[@]}"
sleep 3
upstream BOARD_T4_UPSTREAM=board:8080
sleep 5
sonde_stop t4
ids | diff "$OUT/ids-ref.txt" - > /dev/null && ok "T2 à T4 : aucun conteneur recréé" || ko "conteneur recréé par une commutation"
log "amonts : $(show)"
wait_pending0 "après T4"
verify check rb1

# ================================================================== GO-T5-0
mounts() { docker inspect "$(cid api)" --format '{{range .Mounts}}{{.Destination}}={{.RW}} {{end}}'; }
internal() { # code HTTP [avec-secret]
  if [ -n "${1:-}" ]; then
    "${DC[@]}" exec -T api sh -c 'curl -s -o /dev/null -w "%{http_code}" -X POST -H "Content-Type: application/json" -H "X-Internal-Secret: $INTERNAL_SECRET_BOARD_TO_SYMFONY" -d "{\"eventId\":\"00000000-0000-4000-8000-000000000000\",\"keys\":[]}" http://127.0.0.1:80/internal/storage/release'
  else
    "${DC[@]}" exec -T api sh -c 'curl -s -o /dev/null -w "%{http_code}" -X POST -H "Content-Type: application/json" -d "{}" http://127.0.0.1:80/internal/storage/release'
  fi
}
T50_PROBES=("GET /api/boards" "GET /api/me" "GET /api/health" "GET /uploads/absent.pdf" "GET /api/notifications" "DELETE /api/trash/cards/999999999")
recreate_api() { # étiquette
  save_api_logs
  ids > "$OUT/ids-$1-avant.txt"
  "${DC[@]}" --dry-run up -d --no-deps --no-build api > "$OUT/dry-$1.txt" 2>&1
  log "dry-run $1, conteneurs recréés : $(grep -E 'Recreate' "$OUT/dry-$1.txt" | grep -oE 'Container [a-z0-9-]+' | sort -u | tr '\n' ' ')"
  sonde_start "$1" "${T50_PROBES[@]}"
  sleep 5
  t0="$(now)"
  "${DC[@]}" up -d --no-deps --no-build api > "$OUT/up-$1.log" 2>&1 || die "recréation d'api ($1) en échec"
  wait_healthy api
  ok "$1 : api healthy en $(elapsed "$t0") s"
  wait_200 /api/health
  sleep 5
  sonde_stop "$1" 502-admis
  changed="$(ids | diff "$OUT/ids-$1-avant.txt" - | grep '^>' | awk '{print $2}' | tr '\n' ' ')"
  expect "$1 : services recréés" "$changed" "api "
}

log "=== GO-T5-0 : état de départ"
expect "montages d'api avant T5-0" "$(mounts | tr ' ' '\n' | sed '/^$/d' | sort | tr '\n' ' ')" "/app/config/jwt=true /app/public/uploads=true "
expect "release avant T5-0 (route absente)" "$(internal)" 404
AVANT_ID="$(docker inspect "$(cid api)" --format '{{.Image}}')"
docker tag "$AVANT_ID" t5reh/api:avant-t5 && ok "image en service étiquetée avant-t5"
docker tag t5reh/api:new t5reh/api:latest
recreate_api t50
log "montages : $(mounts)"
grep -q 'TRASH_PURGE_OWNER=api ' <<< "$(show)" && ok "show : TRASH_PURGE_OWNER=api" || ko "show sans TRASH_PURGE_OWNER=api"
expect "--status" "$(status_api)" "trash-purge switch side=api enabled=on owner=api active=yes"
expect "release sans secret" "$(internal)" 401
expect "release avec secret, liste vide" "$(internal x)" 400
log "lignes trash-purge au démarrage : $("${DC[@]}" logs --no-color api 2> /dev/null | grep -c trash-purge)"

log "=== GO-T5-0 : retour arrière d'image (commande du runbook), puis de nouveau T5-0"
docker tag t5reh/api:avant-t5 t5reh/api:latest
recreate_api t50rb
expect "image d'api revenue" "$(docker inspect "$(cid api)" --format '{{.Image}}')" "$AVANT_ID"
expect "release après retour" "$(internal)" 404
docker tag t5reh/api:new t5reh/api:latest
T50="$(utc)"
recreate_api t50bis
expect "release avec secret après nouveau T5-0" "$(internal x)" 400

log "=== T5-0 : première passe de Symfony (+5 min) sur une carte échue"
B0="$(mk_board Temoin)" && L0="$(mk_list "$B0")" && S="$(mk_card "$L0")" || die "données témoin impossibles"
keys_of "$S" > "$OUT/keys-symfony.txt"
expect "corbeille de la carte témoin" "$(del "/api/cards/$S")" 204
antedate card 40 "$S"
end=$((SECONDS + 420))
until [ "$(passes api executed "$T50")" -ge 1 ]; do
  [ "$SECONDS" -lt "$end" ] || die "aucune passe de Symfony en 7 min"
  sleep 5
done
log "$("${DC[@]}" logs --no-color --no-log-prefix --since "$T50" api 2> /dev/null | grep '^trash-purge pass' | head -1)"
expect "passe Symfony : clés témoin restantes sur $(wc -l < "$OUT/keys-symfony.txt" | tr -d ' ')" "$(present "$OUT/keys-symfony.txt")" 0
expect "passes exécutées par board depuis T5-0" "$(passes board executed "$T50")" 0
verify check rb1

# ================================================================== GO-T5-1
log "=== GO-T5-1 : jeu échu (31 j) et non échu (29 j)"
for side in exp kept; do
  B="$(mk_board "Hote $side")" && L="$(mk_list "$B")" && C="$(mk_card "$L")" || die "jeu $side"
  LX="$(mk_list "$B")" && CL="$(mk_card "$LX")" || die "jeu $side"
  BX="$(mk_board "Jete $side")" && LB="$(mk_list "$BX")" && CB="$(mk_card "$LB")" || die "jeu $side"
  keys_of "$C,$CL,$CB" > "$OUT/keys-$side.txt"
  eval "${side}_C=$C ${side}_LX=$LX ${side}_BX=$BX ${side}_CARDS=$C,$CL,$CB"
  expect "corbeille $side (carte, liste, tableau)" "$(del "/api/cards/$C") $(del "/api/lists/$LX") $(del "/api/boards/$BX")" "204 204 204"
done
# Carte non échue supprimée définitivement à la main : preuve d'amont.
B="$(mk_board Preuve)" && L="$(mk_list "$B")" && PROOF="$(mk_card "$L")" || die "carte de preuve"
keys_of "$PROOF" > "$OUT/keys-preuve.txt"
expect "corbeille carte de preuve" "$(del "/api/cards/$PROOF")" 204
NK="$(wc -l < "$OUT/keys-exp.txt" | tr -d ' ')"
expect "objets échus stockés avant" "$(present "$OUT/keys-exp.txt")" "$NK"
log "fichiers dans le volume avant T5-1 : $(files | wc -l | tr -d ' ')"
t0="$(now)"
"${DC[@]}" exec -T database sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb-dump -uroot --all-databases --single-transaction --quick --routines --triggers --events' > "$OUT/dump-avant-t5.sql"
ok "dump avant-t5 : $(wc -c < "$OUT/dump-avant-t5.sql" | tr -d ' ') octets en $(elapsed "$t0") s"
rm -f "$OUT/dump-avant-t5.sql"
# Antidatage juste avant la bascule.
antedate card 31 "$exp_C"; antedate board_list 31 "$exp_LX"; antedate board 31 "$exp_BX"
antedate card 29 "$kept_C"; antedate board_list 29 "$kept_LX"; antedate board 29 "$kept_BX"
verify baseline t5
expect "garde T1 à T4" "$("${DC[@]}" exec -T web taskora-upstream show | grep -cE '^BOARD_T(1|2|3|4)_UPSTREAM=board:8080$')" 4
before="$(show)"
"${DC[@]}" exec -T web taskora-upstream set BOARD_T5_UPSTREAM=board:8080 > "$OUT/refus-route.log" 2>&1 && ko "route seule acceptée" || ok "route T5 seule : refusée"
"${DC[@]}" exec -T web taskora-upstream set TRASH_PURGE_OWNER=board > "$OUT/refus-owner.log" 2>&1 && ko "purge seule acceptée" || ok "propriétaire board seul : refusé"
expect "amonts inchangés après les deux refus" "$(show)" "$before"
WEB_STATE="$(state web)"; API_STATE="$(state api)"; BOARD_STATE="$(state board)"
T5_PROBES=("GET /api/boards" "GET /api/boards/0/cards" "GET /api/boards/0/labels" "GET /api/cards/0/comments" "GET /api/me" "GET /api/health" "DELETE /api/trash/cards/999999999")
sonde_start t51 "${T5_PROBES[@]}"
sleep 5
T0="$(utc)"
T0E="$(date +%s)"
upstream BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board
log "amonts : $(show)"
sleep 65
sonde_stop t51
expect "interrupteur vu par board" "$(switch_lines "$T0" board)" "trash-purge switch side=board enabled=on owner=board active=yes"
expect "interrupteur vu par api" "$(switch_lines "$T0" api)" "trash-purge switch side=api enabled=on owner=board active=no"
expect "--status" "$(status_api)" "trash-purge switch side=api enabled=on owner=board active=no"

log "=== preuve d'amont T5"
marker="$(curl -s -m 30 -D - -o /dev/null -X DELETE -H @"$OUT/h-seed" "$BASE/api/trash/cards/$PROOF" | tr -d '\r' | awk 'NR==1{c=$2} tolower($1)=="x-taskora-backend:"{m=$2} END{print c, m}')"
expect "suppression définitive (code, amont)" "$marker" "204 board"
wait_pending0 "libération"
log "messages symfony-storage : $(storage)"
expect "objets de la carte de preuve restants" "$(present "$OUT/keys-preuve.txt")" 0
# api ne journalise pas une libération réussie (fingers_crossed) : la preuve est DELIVERED et l'absence des objets.

log "=== RB3 : e2e C5 (pendant l'attente de la première passe de board)"
e2e c5 C5 board board board board board

log "=== première passe de board (T0 + 5 min)"
end=$((SECONDS + 420))
until [ "$(passes board executed "$T0")" -ge 1 ]; do
  [ "$SECONDS" -lt "$end" ] || die "aucune passe de board en 7 min"
  sleep 2
done
log "$("${DC[@]}" logs --no-color --no-log-prefix --since "$T0" board 2> /dev/null | grep -o 'trash-purge pass.*' | head -1)"
log "première passe journalisée au plus tard à T0 + $(($(date +%s) - T0E)) s (les e2e peuvent l'avoir précédée) ; horodatage : $("${DC[@]}" logs --no-color -t --since "$T0" board 2> /dev/null | grep -m1 'trash-purge pass side=board outcome=executed' | grep -oE '20[0-9-]+T[0-9:]+' | head -1) ; T0 : $T0"
wait_pending0 "après la passe"
expect "passes exécutées board / api depuis T0" "$(passes board executed "$T0") / $(passes api executed "$T0")" "1 / 0"
expect "objets échus restants (sur $NK)" "$(present "$OUT/keys-exp.txt")" 0
expect "objets non échus stockés" "$(present "$OUT/keys-kept.txt")" "$(wc -l < "$OUT/keys-kept.txt" | tr -d ' ')"
expect "échus restants en base (carte, liste, tableau)" "$(sql "SELECT CONCAT((SELECT COUNT(*) FROM taskora.card WHERE id IN ($exp_CARDS)),' ',(SELECT COUNT(*) FROM taskora.board_list WHERE id=$exp_LX),' ',(SELECT COUNT(*) FROM taskora.board WHERE id=$exp_BX))")" "0 0 0"
expect "non échus conservés en base (cartes, liste, tableau)" "$(sql "SELECT CONCAT((SELECT COUNT(*) FROM taskora.card WHERE id IN ($kept_CARDS)),' ',(SELECT COUNT(*) FROM taskora.board_list WHERE id=$kept_LX),' ',(SELECT COUNT(*) FROM taskora.board WHERE id=$kept_BX))")" "3 1 1"
log "messages symfony-storage : $(storage) ; FAILED=$(failed)"
verify check t5
log "web non recréé : $([ "$(state web)" = "$WEB_STATE" ] && echo oui || echo non) ; api : $([ "$(state api)" = "$API_STATE" ] && echo oui || echo non) ; board : $([ "$(state board)" = "$BOARD_STATE" ] && echo oui || echo non)"
[ "$(state web)$(state api)$(state board)" = "$WEB_STATE$API_STATE$BOARD_STATE" ] || ko "conteneur recréé ou redémarré pendant T5-1"

# ================================================================== RB4 retour arrière
log "=== RB4 : retour arrière avec une libération en attente (api suspendu pendant la suppression)"
B="$(mk_board Attente)" && L="$(mk_list "$B")" && W="$(mk_card "$L")" || die "carte d'attente"
keys_of "$W" > "$OUT/keys-attente.txt"
expect "corbeille carte d'attente" "$(del "/api/cards/$W")" 204
docker pause "$(cid api)" > /dev/null
expect "suppression définitive, api suspendu" "$(del "/api/trash/cards/$W")" 204
sleep 3
log "outbox pendant la suspension : $(outbox)"
docker unpause "$(cid api)" > /dev/null
wait_healthy api
sonde_start rb4 "${T5_PROBES[@]}"
sleep 5
TR="$(utc)"
upstream BOARD_T5_UPSTREAM=api:80 TRASH_PURGE_OWNER=api
log "amonts : $(show)"
sleep 65
sonde_stop rb4
wait_pending0 "retour arrière"
log "messages symfony-storage : $(storage)"
expect "objets de la carte d'attente restants" "$(present "$OUT/keys-attente.txt")" 0
expect "interrupteur vu par api" "$(switch_lines "$TR" api)" "trash-purge switch side=api enabled=on owner=api active=yes"
expect "interrupteur vu par board" "$(switch_lines "$TR" board)" "trash-purge switch side=board enabled=on owner=api active=no"
verify check t5

log "=== RB5 : écritures et purge par Symfony (e2e C4, puis boucle +5 min)"
B="$(mk_board Retour)" && L="$(mk_list "$B")" && R="$(mk_card "$L")" || die "carte de retour"
keys_of "$R" > "$OUT/keys-retour.txt"
expect "corbeille carte de retour" "$(del "/api/cards/$R")" 204
antedate card 31 "$R"
e2e c4 C4 board board board board symfony
end=$((SECONDS + 420))
until [ "$(passes api executed "$TR")" -ge 1 ]; do
  [ "$SECONDS" -lt "$end" ] || die "aucune passe de Symfony en 7 min après le retour"
  sleep 5
done
log "$("${DC[@]}" logs --no-color --no-log-prefix --since "$TR" api 2> /dev/null | grep '^trash-purge pass' | head -1)"
expect "passes exécutées api / board depuis le retour" "$(passes api executed "$TR") / $(passes board executed "$TR")" "1 / 0"
expect "objets de la carte échue restants" "$(present "$OUT/keys-retour.txt")" 0
log "=== RB6"
wait_pending0 "RB6"
verify check t5

# ================================================================== RB7
log "=== RB7 : re-bascule"
sonde_start rb7 "${T5_PROBES[@]}"
sleep 5
upstream BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board
sleep 15
sonde_stop rb7
e2e c5bis C5 board board board board board e2e/board-t5.spec.ts
expect "carte de preuve toujours introuvable après re-bascule" "$(curl -s -m 10 -o /dev/null -w '%{http_code}' -H @"$OUT/h-seed" "$BASE/api/cards/$PROOF")" 404
wait_pending0 "RB7"
verify check t5

# ================================================================== SC-TRASH-012, passes répétées
log "=== fenêtres de purge répétées (cadence réduite : tic 5 s, 1re passe 20 s, intervalle 60 s ; api et board recréés)"
save_api_logs
"${DC[@]}" logs --no-color board > "$OUT/board-logs-avant-cadence.txt" 2>&1
TRASH_PURGE_TICK_SECONDS=5 TRASH_PURGE_FIRST_DELAY_SECONDS=20 TRASH_PURGE_INTERVAL_SECONDS=60 BOARD_PURGE_TICK=PT5S BOARD_PURGE_FIRST_DELAY=PT20S BOARD_PURGE_INTERVAL=PT60S \
  "${DC[@]}" up -d --no-deps --no-build api board > "$OUT/up-cadence.log" 2>&1 || die "recréation à cadence réduite"
wait_healthy api board
wait_200 /api/health
log "amonts après recréation d'api et de board (état persistant) : $(show)"
window() { # libellé côté-actif côté-inactif
  sleep 90 # laisse l'interrupteur et la cadence prendre effet
  w="$(utc)"
  sleep 190
  a="$(passes "$2" executed "$w")"
  i="$(passes "$3" executed "$w")"
  log "$1 (190 s) : $2 exécutées=$a ; $3 exécutées=$i sautées=$(passes "$3" skipped "$w")"
  [ "$a" -ge 2 ] && [ "$i" = 0 ] && ok "$1 : un seul exécutant" || ko "$1 : exécutants inattendus"
}
window "propriétaire board" board api
upstream BOARD_T5_UPSTREAM=api:80 TRASH_PURGE_OWNER=api
window "propriétaire api" api board
upstream TRASH_PURGE_OWNER=none
sleep 30
w="$(utc)"
sleep 130
expect "none : exécutées api / board" "$(passes api executed "$w") / $(passes board executed "$w")" "0 / 0"
upstream TRASH_PURGE_OWNER=api
log "--- redémarrage de web : état persistant"
before="$(show)"
"${DC[@]}" restart web > /dev/null 2>&1
wait_200 /api/health
expect "amonts après redémarrage de web" "$(show)" "$before"
verify check t5

# ================================================================== RB8
log "=== RB8 : journaux"
save_api_logs
"${DC[@]}" logs --no-color > "$OUT/compose-logs.txt" 2>&1
cat "$OUT/api-logs.txt" "$OUT/board-logs-avant-cadence.txt" "$OUT/compose-logs.txt" > "$OUT/all-logs.txt"
leak=0
for n in "${SECRETS[@]}"; do grep -qaF -- "${!n}" "$OUT/all-logs.txt" && leak=$((leak + 1)); done
expect "secrets dans les journaux" "$leak" 0
expect "jetons JWT" "$(grep -caE 'eyJ[A-Za-z0-9_-]+\.eyJ[A-Za-z0-9_-]+' "$OUT/all-logs.txt")" 0
expect "e-mails en INFO (board, identity, api)" "$(grep -aE '^(board|identity|api)-1' "$OUT/all-logs.txt" | grep -aE '(^|[^A-Z])INFO([^A-Z]|$)' | grep -ciE '@exemple\.test')" 0
expect "t5-secret- dans board" "$(grep -aE '^board-1' "$OUT/all-logs.txt" | grep -cF 't5-secret-')" 0
for s in board identity; do log "ERROR $s : $(grep -aE "^$s-1" "$OUT/all-logs.txt" | grep -c ' ERROR ')"; done
log "api error|critical|exception (lignes uniques) : $(grep -aE '^api-1' "$OUT/all-logs.txt" | grep -iE '\.(ERROR|CRITICAL)|"level":"error"|Uncaught' | sort -u | wc -l | tr -d ' ')"
"${DC[@]}" logs --no-color web 2> /dev/null > "$OUT/web-logs.txt"
log "web : $(grep -cE '" [0-9]{3} ' "$OUT/web-logs.txt") requêtes ; 5xx par route :"
grep -E '" 5[0-9]{2} ' "$OUT/web-logs.txt" | sed -E 's/^.*"([A-Z]+ [^ ?]+)[^"]*" (5[0-9]{2}).*/\1 \2/' | sed -E 's#/[0-9]+#/N#g' | sort | uniq -c | tee -a "$OUT/journal-run.txt"
expect "identity inchangé depuis RB0" "$(state identity)" "$IDENTITY_STATE"
log "redémarrages : $(for s in web board identity api database; do printf '%s=%s ' "$s" "$(docker inspect -f '{{.RestartCount}}' "$(cid "$s")")"; done)"
guard_resources "fin" 500
prod_snapshot > "$OUT/prod-apres.txt"
diff "$OUT/prod-avant.txt" "$OUT/prod-apres.txt" > /dev/null && ok "production : mêmes conteneurs et images taskora-* qu'au début" || ko "production : liste différente"
log "=== RB9 : nettoyage (down -v)"
exit 0
