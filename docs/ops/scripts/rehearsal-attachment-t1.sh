#!/bin/bash
# Répétition de la bascule de T1 d'attachment sur PILE JETABLE (jamais `taskora`) : RB0-RB9 (version pile), latence
# SC-ATTACH-043 et contrôle des URL présignées. Compte rendu : docs/reviews/2026-12-15-attachment-t1-{rehearsal,latency}.md
#
#   rehearsal-attachment-t1.sh s3mock   émulateur de la CI (adobe/s3mock) : RB0-RB9 + latence
#   rehearsal-attachment-t1.sh minio    MinIO réel (signature v4 contrôlée) : URL présignées 302 d'attachment ET de Symfony
#
# Verrou Docker partagé obligatoire (pris ici). Projet compose dédié `taskora-att-rehearsal-<mode>`, ports 18xxx, secrets
# éphémères jamais affichés, `down -v` à la fin (trap). Aucune valeur de secret n'est écrite.
set -u -o pipefail
MODE="${1:?s3mock|minio}"
REPO="$(cd "$(dirname "$0")/../../.." && pwd)"
OUT="${OUT:-/private/tmp/claude-501/s/063802662890/scratchpad/rehearsal-$MODE}"
LOCK=/private/tmp/claude-501/s/063802662890/scratchpad/docker-build.lock
P="taskora-att-rehearsal-$MODE"
mkdir -p "$OUT"; : > "$OUT/journal.txt"
log() { echo "$*" | tee -a "$OUT/journal.txt"; }

timeout 30 docker version > /dev/null || { echo "docker muet"; exit 1; }
cd "$REPO" || exit 1
avail=$(df -g /System/Volumes/Data | awk 'NR==2{print $4}'); log "disque libre: ${avail} Gio"; [ "$avail" -ge 15 ] || { log "disque insuffisant"; exit 1; }

# --- verrou (libéré dès la fin du build ; repris pour la pile : la pile jetable est elle-même sous verrou)
until mkdir "$LOCK" 2> /dev/null; do sleep 15; done
COMPOSE=true
cleanup() {
  log "--- nettoyage ($P)"
  $COMPOSE down -v --remove-orphans > /dev/null 2>&1
  docker volume ls -q --filter "name=$P" | xargs -r docker volume rm > /dev/null 2>&1
  [ "${KEEP_IMAGES:-0}" = 1 ] || docker images --format '{{.Repository}}:{{.Tag}}' | grep "^taskora-att-rehearsal" | xargs -r docker rmi > /dev/null 2>&1
  rmdir "$LOCK" 2> /dev/null
}

trap cleanup EXIT
for n in JWT_PASSPHRASE INTERNAL_API_SECRET INTERNAL_SECRET_IDENTITY_TO_BOARD INTERNAL_SECRET_BOARD_TO_SYMFONY INTERNAL_SECRET_BOARD_TO_ATTACHMENT BOARD_DB_PASSWORD IDENTITY_DB_PASSWORD ATTACHMENT_DB_PASSWORD DB_PASSWORD DB_ROOT_PASSWORD APP_SECRET; do
  export "$n=$(openssl rand -hex 32)"
done
export API_BIND=127.0.0.1 BOARD_BIND=127.0.0.1 ATTACHMENT_BIND=127.0.0.1 WEB_BIND=127.0.0.1 WEB_INTERNAL_BIND=127.0.0.1 DB_BIND=127.0.0.1
export WEB_PORT=18080 WEB_INTERNAL_PORT=18088 API_PORT=18081 DB_PORT=13307 BOARD_PORT=18083 ATTACHMENT_PORT=18084
export ATTACHMENT_ROUTING_MARKER=on BOARD_ROUTING_MARKER=on BOARD_GRANT_COMMENT_FILES=on
export ATTACHMENT_CI_S3_BUCKET=taskora-ci ATTACHMENT_CI_S3_REGION=eu-west-3 ATTACHMENT_CI_S3_PREFIX=/ci-pref/
FILES="-f docker-compose.yml -f docker-compose.board-dev.yml -f docker-compose.attachment-dev.yml -f docker-compose.attachment-ci.yml"
[ "$MODE" = minio ] && FILES="$FILES -f docs/ops/scripts/rehearsal-minio.override.yml" && export REH_MINIO_USER="u$(openssl rand -hex 6)" REH_MINIO_PASS="$(openssl rand -hex 16)"
COMPOSE="docker compose --env-file /dev/null -p $P $FILES --profile identity --profile board --profile attachment"

BASE=http://127.0.0.1:18080
RUNNER_TEMP="$OUT"; export RUNNER_TEMP COMPOSE

log "=== RB0 : pile neuve ($MODE) $(date -u +%H:%M:%S)"
$COMPOSE up -d --build > "$OUT/up.log" 2>&1 || { log "ECHEC up -d --build"; tail -30 "$OUT/up.log"; exit 1; }
log "construction + démarrage : terminé $(date -u +%H:%M:%S)"
if [ "$MODE" = minio ]; then
  $COMPOSE exec -T s3 true 2> /dev/null
  docker run --rm --network "${P}_backend" --entrypoint sh bitnamilegacy/minio-client:latest -c "mc alias set l http://s3:9000 '$REH_MINIO_USER' '$REH_MINIO_PASS' > /dev/null && mc mb -p l/$ATTACHMENT_CI_S3_BUCKET" > "$OUT/mc-mb.log" 2>&1
  $COMPOSE up -d --no-deps --force-recreate api attachment > /dev/null 2>&1
fi
docker/compat-runner/attachment-stack.sh wait-healthy database api identity board attachment 2>&1 | tee -a "$OUT/journal.txt"
docker/compat-runner/attachment-stack.sh wait-web 2>&1 | tee -a "$OUT/journal.txt"
docker/compat-runner/attachment-stack.sh snapshot 2>&1 | sed 's/ [0-9a-f]\{64\}//' | tee -a "$OUT/journal.txt"
$COMPOSE exec -T web taskora-upstream show | grep '^ATTACHMENT_' | tr '\n' ' ' | tee -a "$OUT/journal.txt"; echo | tee -a "$OUT/journal.txt"

# Clés valides sans objet (302 sans contrôle d'existence, S3) : AAAA/MM/<hex32>/nom
mkkey() { printf '2026/12/%s/probe-%s.txt' "$(openssl rand -hex 16)" "$1"; }
NET="${P}_backend"
curlnet() { docker run --rm --network "$NET" curlimages/curl:8.11.1 "$@"; }
HOSTH="Host: taskora.exemple.test"
code() { curl -s -m 5 -o /dev/null -w '%{http_code}' -H "$HOSTH" "$BASE$1"; }

if [ "$MODE" = minio ]; then
  log "=== MinIO : URL présignées (302) contre un stockage qui contrôle la signature v4"
  K=$(mkkey m1)
  echo "contenu de repetition" > "$OUT/probe.txt"
  docker run --rm --network "$NET" -v "$OUT:/o:ro" --entrypoint sh bitnamilegacy/minio-client:latest -c "mc alias set l http://s3:9000 '$REH_MINIO_USER' '$REH_MINIO_PASS' > /dev/null && mc cp /o/probe.txt l/$ATTACHMENT_CI_S3_BUCKET/ci-pref/$K" > "$OUT/mc-cp.log" 2>&1
  for amont in api:80 attachment:8080; do
    $COMPOSE exec -T web taskora-upstream set "ATTACHMENT_T1_UPSTREAM=$amont" > /dev/null
    sleep 2
    h=$(curl -s -m 5 -D - -o /dev/null -H "$HOSTH" "$BASE/uploads/$K")
    st=$(printf '%s' "$h" | head -1 | awk '{print $2}'); loc=$(printf '%s' "$h" | grep -i '^location:' | tr -d '\r' | cut -d' ' -f2-)
    mk=$(printf '%s' "$h" | grep -ci '^x-taskora-backend: attachment')
    # Suivi du Location depuis le réseau de la pile (hôte s3:9000) : signature valide -> 200 ; signature altérée -> 403
    ok=$(curlnet -s -o /dev/null -w '%{http_code}' "$loc")
    bad=$(curlnet -s -o /dev/null -w '%{http_code}' "${loc%?}$( [ "${loc: -1}" = a ] && echo b || echo a )")
    algo=$(printf '%s' "$loc" | grep -o 'X-Amz-Algorithm=[A-Z0-9-]*' | head -1)
    log "amont=$amont statut=$st marqueur_attachment=$mk $algo : Location valide -> $ok ; signature altérée -> $bad"
  done
  log "(aucune valeur de signature ni d'URL n'est consignée)"
  exit 0
fi

# ------------------------------------------------------------------ s3mock : RB1 à RB9
log "=== RB1 : storage-check et verify=baseline"
$COMPOSE run --rm --no-deps -T attachment --attachment.storage-check > "$OUT/storage-check.log" 2>&1; log "storage-check exit=$?"
mkdir -p "$OUT/verify"; chmod 777 "$OUT/verify"
$COMPOSE run --rm --no-deps -T -v "$OUT/verify:/verify" attachment --attachment.verify=baseline --attachment.verify.baseline-file=/verify/baseline.json > "$OUT/verify-baseline.log" 2>&1; log "verify baseline exit=$?"

SONDES=""
sonde_start() { e=$1; shift; k=0; for u in "$@"; do k=$((k+1)); ( while :; do echo "$(date -u +%H:%M:%S) $(curl -s -m 2 -o /dev/null -w '%{http_code}' -H "$HOSTH" "$BASE$u")"; sleep 0.1; done > "$OUT/sonde-$e-$k.log" ) & SONDES="$SONDES $!"; done; }
sonde_stop() { kill $SONDES 2> /dev/null; wait $SONDES 2> /dev/null; SONDES=""; }
sonde_bilan() { for f in "$OUT"/sonde-"$1"-*.log; do awk -v f="$(basename "$f")" '$2=="000"{z++} $2 ~ /^5/{e++} END{print f, "total="NR, "sans_reponse="z+0, "5xx="e+0}' "$f"; done | tee -a "$OUT/journal.txt"; }
KP=$(mkkey s1); KQ=$(mkkey s2)
ROUTES=("/uploads/$KP" "/uploads/$KQ" "/api/attachments/0/content" "/api/health")
setT1() { local t0 t1; t0=$(date +%s.%N); $COMPOSE exec -T web taskora-upstream set "ATTACHMENT_T1_UPSTREAM=$1" > /dev/null; t1=$(date +%s.%N); printf 'set %s : %.2f s\n' "$1" "$(echo "$t1 - $t0" | bc)" | tee -a "$OUT/journal.txt"; }
marker() { curl -s -m 5 -D - -o /dev/null -H "$HOSTH" "$BASE/uploads/$KP" | grep -i '^x-taskora-backend' | tr -d '\r'; }

log "=== RB2/RB4/RB7 : commutations sous sondes 10/s (seuil : 0 x 5xx, <= 5 sans réponse par route)"
sonde_start sw "${ROUTES[@]}"; sleep 3
setT1 attachment:8080; sleep 3; log "marqueur après RB2 : $(marker)"
setT1 api:80;          sleep 3; log "marqueur après RB4 : [$(marker)] (vide = Symfony)"
setT1 attachment:8080; sleep 3; log "marqueur après RB7 : $(marker)"
setT1 api:80;          sleep 15
sonde_stop; sonde_bilan sw
docker/compat-runner/attachment-stack.sh unchanged "RB2-RB7" 2>&1 | tee -a "$OUT/journal.txt"

log "=== RB3 : corpus de chemins (statuts comparés Symfony / attachment, mêmes requêtes)"
cmp_codes() { for u in "/uploads/$KP" "/uploads/absent.pdf" "/uploads/../etc/passwd" "/uploads/2026/12/" "/uploads/2026/12/zz/x.txt"; do printf '%s ' "$(code "$u")"; done; echo; }
a=$(cmp_codes); setT1 attachment:8080; sleep 2; b=$(cmp_codes); setT1 api:80
log "statuts Symfony    : $a"; log "statuts attachment : $b"; [ "$a" = "$b" ] && log "corpus identique" || log "ECART de statuts"

log "=== RB6 : verify=check"
$COMPOSE run --rm --no-deps -T -v "$OUT/verify:/verify" attachment --attachment.verify=check --attachment.verify.baseline-file=/verify/baseline.json > "$OUT/verify-check.log" 2>&1; log "verify check exit=$?"

log "=== RB8 : journaux"
for s in attachment api web; do
  n5=$($COMPOSE logs --no-color --no-log-prefix "$s" 2>&1 | grep -cE '" 5[0-9]{2} '); ne=$($COMPOSE logs --no-color --no-log-prefix "$s" 2>&1 | grep -c ' ERROR ')
  log "$s : 5xx=$n5 ERROR=$ne"
done
log "signatures dans le journal d'attachment : $($COMPOSE logs --no-color --no-log-prefix attachment 2>&1 | grep -ci 'X-Amz-Signature')"

log "=== Latence SC-ATTACH-043 : 1 000 requêtes /uploads/<clé> sur 200 clés, via web"
: > "$OUT/keys.txt"; for i in $(seq 1 200); do mkkey "k$i" >> "$OUT/keys.txt"; echo >> "$OUT/keys.txt"; done; sed -i '' '/^$/d' "$OUT/keys.txt"
mesure() { # mesure ETIQ : 100 requêtes d'échauffement puis 1 000 mesurées (curl time_total, ms)
  for i in $(seq 1 100); do curl -s -o /dev/null -H "$HOSTH" "$BASE/uploads/$(sed -n "$(( (i % 200) + 1 ))p" "$OUT/keys.txt")"; done
  : > "$OUT/lat-$1.txt"
  for i in $(seq 1 1000); do curl -s -o /dev/null -w '%{time_total}\n' -H "$HOSTH" "$BASE/uploads/$(sed -n "$(( (i % 200) + 1 ))p" "$OUT/keys.txt")" >> "$OUT/lat-$1.txt"; done
  sort -n "$OUT/lat-$1.txt" | awk -v e="$1" '{a[NR]=$1*1000} END{printf "%s : n=%d p50=%.1f ms p95=%.1f ms max=%.1f ms\n", e, NR, a[int(NR*0.5)], a[int(NR*0.95)], a[NR]}' | tee -a "$OUT/journal.txt"; }
for tour in 1 2; do
  setT1 api:80;          mesure "symfony-tour$tour"
  setT1 attachment:8080; mesure "attachment-tour$tour"
done
setT1 api:80
log "=== fin $(date -u +%H:%M:%S)"
