#!/usr/bin/env bash
# Tests de routage de nginx.conf pour les emplacements PUBLICS d'attachment (T2, T3) et de notification
# (T1, T2), dans les deux sens (lot ci/routage-attachment-notification) :
#   (a) volume neuf, aucune clé commutée : toutes les routes vont à api:80 (comportement inchangé) ;
#   (b) chaque clé commutée n'attire QUE ses chemins : ATTACHMENT_T2 (cartes/pièces jointes, renommage,
#       /api/uploads), ATTACHMENT_T3 (/preview), NOTIFICATION_T1 (/api/notifications[/...]), NOTIFICATION_T2
#       (/api/push[/...]) ; les chemins voisins (/content, /api/notificationsX, /api/pushX, commentaires,
#       checklist, boards) restent sur api ;
#   (c) réciproque : les cinq tranches de board commutées sur board:8080 n'attirent AUCUN chemin
#       d'attachment ni de notification, et les chemins de board ne vont ni à attachment ni à notification ;
#   (d) limites : un corps de 106 Mo est refusé (413) sur les chemins T2 d'attachment, un corps de 1 Mo
#       est accepté ; sur /api/auth/ la limite de 64 Kio de l'identité reste en place (non régressé) ;
#   (e) les clés de la liste fermée : ATTACHMENT_T2/T3 n'acceptent que api:80 | attachment:8080,
#       NOTIFICATION_T1/T2 que api:80 | notification:8080 (valeurs croisées refusées).
# Usage : nginx-routing-attachment-notification.sh [préfixe des ressources jetables]
# Image légère (nginx:1.29-alpine + nginx.conf et scripts montés en lecture seule, sans build Angular) ;
# quatre amonts factices (api, attachment, notification, board) répondent leur nom ; réseau, conteneurs
# et volume jetables (préfixe), supprimés à la fin. Aucune pile compose. Prérequis : docker, curl.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
IMAGE="${WEB_BASE_IMAGE:-nginx:1.29-alpine}"
PREFIX="${1:-taskora-routing-test}-$$"
NET="$PREFIX-net"
fail() {
  echo "ÉCHEC : $*" >&2
  exit 1
}
cleanup() {
  docker rm -f "$PREFIX-web" "$PREFIX-api" "$PREFIX-attachment" "$PREFIX-notification" "$PREFIX-board" > /dev/null 2>&1 || true
  docker volume rm -f "$PREFIX-v" > /dev/null 2>&1 || true
  docker network rm "$NET" > /dev/null 2>&1 || true
  rm -rf "$SCRIPTS"
}
trap cleanup EXIT
SCRIPTS=

# Copie des scripts avec le mode 0755 (le Dockerfile les copie avec --chmod=0755).
SCRIPTS="$(mktemp -d)"
cp "$ROOT/frontend/docker/taskora-upstream" "$ROOT/frontend/docker/15-taskora-upstreams.sh" "$SCRIPTS/"
chmod 0755 "$SCRIPTS"/*
docker network create "$NET" > /dev/null
for name in api attachment notification board; do
  # Répond son nom sur 80 et 8080, quels que soient la méthode et le chemin ; lit le corps.
  docker run -d --name "$PREFIX-$name" --network "$NET" --network-alias "$name" --entrypoint sh "$IMAGE" -c "
    printf 'server { listen 80; listen 8080; client_max_body_size 200m; default_type text/plain; location / { return 200 \"$name\"; } }\n' > /etc/nginx/conf.d/default.conf
    exec nginx -g 'daemon off;'" > /dev/null
done
docker volume create "$PREFIX-v" > /dev/null
docker run -d --name "$PREFIX-web" --network "$NET" -p 127.0.0.1::80 \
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
  [ "$(curl -s -o /dev/null -w '%{http_code}' "$BASE/api/health" || true)" = 200 ] && break
  sleep 0.5
done
[ "$(curl -s "$BASE/api/health" || true)" = api ] || {
  docker logs "$PREFIX-web" >&2 || true
  fail "web ne démarre pas ou /api/health ne répond pas api"
}

# expect <méthode> <chemin> <amont attendu>
expect() {
  got="$(curl -s -X "$1" --max-time 10 "$BASE$2" || true)"
  [ "$got" = "$3" ] || fail "$1 $2 → « $got », attendu « $3 »"
}
set_keys() { docker exec "$PREFIX-web" taskora-upstream set "$@" > /dev/null || fail "set $* refusé"; }

ATT_T2=("POST /api/cards/12/attachments" "GET /api/cards/12/attachments" "PATCH /api/attachments/7" "DELETE /api/attachments/7" "POST /api/uploads" "POST /api/cards/abc/attachments" "PATCH /api/attachments/x-y")
ATT_T3=("GET /api/attachments/7/preview" "GET /api/attachments/abc/preview")
NOTIF_T1=("GET /api/notifications" "GET /api/notifications/" "POST /api/notifications/read-all" "PATCH /api/notifications/5/read" "GET /api/notifications/unread-count")
NOTIF_T2=("GET /api/push" "POST /api/push/subscriptions" "DELETE /api/push/subscriptions/3" "GET /api/push/public-key")
# Voisins : jamais capturés par les expressions de ce lot ; restent sur api quand seules ces clés sont commutées.
NEIGHBOURS=("GET /api/notificationsX" "GET /api/pushX" "GET /api/pusher/1" "GET /api/uploads/1" "GET /api/attachments" "GET /api/attachments/7/other" "GET /api/attachments/7/preview/x" "GET /api/cards/1/attachments/2" "GET /api/me/x" "GET /api/import/trello" "GET /api/boards/1/trello-files/2")

# Chemins de board : sur api tant que les clés de board ne sont pas commutées.
BOARDISH=("GET /api/cards/1/comments" "GET /api/cards/1/checklist" "GET /api/boards/1")

each() { # tableau (par nom), amont attendu
  local ref="$1[@]"
  for r in "${!ref}"; do expect "${r%% *}" "${r#* }" "$2"; done
}

# ---------------------------------------------------------------- (a) défaut : tout sur api
each ATT_T2 api
each ATT_T3 api
each NOTIF_T1 api
each NOTIF_T2 api
each NEIGHBOURS api
each BOARDISH api
expect GET /api/attachments/7/content api
echo "(a) OK : volume neuf, toutes les routes publiques d'attachment et de notification vont à api:80."

# ---------------------------------------------------------------- (b) une clé à la fois
set_keys ATTACHMENT_T2_UPSTREAM=attachment:8080
each ATT_T2 attachment
each ATT_T3 api
each NOTIF_T1 api
each NOTIF_T2 api
each NEIGHBOURS api
each BOARDISH api
expect GET /api/attachments/7/content api
set_keys ATTACHMENT_T2_UPSTREAM=api:80
echo "(b) OK : ATTACHMENT_T2 attire ses 7 chemins et rien d'autre."

set_keys ATTACHMENT_T3_UPSTREAM=attachment:8080
each ATT_T3 attachment
each ATT_T2 api
each NOTIF_T1 api
each NEIGHBOURS api
set_keys ATTACHMENT_T3_UPSTREAM=api:80
echo "(b) OK : ATTACHMENT_T3 attire /preview seulement."

set_keys NOTIFICATION_T1_UPSTREAM=notification:8080
each NOTIF_T1 notification
each NOTIF_T2 api
each ATT_T2 api
each ATT_T3 api
each NEIGHBOURS api
set_keys NOTIFICATION_T1_UPSTREAM=api:80
echo "(b) OK : NOTIFICATION_T1 attire /api/notifications[/…] seulement."

set_keys NOTIFICATION_T2_UPSTREAM=notification:8080
each NOTIF_T2 notification
each NOTIF_T1 api
each ATT_T2 api
each ATT_T3 api
each NEIGHBOURS api
set_keys NOTIFICATION_T2_UPSTREAM=api:80
echo "(b) OK : NOTIFICATION_T2 attire /api/push[/…] seulement."

# ---------------------------------------------------------------- (c) sens inverse : board
BOARD_PATHS=("GET /api/boards" "GET /api/boards/1" "GET /api/boards/1/lists" "GET /api/boards/1/cards" "GET /api/cards/9" "POST /api/cards/9/move" "GET /api/labels/3" "GET /api/cards/9/checklist" "GET /api/cards/9/comments" "DELETE /api/comments/4" "DELETE /api/trash/cards/5")
set_keys BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board
each BOARD_PATHS board
each ATT_T2 api
each ATT_T3 api
each NOTIF_T1 api
each NOTIF_T2 api
expect GET /api/attachments/7/content api
expect GET /uploads/a.png api
# Tout commuté en même temps : chaque famille garde ses chemins.
set_keys ATTACHMENT_T2_UPSTREAM=attachment:8080 ATTACHMENT_T3_UPSTREAM=attachment:8080 NOTIFICATION_T1_UPSTREAM=notification:8080 NOTIFICATION_T2_UPSTREAM=notification:8080
each BOARD_PATHS board
each ATT_T2 attachment
each ATT_T3 attachment
each NOTIF_T1 notification
each NOTIF_T2 notification
each NEIGHBOURS api
echo "(c) OK : board, attachment et notification commutés ensemble ne se capturent pas mutuellement."

# ---------------------------------------------------------------- (d) limites de corps
big_status() { # chemin, taille en Mo
  head -c "$(($2 * 1024 * 1024))" /dev/zero | curl -s -o /dev/null -w '%{http_code}' --max-time 60 -X POST --data-binary @- -H 'Content-Type: application/octet-stream' "$BASE$1" || true
}
for p in /api/uploads /api/cards/1/attachments; do
  [ "$(big_status "$p" 106)" = 413 ] || fail "(d) $p : 106 Mo non refusé (413)"
  [ "$(big_status "$p" 1)" = 200 ] || fail "(d) $p : 1 Mo refusé"
done
[ "$(big_status /api/auth/login 1)" = 413 ] || fail "(d) /api/auth/login : 1 Mo non refusé (limite d'identité de 64 Kio)"
echo "(d) OK : 413 à 106 Mo et 200 à 1 Mo sur les chemins T2 d'attachment ; limite de 64 Kio d'identité intacte."

# ---------------------------------------------------------------- (e) liste fermée
refused() { if docker exec "$PREFIX-web" taskora-upstream set "$@" > /dev/null 2>&1; then fail "(e) « set $* » accepté"; fi; }
refused ATTACHMENT_T2_UPSTREAM=notification:8080
refused ATTACHMENT_T3_UPSTREAM=board:8080
refused ATTACHMENT_T3_UPSTREAM=attachment:9999
refused NOTIFICATION_T1_UPSTREAM=attachment:8080
refused NOTIFICATION_T2_UPSTREAM=notification:80
refused NOTIFICATION_T2_UPSTREAM=api:8080
echo "(e) OK : valeurs croisées et hors liste refusées."
echo "TOUS LES CAS OK."
