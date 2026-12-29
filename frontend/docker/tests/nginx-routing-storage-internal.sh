#!/usr/bin/env bash
# Routage de l'adresse fixe du port de stockage de board-service (SC-ATTACH-066, écoute interne 8088) :
# Volume neuf en « legacy » (phase 8, lot R3 ; une clé n'a plus qu'une valeur admise) :
#   (a) les trois POST vont à attachment:8080, URI fixe (chaîne de requête retirée), en-tête
#       X-Internal-Secret transmis ; corps à la limite acceptés et gardés en mémoire, un octet de plus → 413
#       (inspect 32 Kio, thumbnail 4 Kio, release 2 Mio) ;
#   (b) autre méthode, chemin voisin, identifiant non numérique → 404 JSON de nginx ; écoute 80 → 404 ;
#       claim vers board et notifications vers notification ;
#   (c) ATTACHMENT_T4 n'attire que ces trois chemins : amonts de test, un hôte par clé
#       (fixtures/tranches.sh) ; en gateway, l'écoute 8088 ne passe pas par la gateway ;
#   (d) commutations répétées (legacy, gateway) sous trafic : aucune réponse autre que 200 d'attachment,
#       conteneur web ni recréé ni redémarré ; « api:80 » et valeurs hors liste refusées.
# Usage : nginx-routing-storage-internal.sh [préfixe des ressources jetables]
# Image légère (nginx:1.29-alpine + nginx.conf et scripts montés en lecture seule, sans build Angular) ;
# amonts factices (attachment, board, notification, identity, gateway) ; réseau, conteneurs et volume jetables (préfixe), supprimés
# à la fin. Aucune pile compose. Prérequis : docker, curl.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
IMAGE="${WEB_BASE_IMAGE:-nginx:1.29-alpine}"
PREFIX="${1:-taskora-routing-storage}-$$"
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
  for name in web attachment board notification identity gateway; do docker rm -f "$PREFIX-$name" > /dev/null 2>&1 || true; done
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
for name in attachment board notification identity gateway; do
  # Répond « nom méthode URI secret » sur 80 et 8080 ; /actuator/health répond UP (« set » vers la gateway).
  docker run -d --name "$PREFIX-$name" --network "$NET" --network-alias "$name" -e NAME="$name" --entrypoint sh "$IMAGE" -c '
    cat > /etc/nginx/conf.d/default.conf <<EOF
server {
  listen 80;
  listen 8080;
  client_max_body_size 5m;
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
INSPECT=/internal/storage/inspect
RELEASE=/internal/storage/release
THUMB=/internal/attachments/42/thumbnail
CLAIM=/internal/invitations/claim
N=/internal/notifications

post() { # base, chemin → corps de la réponse
  curl -s --path-as-is --max-time 10 -X POST -H "X-Internal-Secret: $SECRET" -H 'Content-Type: application/json' --data '{}' "$1$2" || true
}
relayed() { # chemin appelé, amont attendu, URI attendue
  local got
  got="$(post "$INTERNAL" "$1")"
  [ "$got" = "$2 POST $3 $SECRET" ] || fail "POST $1 → « $got », attendu « $2 POST $3 »"
}
all_relayed() { # amont attendu
  local p
  for p in "$INSPECT" "$RELEASE" "$THUMB" /internal/attachments/9223372036854775807/thumbnail; do
    relayed "$p" "$1" "$p"
    relayed "$p?x=1&y=2" "$1" "$p"
  done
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
sized() { # chemin, taille du corps en octets → statut
  head -c "$2" /dev/zero | curl -s -o /dev/null -w '%{http_code}' --max-time 20 -X POST --data-binary @- \
    -H 'Content-Type: application/json' -H 'Expect:' "$INTERNAL$1" || true
}
limit() { # chemin, limite en octets
  [ "$(sized "$1" "$2")" = 200 ] || fail "$1 : corps de $2 octets refusé"
  [ "$(sized "$1" "$(($2 + 1))")" = 413 ] || fail "$1 : corps de $(($2 + 1)) octets, 413 attendu"
}
set_keys() { docker exec "$PREFIX-web" taskora-upstream set "$@" > /dev/null || fail "set $* refusé"; }

check_refusals() {
  local m p
  for p in "$INSPECT" "$RELEASE" "$THUMB"; do
    for m in GET PUT PATCH DELETE OPTIONS; do refused_404 "$INTERNAL" "$m" "$p"; done
    [ "$(curl -s -o /dev/null -I --max-time 10 -w '%{http_code}' "$INTERNAL$p" || true)" = 404 ] || fail "HEAD $p : 404 attendu"
    for m in POST GET; do refused_404 "$PUBLIC" "$m" "$p"; done
  done
  for p in "$INSPECT/" "${INSPECT}X" "$INSPECT/1" "$RELEASE/" "${RELEASE}X" /internal/storage /internal/storage/ \
    /internal/storage/inconnu /internal/Storage/inspect /internal/attachments /internal/attachments/42 \
    /internal/attachments/abc/thumbnail /internal/attachments/-1/thumbnail /internal/attachments/1a/thumbnail \
    /internal/attachments//thumbnailX "$THUMB/" "$THUMB/x" "${THUMB}X" /internal/attachments/1/2/thumbnail \
    /x/internal/attachments/1/thumbnail; do
    refused_404 "$INTERNAL" POST "$p"
  done
}
other_unchanged() {
  relayed "$CLAIM" board "$CLAIM"
  relayed "$N" notification "$N"
  [ "$(sized "$CLAIM" 17000)" = 413 ] || fail "claim : 413 attendu au-dessus de 16 Kio"
  [ "$(sized "$N" 17000)" = 413 ] || fail "notifications : 413 attendu au-dessus de 16 Kio"
}

# ---------------------------------------------------------------- (a) défaut : attachment
all_relayed attachment
limit "$INSPECT" $((32 * 1024))
limit "$THUMB" $((4 * 1024))
limit "$RELEASE" $((2 * 1024 * 1024))
logs="$(docker logs "$PREFIX-web" 2>&1)"
if grep -q 'buffered to a temporary file' <<< "$logs"; then fail "(a) corps écrit dans un fichier temporaire"; fi
if grep -qF "$SECRET" <<< "$logs"; then fail "(a) secret journalisé par web"; fi
echo "(a) OK : POST seul relayé vers attachment:8080, URI fixe, secret transmis, limites 32 Kio, 4 Kio et 2 Mio."

# ---------------------------------------------------------------- (b) refus, claim et notifications
check_refusals
other_unchanged
echo "(b) OK : autres méthodes et chemins → 404 JSON ; écoute 80 → 404 ; claim et notifications à leur service."

# ---------------------------------------------------------------- (c) clé indépendante
state() { docker inspect -f '{{.Id}} {{.State.StartedAt}} {{.RestartCount}}' "$PREFIX-web"; }
before="$(state)"
for r in "$INSPECT ATTACHMENT_T4" "$RELEASE ATTACHMENT_T4" "$THUMB ATTACHMENT_T4" "$CLAIM BOARD_T1" "$N NOTIFICATION_T3"; do
  read -r path key <<< "$r"
  got="$(slice_of "$SLICES_INTERNAL" POST "$path")"
  [ "$got" = "$key" ] || fail "(c) 8088 $path → « $got », attendu « $key »"
done
expect_slice POST /api/uploads ATTACHMENT_T2
expect_slice GET /api/attachments/1/content ATTACHMENT_T1
expect_slice GET /api/attachments/1/preview ATTACHMENT_T3
[ "$(post "$PUBLIC" /api/uploads)" = "attachment POST /api/uploads $SECRET" ] || fail "(c) legacy : /api/uploads"
set_keys API_GATEWAY_UPSTREAM=gateway:8080
all_relayed attachment
other_unchanged
[ "$(post "$PUBLIC" /api/uploads)" = "gateway POST /api/uploads $SECRET" ] || fail "(c) /api/uploads hors de la gateway"
limit "$RELEASE" $((2 * 1024 * 1024))
check_refusals
set_keys API_GATEWAY_UPSTREAM=legacy
echo "(c) OK : ATTACHMENT_T4 n'attire que les trois chemins de stockage ; les autres clés ne les déplacent pas."

# ---------------------------------------------------------------- (d) commutation sous trafic
answers="$WORK/reponses"
: > "$answers"
(
  while [ ! -f "$WORK/stop" ]; do
    for p in "$INSPECT" "$THUMB" "$RELEASE"; do
      echo "$(curl -s -w ' %{http_code}' --max-time 10 -X POST --data '{}' "$INTERNAL$p" || true)" >> "$answers"
    done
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
bad="$(grep -cvE '^attachment POST /internal/[a-z0-9/]+ +200$' "$answers" || true)"
if [ "$total" = 0 ] || [ "$bad" != 0 ]; then
  fail "(d) $bad réponse(s) autre(s) que 200 d'attachment sur $total pendant les commutations"
fi
[ "$(state)" = "$before" ] || fail "(d) web recréé ou redémarré"
for v in ATTACHMENT_T4_UPSTREAM=api:80 ATTACHMENT_T4_UPSTREAM=board:8080 ATTACHMENT_T4_UPSTREAM=attachment:9999; do
  if docker exec "$PREFIX-web" taskora-upstream set "$v" > /dev/null 2>&1; then fail "(d) « set $v » accepté"; fi
done
echo "(d) OK : 10 commutations, $total requêtes, toutes en 200 ; web inchangé ; valeurs hors liste refusées."
echo "TOUS LES CAS OK."
