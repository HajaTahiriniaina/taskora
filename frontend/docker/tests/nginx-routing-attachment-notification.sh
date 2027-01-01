#!/usr/bin/env bash
# Tests de routage de nginx.conf pour les emplacements PUBLICS d'attachment et de notification (lot
# ci/routage-attachment-notification ; phase 8, lot R3). Une clé n'a plus qu'une valeur admise :
#   (a) « legacy » posé à la création du volume : chaque route va à son service Java ; les chemins voisins,
#       non capturés par une tranche, reçoivent le 404 de nginx (SC-RETRAIT-010) ;
#   (b) chaque variable d'amont n'attire QUE ses chemins : amonts de test, un hôte par clé (voir
#       fixtures/tranches.sh) : ATTACHMENT_T1 (/content toutes méthodes, /uploads/), T2 (cartes/pièces
#       jointes, renommage, /api/uploads), T3 (/preview), NOTIFICATION_T1 (/api/notifications[/...]) et T2
#       (/api/push[/...]) ;
#   (c) réciproque : les chemins de board vont à leur tranche, aucun à attachment ni à notification ;
#   (d) limites : un corps de 106 Mo est refusé (413) sur les chemins d'attachment, un corps de 1 Mo est
#       accepté ; sur /api/auth/ la limite de 64 Kio de l'identité reste en place (non régressé) ;
#   (e) liste fermée : valeurs croisées, hors liste et « api:80 » refusées (SC-RETRAIT-011).
# « api » reste sur le réseau comme témoin : il ne doit plus rien recevoir.
# Usage : nginx-routing-attachment-notification.sh [préfixe des ressources jetables]
# Image légère (nginx:1.30-alpine + nginx.conf et scripts montés en lecture seule, sans build Angular) ;
# amonts factices qui répondent leur nom ; réseau, conteneurs et volume jetables (préfixe), supprimés à la
# fin. Aucune pile compose. Prérequis : docker, curl.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
IMAGE="${WEB_BASE_IMAGE:-nginx:1.30-alpine}"
PREFIX="${1:-taskora-routing-test}-$$"
NET="$PREFIX-net"
UPSTREAMS="api identity board attachment notification import"
SCRIPTS=
fail() {
  echo "ÉCHEC : $*" >&2
  exit 1
}
# shellcheck source=fixtures/tranches.sh
. "$ROOT/frontend/docker/tests/fixtures/tranches.sh"
# shellcheck source=fixtures/reponses-legacy.sh
. "$ROOT/frontend/docker/tests/fixtures/reponses-legacy.sh"
cleanup() {
  local name
  for name in web $UPSTREAMS; do docker rm -f "$PREFIX-$name" > /dev/null 2>&1 || true; done
  stop_slices
  docker volume rm -f "$PREFIX-v" > /dev/null 2>&1 || true
  docker network rm "$NET" > /dev/null 2>&1 || true
  if [ -n "$SCRIPTS" ]; then rm -rf "$SCRIPTS"; fi
}
trap cleanup EXIT

# Copie des scripts avec le mode 0755 (le Dockerfile les copie avec --chmod=0755).
SCRIPTS="$(mktemp -d)"
cp "$ROOT/frontend/docker/taskora-upstream" "$ROOT/frontend/docker/15-taskora-upstreams.sh" "$SCRIPTS/"
chmod 0755 "$SCRIPTS"/*
docker network create "$NET" > /dev/null
for name in $UPSTREAMS; do
  # Répond son nom sur 80 et 8080, quels que soient la méthode et le chemin ; lit le corps.
  docker run -d --name "$PREFIX-$name" --network "$NET" --network-alias "$name" --entrypoint sh "$IMAGE" -c "
    printf 'server { listen 80; listen 8080; client_max_body_size 200m; default_type text/plain; location / { add_header X-Amont $name always; return 200 \"$name\"; } }\n' > /etc/nginx/conf.d/default.conf
    exec nginx -g 'daemon off;'" > /dev/null
done
docker volume create "$PREFIX-v" > /dev/null
docker run -d --name "$PREFIX-web" --network "$NET" -p 127.0.0.1::80 -e API_GATEWAY_UPSTREAM=legacy \
  -v "$ROOT/frontend/nginx.conf":/etc/nginx/conf.d/default.conf:ro \
  -v "$SCRIPTS/taskora-upstream":/usr/local/bin/taskora-upstream:ro \
  -v "$SCRIPTS/15-taskora-upstreams.sh":/docker-entrypoint.d/15-taskora-upstreams.sh:ro \
  -v "$PREFIX-v":/etc/nginx/taskora-upstreams "$IMAGE" > /dev/null
PORT="$(docker inspect -f '{{(index (index .NetworkSettings.Ports "80/tcp") 0).HostPort}}' "$PREFIX-web" 2> /dev/null || true)"
[ -n "$PORT" ] || {
  docker logs "$PREFIX-web" >&2 || true
  fail "web n'a pas démarré (port non publié)"
}
BASE="http://127.0.0.1:$PORT"

for _ in $(seq 1 60); do
  [ "$(curl -s -o /dev/null -w '%{http_code}' "$BASE/" || true)" = 200 ] && break
  sleep 0.5
done
[ "$(curl -s -o /dev/null -w '%{http_code}' "$BASE/" || true)" = 200 ] || {
  docker logs "$PREFIX-web" >&2 || true
  fail "web ne démarre pas"
}
start_slices

# expect <méthode> <chemin> <amont attendu | « HTTP 404 » (réponse exacte de nginx)>
expect() {
  local got out
  if [ "$3" = "HTTP 404" ]; then
    out="$(legacy_answer "$PORT" "$1" "$2" notfound)" || fail "SC-RETRAIT-010 : $1 $2 : $out"
    return 0
  fi
  got="$(slice_of "$BASE" "$1" "$2")"
  [ "$got" = "$3" ] || fail "$1 $2 → « $got », attendu « $3 »"
}

ATT_T1=("GET /api/attachments/7/content" "HEAD /api/attachments/7/content" "POST /api/attachments/7/content" "PATCH /api/attachments/7/content" "DELETE /api/attachments/7/content" "GET /uploads/a.png")
ATT_T2=("POST /api/cards/12/attachments" "GET /api/cards/12/attachments" "PATCH /api/attachments/7" "DELETE /api/attachments/7" "POST /api/uploads" "POST /api/cards/abc/attachments" "PATCH /api/attachments/x-y")
ATT_T3=("GET /api/attachments/7/preview" "GET /api/attachments/abc/preview")
NOTIF_T1=("GET /api/notifications" "GET /api/notifications/" "POST /api/notifications/read-all" "PATCH /api/notifications/5/read" "GET /api/notifications/unread-count")
NOTIF_T2=("GET /api/push" "POST /api/push/subscriptions" "DELETE /api/push/subscriptions/3" "GET /api/push/public-key")
# Voisins : capturés par aucune tranche, ils restent sur « location /api/ ».
NEIGHBOURS=("GET /api/notificationsX" "GET /api/pushX" "GET /api/pusher/1" "GET /api/uploads/1" "GET /api/attachments" "GET /api/attachments/7/other" "GET /api/attachments/7/preview/x" "GET /api/cards/1/attachments/2" "GET /api/me/x" "GET /api/boards/1/trello-files/2")
# Chemins de board et d'identity : « MÉTHODE chemin clé ».
BOARD_PATHS=("GET /api/boards BOARD_T1" "GET /api/boards/1 BOARD_T1" "GET /api/boards/1/lists BOARD_T2" "GET /api/boards/1/cards BOARD_T2" "GET /api/boards/1/snapshot BOARD_T2" "GET /api/cards/9 BOARD_T2" "POST /api/cards/9/move BOARD_T2" "GET /api/labels/3 BOARD_T3" "GET /api/cards/9/checklist BOARD_T3" "GET /api/cards/9/comments BOARD_T4" "DELETE /api/comments/4 BOARD_T4" "DELETE /api/trash/cards/5 BOARD_T5")
IDENTITY_PATHS=("POST /api/auth/login IDENTITY" "GET /api/me IDENTITY")

each() { # tableau (par nom), amont attendu
  local ref="$1[@]" r
  for r in "${!ref}"; do expect "${r%% *}" "${r#* }" "$2"; done
}
each_slice() { # tableau (par nom), clé attendue
  local ref="$1[@]" r
  for r in "${!ref}"; do expect_slice "${r%% *}" "${r#* }" "$2"; done
}

# ---------------------------------------------------------------- (a) legacy : chaque route à son service
each ATT_T1 attachment
each ATT_T2 attachment
each ATT_T3 attachment
each NOTIF_T1 notification
each NOTIF_T2 notification
each NEIGHBOURS "HTTP 404"
for r in "${BOARD_PATHS[@]}"; do
  read -r method path _ <<< "$r"
  expect "$method" "$path" board
done
expect GET /api/me identity
echo "(a) OK : legacy, chaque route à son service Java, voisins en 404 de nginx."

# ---------------------------------------------------------------- (b), (c) une clé, ses chemins
check_slice_variables "$PREFIX-web"
for r in "${ATT_T1[@]}"; do
  # /uploads/ suit l'adresse de la famille (hors des routes $route_… de l'API).
  key=ATTACHMENT_T1
  [ "${r#* }" != /uploads/a.png ] || key=ATTACHMENT
  expect_slice "${r%% *}" "${r#* }" "$key"
done
each_slice ATT_T2 ATTACHMENT_T2
each_slice ATT_T3 ATTACHMENT_T3
each_slice NOTIF_T1 NOTIFICATION_T1
each_slice NOTIF_T2 NOTIFICATION_T2
each_slice NEIGHBOURS "HTTP 404"
for r in "${BOARD_PATHS[@]}" "${IDENTITY_PATHS[@]}"; do
  read -r method path key <<< "$r"
  expect_slice "$method" "$path" "$key"
done
echo "(b) OK : chaque route d'attachment et de notification n'attire que ses chemins."
echo "(c) OK : board et identity ne capturent aucun de ces chemins, et réciproquement."

# ---------------------------------------------------------------- (d) limites de corps
big_status() { # chemin, taille en Mo
  head -c "$(($2 * 1024 * 1024))" /dev/zero | curl -s -o /dev/null -w '%{http_code}' --max-time 60 -X POST --data-binary @- -H 'Content-Type: application/octet-stream' "$BASE$1" || true
}
for p in /api/uploads /api/cards/1/attachments /api/attachments/7/content; do
  [ "$(big_status "$p" 106)" = 413 ] || fail "(d) $p : 106 Mo non refusé (413)"
  [ "$(big_status "$p" 1)" = 200 ] || fail "(d) $p : 1 Mo refusé"
done
[ "$(big_status /api/auth/login 1)" = 413 ] || fail "(d) /api/auth/login : 1 Mo non refusé (limite d'identité de 64 Kio)"
echo "(d) OK : 413 à 106 Mo et 200 à 1 Mo sur les chemins d'attachment ; limite de 64 Kio d'identité intacte."

# ---------------------------------------------------------------- (e) liste fermée
refused() { if docker exec "$PREFIX-web" taskora-upstream set "$@" > /dev/null 2>&1; then fail "(e) « set $* » accepté"; fi; }
for key in ATTACHMENT_T1 ATTACHMENT_T2 ATTACHMENT_T3 NOTIFICATION_T1 NOTIFICATION_T2; do
  refused "${key}_UPSTREAM=$(tr '[:upper:]' '[:lower:]' <<< "${key%_*}"):8080"
done
refused API_GATEWAY_UPSTREAM=notification:8080
echo "(e) OK : clés supprimées et valeur hors liste refusées."

logs="$(docker logs "$PREFIX-api" 2>&1)"
if grep -qE '"(GET|HEAD|POST|PATCH|DELETE) /' <<< "$logs"; then fail "SC-RETRAIT-010 : « api » a reçu une requête"; fi
echo "TOUS LES CAS OK."
