#!/usr/bin/env bash
# Routage de l'adresse fixe des notifications de board-service (SC-NOTIF-036, écoute interne 8088) :
#   (a) volume neuf : POST /internal/notifications va à api:80, URI fixe (chaîne de requête retirée),
#       en-tête X-Internal-Secret transmis ; 9 Kio acceptés, 17 Kio → 413 ;
#   (b) autre méthode, chemin voisin → 404 JSON de nginx ; écoute 80 → 404 ; claim inchangé ;
#   (c) NOTIFICATION_T3_UPSTREAM=notification:8080 n'attire que ce chemin ; réciproque avec la clé de board ;
#   (d) commutations répétées sous trafic : aucune réponse autre que 200, conteneur web ni recréé ni
#       redémarré ; valeurs hors liste refusées.
# Usage : nginx-routing-notification-internal.sh [préfixe des ressources jetables]
# Image légère (nginx:1.29-alpine + nginx.conf et scripts montés en lecture seule, sans build Angular) ;
# amonts factices (api, notification, board) ; réseau, conteneurs et volume jetables (préfixe), supprimés
# à la fin. Aucune pile compose. Prérequis : docker, curl.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
IMAGE="${WEB_BASE_IMAGE:-nginx:1.29-alpine}"
PREFIX="${1:-taskora-routing-internal}-$$"
NET="$PREFIX-net"
fail() {
  echo "ÉCHEC : $*" >&2
  exit 1
}
WORK=
cleanup() {
  docker rm -f "$PREFIX-web" "$PREFIX-api" "$PREFIX-notification" "$PREFIX-board" > /dev/null 2>&1 || true
  docker volume rm -f "$PREFIX-v" > /dev/null 2>&1 || true
  docker network rm "$NET" > /dev/null 2>&1 || true
  if [ -n "$WORK" ]; then rm -rf "$WORK"; fi
}
trap cleanup EXIT

# Copie des scripts avec le mode 0755 (le Dockerfile les copie avec --chmod=0755).
WORK="$(mktemp -d)"
cp "$ROOT/frontend/docker/taskora-upstream" "$ROOT/frontend/docker/15-taskora-upstreams.sh" "$WORK/"
chmod 0755 "$WORK/taskora-upstream" "$WORK/15-taskora-upstreams.sh"
docker network create "$NET" > /dev/null
for name in api notification board; do
  # Répond « nom méthode URI secret » sur 80 et 8080.
  docker run -d --name "$PREFIX-$name" --network "$NET" --network-alias "$name" --entrypoint sh "$IMAGE" -c "
    printf 'server { listen 80; listen 8080; client_max_body_size 1m; default_type text/plain; location / { return 200 \"$name \$request_method \$request_uri \$http_x_internal_secret\"; } }\n' > /etc/nginx/conf.d/default.conf
    exec nginx -g 'daemon off;'" > /dev/null
done
docker volume create "$PREFIX-v" > /dev/null
docker run -d --name "$PREFIX-web" --network "$NET" -p 127.0.0.1::80 -p 127.0.0.1::8088 \
  -v "$ROOT/frontend/nginx.conf":/etc/nginx/conf.d/default.conf:ro \
  -v "$WORK/taskora-upstream":/usr/local/bin/taskora-upstream:ro \
  -v "$WORK/15-taskora-upstreams.sh":/docker-entrypoint.d/15-taskora-upstreams.sh:ro \
  -v "$PREFIX-v":/etc/nginx/taskora-upstreams "$IMAGE" > /dev/null
port_of() { docker inspect -f "{{(index (index .NetworkSettings.Ports \"$1/tcp\") 0).HostPort}}" "$PREFIX-web" 2> /dev/null || true; }
PUBLIC_PORT="$(port_of 80)"
INTERNAL_PORT="$(port_of 8088)"
if [ -z "$PUBLIC_PORT" ] || [ -z "$INTERNAL_PORT" ]; then
  docker logs "$PREFIX-web" >&2 || true
  fail "web n'a pas démarré (ports non publiés)"
fi
PUBLIC="http://127.0.0.1:$PUBLIC_PORT"
INTERNAL="http://127.0.0.1:$INTERNAL_PORT"

for _ in $(seq 1 60); do
  [ "$(curl -s "$PUBLIC/api/health" || true)" = "api GET /api/health " ] && break
  sleep 0.5
done
[ "$(curl -s "$PUBLIC/api/health" || true)" = "api GET /api/health " ] || {
  docker logs "$PREFIX-web" >&2 || true
  fail "web ne démarre pas ou /api/health ne répond pas api"
}

SECRET=valeur-factice-de-test
NOT_FOUND='{"error":"Ressource introuvable."}'
post() { # base, chemin → corps de la réponse
  curl -s --max-time 10 -X POST -H "X-Internal-Secret: $SECRET" -H 'Content-Type: application/json' --data '{}' "$1$2" || true
}
relayed() { # chemin appelé, amont attendu, URI attendue
  local got
  got="$(post "$INTERNAL" "$1")"
  [ "$got" = "$2 POST $3 $SECRET" ] || fail "POST $1 → « $got », attendu « $2 POST $3 »"
}
refused_404() { # base, méthode, chemin
  local out code type
  out="$(curl -s --path-as-is --max-time 10 -X "$2" -w '\n%{http_code} %{content_type}' "$1$3" || true)"
  code="$(tail -n 1 <<< "$out")"
  type="${code#* }"
  code="${code%% *}"
  [ "$code" = 404 ] && [ "$type" = application/json ] && [ "$(sed '$d' <<< "$out")" = "$NOT_FOUND" ] \
    || fail "$2 $3 → « $out », attendu le 404 JSON de nginx"
}
sized() { # taille du corps en Kio → statut
  head -c "$(($1 * 1024))" /dev/zero | curl -s -o /dev/null -w '%{http_code}' --max-time 10 -X POST --data-binary @- \
    -H 'Content-Type: application/json' "$INTERNAL/internal/notifications" || true
}
set_keys() { docker exec "$PREFIX-web" taskora-upstream set "$@" > /dev/null || fail "set $* refusé"; }
CLAIM=/internal/invitations/claim
N=/internal/notifications

check_refusals() {
  local m p
  for m in GET PUT PATCH DELETE OPTIONS; do refused_404 "$INTERNAL" "$m" "$N"; done
  [ "$(curl -s -o /dev/null -I --max-time 10 -w '%{http_code}' "$INTERNAL$N" || true)" = 404 ] || fail "HEAD $N : 404 attendu"
  for p in "$N/" "$N/1" "${N}X" /internal/notification /internal/Notifications "/internal%2Fnotifications%2Fx" \
    /internal/storage/inspect /internal /api/notifications /; do
    refused_404 "$INTERNAL" POST "$p"
  done
  for m in POST GET; do refused_404 "$PUBLIC" "$m" "$N"; done
}

# ---------------------------------------------------------------- (a) défaut : api
relayed "$N" api "$N"
relayed "$N?x=1" api "$N"
[ "$(sized 9)" = 200 ] || fail "(a) corps de 9 Kio refusé"
[ "$(sized 17)" = 413 ] || fail "(a) corps de 17 Kio : 413 attendu"
echo "(a) OK : POST seul relayé vers api:80, URI fixe, secret transmis, limite de 16 Kio."

# ---------------------------------------------------------------- (b) refus, claim inchangé
check_refusals
relayed "$CLAIM" api "$CLAIM"
echo "(b) OK : autres méthodes et chemins → 404 JSON ; écoute 80 → 404 ; claim inchangé."

# ---------------------------------------------------------------- (c) clés indépendantes
state() { docker inspect -f '{{.Id}} {{.State.StartedAt}} {{.RestartCount}}' "$PREFIX-web"; }
before="$(state)"
set_keys NOTIFICATION_T3_UPSTREAM=notification:8080
relayed "$N" notification "$N"
relayed "$N?x=1" notification "$N"
relayed "$CLAIM" api "$CLAIM"
[ "$(post "$PUBLIC" /api/notifications)" = "api POST /api/notifications $SECRET" ] || fail "(c) T3 a déplacé /api/notifications"
[ "$(sized 17)" = 413 ] || fail "(c) corps de 17 Kio : 413 attendu"
check_refusals
set_keys BOARD_T1_UPSTREAM=board:8080
relayed "$CLAIM" board "$CLAIM"
relayed "$N" notification "$N"
set_keys NOTIFICATION_T3_UPSTREAM=api:80
relayed "$N" api "$N"
relayed "$CLAIM" board "$CLAIM"
set_keys BOARD_T1_UPSTREAM=api:80 NOTIFICATION_T1_UPSTREAM=notification:8080 NOTIFICATION_T2_UPSTREAM=notification:8080
relayed "$N" api "$N"
set_keys NOTIFICATION_T1_UPSTREAM=api:80 NOTIFICATION_T2_UPSTREAM=api:80
echo "(c) OK : NOTIFICATION_T3 n'attire que /internal/notifications ; claim et routes publiques indépendants."

# ---------------------------------------------------------------- (d) commutation sous trafic
codes="$WORK/codes"
: > "$codes"
(
  while [ ! -f "$WORK/stop" ]; do
    curl -s -o /dev/null -w '%{http_code}\n' --max-time 10 -X POST --data '{}' "$INTERNAL$N" >> "$codes" || true
  done
) &
traffic=$!
for _ in 1 2 3 4 5; do
  set_keys NOTIFICATION_T3_UPSTREAM=notification:8080
  sleep 0.3
  set_keys NOTIFICATION_T3_UPSTREAM=api:80
  sleep 0.3
done
touch "$WORK/stop"
wait "$traffic"
total="$(wc -l < "$codes" | tr -d ' ')"
bad="$(grep -cv '^200$' "$codes" || true)"
[ "$total" -gt 0 ] && [ "$bad" = 0 ] || fail "(d) $bad réponse(s) autre(s) que 200 sur $total pendant les commutations"
[ "$(state)" = "$before" ] || fail "(d) web recréé ou redémarré"
for v in NOTIFICATION_T3_UPSTREAM=board:8080 NOTIFICATION_T3_UPSTREAM=notification:9999; do
  if docker exec "$PREFIX-web" taskora-upstream set "$v" > /dev/null 2>&1; then fail "(d) « set $v » accepté"; fi
done
echo "(d) OK : 10 commutations, $total requêtes, toutes en 200 ; web inchangé ; valeurs hors liste refusées."
echo "TOUS LES CAS OK."
