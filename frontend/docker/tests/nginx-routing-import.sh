#!/usr/bin/env bash
# Routage des emplacements d'import-service (phase 6, T0 ; phase-6-import-cadrage.md §7) et clés
# IMPORT_T1_UPSTREAM / IMPORT_T2_UPSTREAM de taskora-upstream, dans les deux sens :
# Une clé n'a plus qu'une valeur admise (phase 8, lot R3) :
#   (a) « legacy » posé à la création du volume : T1 et T2 vont à import:8080, les voisins reçoivent le 404
#       de nginx (SC-RETRAIT-010) ;
#   (b) chaque variable n'attire QUE ses chemins : amonts de test, un hôte par clé (fixtures/tranches.sh) ;
#   (c) réciproque : board, attachment et notification n'attirent aucun chemin d'import, ni l'inverse ;
#   (d) limite de corps de 21 Mio sur T1, inchangée ; 2 Mio sur les trois chemins de T2, 413 au corps exact
#       au-delà (SC-RETRAIT-012) ;
#   (e) liste fermée : import:8080 seul (« api:80 », valeurs croisées et clés inconnues refusées) ;
#   (f) écoute interne 8088 : aucun chemin d'import relayé, sauf POST /internal/imports/trello vers
#       board:8080 (SC-IMPORT-049, I-ADR-12), POST /internal/imports/files vers attachment:8080 (I-ADR-15)
#       et POST /internal/imports/trello/<chiffres>/abandon vers board:8080 (I-ADR-16) : quels que soient
#       les amonts des clés et le mode (legacy, gateway), URI fixe, autres méthodes et chemins voisins en
#       404, limites de 64, 101 et 4 Mio (413 au-delà), amont arrêté = 502 sans empêcher nginx de démarrer,
#       écoute 80 toujours en 404 ;
#   (g) fichier persistant d'une image antérieure (sans IMPORT_*) : clés ajoutées à import:8080, jamais
#       depuis l'environnement, les autres valeurs conservées.
# Usage : nginx-routing-import.sh [préfixe des ressources jetables]
# Image légère (nginx:1.29-alpine, nginx.conf et scripts montés en lecture seule) ; amonts factices qui
# répondent leur nom ; réseau, conteneurs et volume jetables, supprimés à la fin. Aucune pile compose.
# Prérequis : docker, curl.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
IMAGE="${WEB_BASE_IMAGE:-nginx:1.29-alpine}"
PREFIX="${1:-taskora-routing-import}-$$"
NET="$PREFIX-net"
UPSTREAMS="import board attachment notification identity gateway"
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
  stop_slices
  for name in web $UPSTREAMS; do docker rm -f "$PREFIX-$name" > /dev/null 2>&1 || true; done
  docker volume rm -f "$PREFIX-v" > /dev/null 2>&1 || true
  docker network rm "$NET" > /dev/null 2>&1 || true
  if [ -n "$SCRIPTS" ]; then rm -rf "$SCRIPTS"; fi
}
trap cleanup EXIT

SCRIPTS="$(mktemp -d)"
cp "$ROOT/frontend/docker/taskora-upstream" "$ROOT/frontend/docker/15-taskora-upstreams.sh" "$SCRIPTS/"
chmod 0755 "$SCRIPTS"/*
docker network create "$NET" > /dev/null
for name in $UPSTREAMS; do
  # Répond son nom ; /actuator/health répond UP (requis par « set » vers la gateway).
  docker run -d --name "$PREFIX-$name" --network "$NET" --network-alias "$name" -e NAME="$name" --entrypoint sh "$IMAGE" -c '
    cat > /etc/nginx/conf.d/default.conf <<EOF
server {
  listen 80;
  listen 8080;
  client_max_body_size 200m;
  default_type text/plain;
  location = /actuator/health { return 200 "{\\"status\\":\\"UP\\"}"; }
  location / {
    add_header X-Amont $NAME always;
    add_header X-Uri \$request_uri always;
    return 200 "$NAME";
  }
}
EOF
    exec nginx -g "daemon off;"' > /dev/null
done
docker volume create "$PREFIX-v" > /dev/null

start_web() { # options supplémentaires de docker run
  docker rm -f "$PREFIX-web" > /dev/null 2>&1 || true
  docker run -d --name "$PREFIX-web" --network "$NET" -p 127.0.0.1::80 -p 127.0.0.1::8088 "$@" \
    -v "$ROOT/frontend/nginx.conf":/etc/nginx/conf.d/default.conf:ro \
    -v "$SCRIPTS/taskora-upstream":/usr/local/bin/taskora-upstream:ro \
    -v "$SCRIPTS/15-taskora-upstreams.sh":/docker-entrypoint.d/15-taskora-upstreams.sh:ro \
    -v "$PREFIX-v":/etc/nginx/taskora-upstreams "$IMAGE" > /dev/null
  BASE="http://127.0.0.1:$(port 80)"
  INTERNAL="http://127.0.0.1:$(port 8088)"
  PORT="${BASE##*:}"
  for _ in $(seq 1 60); do
    [ "$(curl -s -o /dev/null -w '%{http_code}' "$BASE/" || true)" = 200 ] && return 0
    sleep 0.5
  done
  docker logs "$PREFIX-web" >&2 || true
  fail "web ne démarre pas"
}
port() {
  docker inspect -f "{{(index (index .NetworkSettings.Ports \"$1/tcp\") 0).HostPort}}" "$PREFIX-web"
}
expect() { # méthode, chemin, amont attendu | « HTTP 404 » (réponse exacte de nginx)
  local out
  if [ "$3" = "HTTP 404" ]; then
    out="$(legacy_answer "$PORT" "$1" "$2" notfound)" || fail "SC-RETRAIT-010 : $1 $2 : $out"
    return 0
  fi
  got="$(curl -s -X "$1" --max-time 10 "$BASE$2" || true)"
  [ "$got" = "$3" ] || fail "$1 $2 → « $got », attendu « $3 »"
}
each() { # tableau (par nom), amont attendu
  local ref="$1[@]"
  for r in "${!ref}"; do expect "${r%% *}" "${r#* }" "$2"; done
}
each_slice() { # tableau (par nom), clé attendue
  local ref="$1[@]" r
  for r in "${!ref}"; do expect_slice "${r%% *}" "${r#* }" "$2"; done
}
set_keys() { docker exec "$PREFIX-web" taskora-upstream set "$@" > /dev/null || fail "set $* refusé"; }
show() { docker exec "$PREFIX-web" taskora-upstream show; }

T1=("POST /api/import/trello" "POST /api/import/trello/check" "GET /api/import/trello")
T2=("GET /api/boards/1/trello-files" "DELETE /api/boards/1/trello-files" "POST /api/boards/1/trello-files/transfer" "POST /api/boards/abc/trello-files/retry")
NEIGHBOURS=("GET /api/import" "GET /api/import/trello/" "GET /api/import/trelloX" "GET /api/import/trello/checkX" "GET /api/import/trello/check/x" "GET /api/boards/1/trello-filesX" "GET /api/boards/1/trello-files/x" "GET /api/boards/1/trello-files/transfer/x" "GET /api/boards/1/2/trello-files")
# « MÉTHODE chemin amont clé »
OTHERS=("GET /api/boards/1 board BOARD_T1" "GET /api/boards/1/lists board BOARD_T2" "GET /api/cards/9/comments board BOARD_T4" "DELETE /api/trash/cards/5 board BOARD_T5" "POST /api/uploads attachment ATTACHMENT_T2" "GET /api/attachments/7/preview attachment ATTACHMENT_T3" "GET /api/notifications notification NOTIFICATION_T1" "GET /api/push notification NOTIFICATION_T2")

start_web -e API_GATEWAY_UPSTREAM=legacy
each T1 import
each T2 import
each NEIGHBOURS "HTTP 404"
echo "(a) OK : legacy, les routes d'import vont à import:8080."

start_slices
check_slice_variables "$PREFIX-web"
each_slice T1 IMPORT_T1
each_slice T2 IMPORT_T2
each_slice NEIGHBOURS "HTTP 404"
echo "(b) OK : chaque variable d'import n'attire que ses chemins."
for r in "${OTHERS[@]}"; do
  read -r method path name key <<< "$r"
  expect "$method" "$path" "$name"
  expect_slice "$method" "$path" "$key"
done
echo "(c) OK : board, attachment, notification et import ne se capturent pas mutuellement."

big_status() { # chemin, taille en Mio
  head -c "$(($2 * 1024 * 1024))" /dev/zero | curl -s -o /dev/null -w '%{http_code}' --max-time 60 -X POST --data-binary @- -H 'Content-Type: application/octet-stream' "$BASE$1" || true
}
for p in /api/import/trello /api/import/trello/check; do
  [ "$(big_status "$p" 22)" = 413 ] || fail "(d) $p : 22 Mio non refusés (413)"
  [ "$(big_status "$p" 21)" = 200 ] || fail "(d) $p : 21 Mio refusés"
done
max=$((2 * 1024 * 1024))
TOO_LARGE='{"error":"Corps de requête trop volumineux."}'
for p in /api/boards/1/trello-files /api/boards/1/trello-files/transfer /api/boards/1/trello-files/retry; do
  got="$(head -c "$max" /dev/zero | curl -s -o /dev/null -w '%{http_code}' --max-time 60 -X POST --data-binary @- \
    -H 'Content-Type: application/octet-stream' "$BASE$p" || true)"
  [ "$got" = 200 ] || fail "SC-RETRAIT-012 $p : 2 Mio → $got, attendu 200"
  got="$(head -c "$((max + 1))" /dev/zero | curl -s -w '\n%{http_code} %{content_type}' --max-time 60 -X POST --data-binary @- \
    -H 'Content-Type: application/octet-stream' "$BASE$p" || true)"
  [ "$got" = "$TOO_LARGE"$'\n''413 application/json' ] || fail "SC-RETRAIT-012 $p : 2 Mio + 1 → « $got »"
done
echo "(d) OK : 413 au-delà de 21 Mio sur T1 et de 2 Mio sur T2."

refused() {
  before="$(show)"
  if docker exec "$PREFIX-web" taskora-upstream set "$@" > /dev/null 2>&1; then fail "(e) « set $* » accepté"; fi
  [ "$(show)" = "$before" ] || fail "(e) « set $* » refusé mais fichier modifié"
}
refused IMPORT_T1_UPSTREAM=import:8080
refused IMPORT_T2_UPSTREAM=import:8080
refused BOARD_T1_UPSTREAM=board:8080
refused API_GATEWAY_UPSTREAM=import:8080
echo "(e) OK : clés supprimées et valeur hors liste refusées."

for p in /api/import/trello /api/boards/1/trello-files/transfer; do
  got="$(curl -s -o /dev/null -w '%{http_code}' -X POST --max-time 10 "$INTERNAL$p" || true)"
  [ "$got" = 404 ] || fail "(f) 8088 $p → $got, attendu 404"
done
status() { # méthode, URL
  curl -s -o /dev/null -w '%{http_code}' -X "$1" --max-time 10 "$2" || true
}
# Les trois relais : chemin, amont attendu.
RELAYS=("/internal/imports/trello board" "/internal/imports/files attachment" "/internal/imports/trello/7/abandon board")
relayed() { # libellé de l'état des clés
  local r path want
  for r in "${RELAYS[@]}"; do
    path="${r%% *}" want="${r#* }"
    got="$(curl -s -X POST --max-time 10 -d '{}' "$INTERNAL$path" || true)"
    [ "$got" = "$want" ] || fail "(f) $1 : POST 8088 $path → « $got », attendu « $want »"
  done
}
relayed "legacy"
set_keys API_GATEWAY_UPSTREAM=gateway:8080
relayed "gateway:8080"
set_keys API_GATEWAY_UPSTREAM=legacy
# Amonts de test : les routes et les familles board et attachment visent « tranche » ; les trois relais (constants)
# vont quand même à board et attachment.
for r in "${RELAYS[@]}"; do
  path="${r%% *}" want="${r#* }"
  got="$(curl -s -X POST --max-time 10 -d '{}' "$SLICES_INTERNAL$path" || true)"
  [ "$got" = "$want" ] || fail "(f) amonts par tranche : POST 8088 $path → « $got », attendu « $want »"
done
for r in "${RELAYS[@]}"; do
  path="${r%% *}"
  uri="$(curl -s -D - -o /dev/null -X POST --max-time 10 "$INTERNAL$path?x=1" | tr -d '\r' | sed -n 's/^X-Uri: //p')"
  [ "$uri" = "$path" ] || fail "(f) URI reçue par l'amont « $uri », attendu « $path » (URI fixe)"
  for m in GET PUT PATCH DELETE; do
    got="$(status "$m" "$INTERNAL$path")"
    [ "$got" = 404 ] || fail "(f) $m 8088 $path → $got, attendu 404"
  done
done
for p in /internal/imports/trello/ /internal/imports/trelloX /internal/imports /api/import/trello/check \
  /internal/imports/files/ /internal/imports/files/1 /internal/imports/filesX /internal/imports/trello/1 \
  /internal/imports/trello/abandon /internal/imports/trello//abandon /internal/imports/trello/abc/abandon \
  /internal/imports/trello/-1/abandon /internal/imports/trello/1/abandon/ /internal/imports/trello/1/abandonX \
  /internal/imports/trello/1/2/abandon; do
  got="$(status POST "$INTERNAL$p")"
  [ "$got" = 404 ] || fail "(f) POST 8088 $p → $got, attendu 404"
done
for r in "${RELAYS[@]}"; do
  got="$(status POST "$BASE${r%% *}")"
  [ "$got" = 404 ] || fail "(f) écoute 80 ${r%% *} → $got, attendu 404"
done
sized() { # taille en octets, chemin
  head -c "$1" /dev/zero | curl -s -o /dev/null -w '%{http_code}' --max-time 120 -X POST --data-binary @- \
    -H 'Content-Type: application/octet-stream' "$INTERNAL$2" || true
}
for limit in "64 /internal/imports/trello" "101 /internal/imports/files" "4 /internal/imports/trello/7/abandon"; do
  max=$((${limit%% *} * 1024 * 1024)) path="${limit#* }"
  got="$(sized "$max" "$path")"
  [ "$got" = 200 ] || fail "(f) $path : ${limit%% *} Mio → $got, attendu 200"
  got="$(sized $((max + 1)) "$path")"
  [ "$got" = 413 ] || fail "(f) $path : ${limit%% *} Mio + 1 octet → $got, attendu 413"
done
# attachment arrêté : même règle que board.
docker rm -f "$PREFIX-attachment" > /dev/null
start_web
got="$(status POST "$INTERNAL/internal/imports/files")"
[ "$got" = 502 ] || fail "(f) attachment arrêté → $got, attendu 502"
# board arrêté : nginx (re)démarre quand même, l'appel donne 502.
docker rm -f "$PREFIX-board" > /dev/null
start_web
got="$(status POST "$INTERNAL/internal/imports/trello")"
[ "$got" = 502 ] || fail "(f) board arrêté → $got, attendu 502"
got="$(status POST "$INTERNAL/internal/imports/trello/7/abandon")"
[ "$got" = 502 ] || fail "(f) abandon, board arrêté → $got, attendu 502"
echo "(f) OK : écoute 8088, trois relais d'import en POST seul (files, abandon, trello ; SC-IMPORT-049)."

# (g) fichier d'une image antérieure (19 clés ; adresses d'import à api:80) : repris, adresses abandonnées.
docker exec "$PREFIX-web" sh -c 'f=/etc/nginx/taskora-upstreams/upstreams.conf; {
  head -n 2 "$f"
  for p in identity:identity:8080 identity_write_freeze board_t1:board:8080 board_t2:board:8080 board_t3:board:8080 \
    board_t4:board:8080 board_t5:board:8080 attachment_t1:attachment:8080 attachment_t2:attachment:8080 \
    attachment_t3:attachment:8080 attachment_t4:attachment:8080 trash_purge_owner \
    notification_t1:notification:8080 notification_t2:notification:8080 notification_t3:notification:8080 \
    import_t1:api:80 import_t2:api:80 upstream_api_gateway gateway_login_limit; do
    case "$p" in
      identity_write_freeze) echo "map \"\" \$identity_write_freeze { default \"off\"; }" ;;
      *:*) echo "map \"\" \$upstream_${p%%:*} { default \"${p#*:}\"; }" ;;
      *) grep -F "\$$p " "$f" ;;
    esac
  done
} > "$f.old" && mv -f "$f.old" "$f"'
start_web -e IMPORT_T1_UPSTREAM=api:80
shown="$(show)"
[ "$(tr '\n' ' ' <<< "$shown")" = "TRASH_PURGE_OWNER=board API_GATEWAY_UPSTREAM=legacy GATEWAY_LOGIN_LIMIT=off " ] \
  || fail "(g) après reprise : « $shown »"
logs="$(docker logs "$PREFIX-web" 2>&1)"
grep -q "MIGRÉ.*IMPORT_T1_UPSTREAM" <<< "$logs" || fail "(g) WARN de migration absent ou sans les clés supprimées"
if grep -q "IMPORT_T1_UPSTREAM=api:80 (environnement)" <<< "$logs"; then fail "(g) ancienne variable lue"; fi
each T1 import
echo "(g) OK : fichier antérieur repris à trois clés, adresses d'import fixes, environnement ignoré."
echo "TOUS LES CAS OK."
