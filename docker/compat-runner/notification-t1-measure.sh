#!/usr/bin/env bash
# Mesure SC-NOTIF-023 (docs/ci/requests/notification-t1.md NT2-T1), avant la répétition, hors CI de PR.
# Pile jetable créée et détruite par ce script (« down -v » sur CE projet seulement). À lancer depuis la
# racine d'un worktree, sous le verrou Docker partagé. Aucun .env lu, secrets éphémères jamais affichés.
#
#   docker/compat-runner/notification-t1-measure.sh [suffixe]     # projet taskora-notif-t1-mesure-<suffixe>
#
# CLIENTS (20) clients appellent GET /api/notifications/unread-count toutes les INTERVAL (15) s pendant
# DURATION (600) s, UNREAD (500) notifications non lues pour le compte, contre api:80 puis
# notification:8080. p50 et p95 sont lus côté nginx (champ rt=$request_time du journal de l'écoute 80,
# PR #58 : prérequis). Critère : p95 notification <= p95 Symfony + 20 ms. Code de sortie : 0 tenu, 2 non tenu.
# shellcheck disable=SC2086 # $COMPOSE : commande et options volontairement découpées
set -euo pipefail

CLIENTS="${CLIENTS:-20}"
INTERVAL="${INTERVAL:-15}"
DURATION="${DURATION:-600}"
UNREAD="${UNREAD:-500}"
PORT="${WEB_PORT:-18093}"
PROJECT="taskora-notif-t1-mesure-${1:-$$}"
fail() {
  echo "ÉCHEC : $*" >&2
  exit 1
}

grep -q 'rt=\$request_time' frontend/nginx.conf || fail "journal rt=\$request_time absent de frontend/nginx.conf (PR #58 requise)"
for tool in docker curl jq openssl; do command -v "$tool" > /dev/null || fail "$tool introuvable"; done

for name in JWT_PASSPHRASE INTERNAL_API_SECRET INTERNAL_SECRET_IDENTITY_TO_BOARD INTERNAL_SECRET_BOARD_TO_SYMFONY INTERNAL_SECRET_BOARD_TO_ATTACHMENT INTERNAL_SECRET_BOARD_TO_NOTIFICATION NOTIFICATION_DB_PASSWORD DB_PASSWORD DB_ROOT_PASSWORD APP_SECRET; do
  value="$(openssl rand -hex 32)"
  export "$name=$value"
done
export WEB_BIND=127.0.0.1 WEB_PORT="$PORT" API_BIND=127.0.0.1 DB_BIND=127.0.0.1
export API_PORT="$((PORT + 1))" DB_PORT="$((PORT + 2))"
COMPOSE="docker compose --env-file /dev/null -p $PROJECT -f docker-compose.yml --profile notification"

work="$(mktemp -d)"
pids=()
cleanup() {
  for pid in ${pids[@]+"${pids[@]}"}; do kill "$pid" 2> /dev/null || true; done
  $COMPOSE down -v --remove-orphans > /dev/null 2>&1 || true
  rm -rf "$work"
}
trap cleanup EXIT

$COMPOSE up -d --build --wait --wait-timeout 900 database api notification web
base="http://127.0.0.1:$PORT"
deadline=$((SECONDS + 180))
until curl -fs -o /dev/null "$base/api/health"; do
  [ "$SECONDS" -lt "$deadline" ] || fail "web non prêt"
  sleep 2
done

account="$(jq -nc --arg pw "$(openssl rand -hex 20)" '{email: "notif-mesure@exemple.test", name: "Mesure T1", password: $pw}')"
registered="$(curl -fsS -H 'Content-Type: application/json' --data "$account" "$base/api/auth/register")"
user="$(jq -r '.user.id' <<< "$registered")"
[[ "$user" =~ ^[0-9]+$ ]] || fail "inscription sans identifiant"
(umask 077 && printf 'header = "Authorization: Bearer %s"\n' "$(jq -r '.token' <<< "$registered")" > "$work/curl.conf")
unset registered

{
  echo "INSERT INTO taskora.notification (type, message, is_read, created_at, recipient_id) VALUES"
  for i in $(seq 1 "$UNREAD"); do
    sep=","
    [ "$i" -lt "$UNREAD" ] || sep=";"
    echo "('member_removed', 'mesure $i', 0, NOW(), $user)$sep"
  done
} | $COMPOSE exec -T database sh -c 'mariadb -uroot -p"$MARIADB_ROOT_PASSWORD"'
[ "$(curl -fsS -K "$work/curl.conf" "$base/api/notifications/unread-count")" = "{\"unread\":$UNREAD}" ] \
  || fail "le compte n'a pas $UNREAD notifications non lues"

client() {
  local end=$((SECONDS + DURATION)) next
  sleep $(($1 * INTERVAL / CLIENTS))
  while [ "$SECONDS" -lt "$end" ]; do
    next=$((SECONDS + INTERVAL))
    curl -s -o /dev/null -K "$work/curl.conf" -A "mesure-t1-$2" "$base/api/notifications/unread-count" || true
    [ "$SECONDS" -ge "$next" ] || sleep $((next - SECONDS))
  done
}

# Résultat dans p50 et p95 (ms), requêtes en 200 seulement ; toute autre réponse fait échouer la mesure.
measure() {
  local upstream="$1" tag="$2" lines n bad
  $COMPOSE exec -T web taskora-upstream set "NOTIFICATION_T1_UPSTREAM=$upstream" > /dev/null
  sleep 3
  pids=()
  for c in $(seq 0 $((CLIENTS - 1))); do
    client "$c" "$tag" &
    pids+=("$!")
  done
  wait "${pids[@]}"
  pids=()
  sleep 2
  lines="$($COMPOSE logs --no-color --no-log-prefix web | grep -F "\"mesure-t1-$tag\"" || true)"
  [ -n "$lines" ] || fail "$upstream : aucune requête dans le journal de web"
  bad="$(grep -vc '" 200 ' <<< "$lines" || true)"
  [ "$bad" -eq 0 ] || fail "$upstream : $bad réponse(s) différente(s) de 200"
  sed -n 's/.* rt=\([0-9.]*\)$/\1/p' <<< "$lines" | sort -g > "$work/$tag.rt"
  n="$(wc -l < "$work/$tag.rt" | tr -d ' ')"
  [ "$n" -gt 0 ] || fail "$upstream : aucun champ rt="
  read -r p50 p95 < <(awk '{ v[NR] = $1 * 1000 } END {
    a = int(NR * 0.50); if (a < NR * 0.50) a++
    b = int(NR * 0.95); if (b < NR * 0.95) b++
    printf "%.0f %.0f\n", v[a], v[b] }' "$work/$tag.rt")
  echo "$upstream : $n requêtes, p50 = $p50 ms, p95 = $p95 ms"
}

measure api:80 symfony
sf95="$p95"
measure notification:8080 notification
if [ "$p95" -le $((sf95 + 20)) ]; then
  echo "SC-NOTIF-023 tenu : p95 notification $p95 ms <= p95 Symfony $sf95 ms + 20 ms"
else
  echo "SC-NOTIF-023 NON tenu : p95 notification $p95 ms > p95 Symfony $sf95 ms + 20 ms"
  exit 2
fi
