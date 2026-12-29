#!/usr/bin/env bash
# Routage de l'adresse fixe des notifications de board-service (SC-NOTIF-036, écoute interne 8088) :
# Volume neuf en « legacy » (phase 8, lot R3 ; une clé n'a plus qu'une valeur admise) :
#   (a) POST /internal/notifications va à notification:8080, URI fixe (chaîne de requête retirée), en-tête
#       X-Internal-Secret transmis ; 9 Kio acceptés, 17 Kio → 413 ;
#   (b) autre méthode, chemin voisin → 404 JSON de nginx ; écoute 80 → 404 ; claim vers board ;
#   (c) NOTIFICATION_T3 n'attire que ce chemin, réciproquement pour BOARD_T1 (claim) : amonts de test, un
#       hôte par clé (fixtures/tranches.sh) ; en gateway, l'écoute 8088 ne passe pas par la gateway ;
#   (d) commutations répétées (legacy, gateway) sous trafic : aucune réponse autre que 200 de notification,
#       conteneur web ni recréé ni redémarré ; « api:80 » et valeurs hors liste refusées.
# Usage : nginx-routing-notification-internal.sh [préfixe des ressources jetables]
# Image légère (nginx:1.29-alpine + nginx.conf et scripts montés en lecture seule, sans build Angular) ;
# amonts factices (notification, board, identity, gateway) ; réseau, conteneurs et volume jetables (préfixe), supprimés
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
# shellcheck source=fixtures/tranches.sh
. "$ROOT/frontend/docker/tests/fixtures/tranches.sh"
cleanup() {
  local name
  stop_slices
  for name in web notification board identity gateway; do docker rm -f "$PREFIX-$name" > /dev/null 2>&1 || true; done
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
for name in notification board identity gateway; do
  # Répond « nom méthode URI secret » sur 80 et 8080 ; /actuator/health répond UP (« set » vers la gateway).
  docker run -d --name "$PREFIX-$name" --network "$NET" --network-alias "$name" -e NAME="$name" --entrypoint sh "$IMAGE" -c '
    cat > /etc/nginx/conf.d/default.conf <<EOF
server {
  listen 80;
  listen 8080;
  client_max_body_size 1m;
  default_type text/plain;
  location = /actuator/health { return 200 "{\\"status\\":\\"UP\\"}"; }
  location / { return 200 "$NAME \$request_method \$request_uri \$http_x_internal_secret"; }
}
EOF
    exec nginx -g "daemon off;"' > /dev/null
done
docker volume create "$PREFIX-v" > /dev/null
docker run -d --name "$PREFIX-web" --network "$NET" -p 127.0.0.1::80 -p 127.0.0.1::8088 -e API_GATEWAY_UPSTREAM=legacy \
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
  [ "$(curl -s -o /dev/null -w '%{http_code}' "$PUBLIC/" || true)" = 200 ] && break
  sleep 0.5
done
[ "$(curl -s -o /dev/null -w '%{http_code}' "$PUBLIC/" || true)" = 200 ] || {
  docker logs "$PREFIX-web" >&2 || true
  fail "web ne démarre pas"
}
start_slices
check_slice_variables "$PREFIX-web"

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
    /internal/storage/inconnu /internal /api/notifications /; do
    refused_404 "$INTERNAL" POST "$p"
  done
  for m in POST GET; do refused_404 "$PUBLIC" "$m" "$N"; done
}

# ---------------------------------------------------------------- (a) défaut : notification
relayed "$N" notification "$N"
relayed "$N?x=1" notification "$N"
[ "$(sized 9)" = 200 ] || fail "(a) corps de 9 Kio refusé"
[ "$(sized 17)" = 413 ] || fail "(a) corps de 17 Kio : 413 attendu"
echo "(a) OK : POST seul relayé vers notification:8080, URI fixe, secret transmis, limite de 16 Kio."

# ---------------------------------------------------------------- (b) refus, claim inchangé
check_refusals
relayed "$CLAIM" board "$CLAIM"
echo "(b) OK : autres méthodes et chemins → 404 JSON ; écoute 80 → 404 ; claim vers board."

# ---------------------------------------------------------------- (c) clés indépendantes
state() { docker inspect -f '{{.Id}} {{.State.StartedAt}} {{.RestartCount}}' "$PREFIX-web"; }
before="$(state)"
for r in "$N NOTIFICATION_T3" "$CLAIM BOARD_T1"; do
  read -r path key <<< "$r"
  got="$(slice_of "$SLICES_INTERNAL" POST "$path")"
  [ "$got" = "$key" ] || fail "(c) 8088 $path → « $got », attendu « $key »"
done
expect_slice POST /api/notifications NOTIFICATION_T1
expect_slice POST /api/push NOTIFICATION_T2
set_keys API_GATEWAY_UPSTREAM=gateway:8080
relayed "$N" notification "$N"
relayed "$CLAIM" board "$CLAIM"
[ "$(post "$PUBLIC" /api/notifications)" = "gateway POST /api/notifications $SECRET" ] || fail "(c) /api/notifications hors de la gateway"
check_refusals
set_keys API_GATEWAY_UPSTREAM=legacy
[ "$(post "$PUBLIC" /api/notifications)" = "notification POST /api/notifications $SECRET" ] || fail "(c) legacy : /api/notifications"
echo "(c) OK : NOTIFICATION_T3 n'attire que /internal/notifications ; claim et routes publiques indépendants."

# ---------------------------------------------------------------- (d) commutation sous trafic
answers="$WORK/reponses"
: > "$answers"
(
  while [ ! -f "$WORK/stop" ]; do
    echo "$(curl -s -w ' %{http_code}' --max-time 10 -X POST --data '{}' "$INTERNAL$N" || true)" >> "$answers"
  done
) &
traffic=$!
for _ in 1 2 3 4 5; do
  set_keys API_GATEWAY_UPSTREAM=gateway:8080
  sleep 0.3
  set_keys API_GATEWAY_UPSTREAM=legacy
  sleep 0.3
done
touch "$WORK/stop"
wait "$traffic"
total="$(wc -l < "$answers" | tr -d ' ')"
bad="$(grep -cvE '^notification POST /internal/notifications +200$' "$answers" || true)"
if [ "$total" = 0 ] || [ "$bad" != 0 ]; then
  fail "(d) $bad réponse(s) autre(s) que 200 de notification sur $total pendant les commutations"
fi
[ "$(state)" = "$before" ] || fail "(d) web recréé ou redémarré"
for v in NOTIFICATION_T3_UPSTREAM=api:80 NOTIFICATION_T3_UPSTREAM=board:8080 NOTIFICATION_T3_UPSTREAM=notification:9999; do
  if docker exec "$PREFIX-web" taskora-upstream set "$v" > /dev/null 2>&1; then fail "(d) « set $v » accepté"; fi
done
echo "(d) OK : 10 commutations, $total requêtes, toutes en 200 ; web inchangé ; valeurs hors liste refusées."
echo "TOUS LES CAS OK."
