#!/usr/bin/env bash
# Routage des emplacements d'import-service (phase 6, T0 ; phase-6-import-cadrage.md §7) et clés
# IMPORT_T1_UPSTREAM / IMPORT_T2_UPSTREAM de taskora-upstream, dans les deux sens :
#   (a) volume neuf, aucune clé commutée : toutes les routes vont à api:80 (comportement inchangé) ;
#   (b) chaque clé commutée n'attire QUE ses chemins (voisins sur api), puis revient à api:80 ;
#   (c) réciproque : board, attachment et notification commutés n'attirent aucun chemin d'import, et
#       l'import commuté n'attire aucun des leurs ;
#   (d) limite de corps de 21 Mio sur T1 seulement ;
#   (e) liste fermée : api:80 | import:8080 (valeurs croisées et clés inconnues refusées) ;
#   (f) écoute interne 8088 : aucun chemin d'import relayé, sauf POST /internal/imports/trello vers
#       board:8080 (SC-IMPORT-049, I-ADR-12), POST /internal/imports/files vers attachment:8080 (I-ADR-15)
#       et POST /internal/imports/trello/<chiffres>/abandon vers board:8080 (I-ADR-16) : quel que soit
#       l'état des clés, URI fixe, autres méthodes et chemins voisins en 404, limites de 64, 101 et 4 Mio
#       (413 au-delà), amont arrêté = 502 sans empêcher nginx de démarrer, écoute 80 toujours en 404 ;
#   (g) fichier persistant d'une image antérieure (15 clés) : IMPORT_T1/T2 ajoutées à api:80, jamais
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
UPSTREAMS="api import board attachment notification"
SCRIPTS=
fail() {
  echo "ÉCHEC : $*" >&2
  exit 1
}
cleanup() {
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
  docker run -d --name "$PREFIX-$name" --network "$NET" --network-alias "$name" --entrypoint sh "$IMAGE" -c "
    printf 'server { listen 80; listen 8080; client_max_body_size 200m; default_type text/plain; location / { add_header X-Uri \$request_uri always; return 200 \"$name\"; } }\n' > /etc/nginx/conf.d/default.conf
    exec nginx -g 'daemon off;'" > /dev/null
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
  for _ in $(seq 1 60); do
    [ "$(curl -s "$BASE/api/health" || true)" = api ] && return 0
    sleep 0.5
  done
  docker logs "$PREFIX-web" >&2 || true
  fail "web ne démarre pas ou /api/health ne répond pas api"
}
port() {
  docker inspect -f "{{(index (index .NetworkSettings.Ports \"$1/tcp\") 0).HostPort}}" "$PREFIX-web"
}
expect() { # méthode, chemin, amont attendu
  got="$(curl -s -X "$1" --max-time 10 "$BASE$2" || true)"
  [ "$got" = "$3" ] || fail "$1 $2 → « $got », attendu « $3 »"
}
each() { # tableau (par nom), amont attendu
  local ref="$1[@]"
  for r in "${!ref}"; do expect "${r%% *}" "${r#* }" "$2"; done
}
set_keys() { docker exec "$PREFIX-web" taskora-upstream set "$@" > /dev/null || fail "set $* refusé"; }
show() { docker exec "$PREFIX-web" taskora-upstream show; }

T1=("POST /api/import/trello" "POST /api/import/trello/check" "GET /api/import/trello")
T2=("GET /api/boards/1/trello-files" "DELETE /api/boards/1/trello-files" "POST /api/boards/1/trello-files/transfer" "POST /api/boards/abc/trello-files/retry")
NEIGHBOURS=("GET /api/import" "GET /api/import/trello/" "GET /api/import/trelloX" "GET /api/import/trello/checkX" "GET /api/import/trello/check/x" "GET /api/boards/1/trello-filesX" "GET /api/boards/1/trello-files/x" "GET /api/boards/1/trello-files/transfer/x" "GET /api/boards/1/2/trello-files")
OTHERS=("GET /api/boards/1" "GET /api/boards/1/lists" "GET /api/cards/9/comments" "DELETE /api/trash/cards/5" "POST /api/uploads" "GET /api/attachments/7/preview" "GET /api/notifications" "GET /api/push")

start_web
each T1 api
each T2 api
each NEIGHBOURS api
echo "(a) OK : volume neuf, toutes les routes d'import vont à api:80."

set_keys IMPORT_T1_UPSTREAM=import:8080
each T1 import
each T2 api
each NEIGHBOURS api
each OTHERS api
set_keys IMPORT_T1_UPSTREAM=api:80
each T1 api
set_keys IMPORT_T2_UPSTREAM=import:8080
each T2 import
each T1 api
each NEIGHBOURS api
each OTHERS api
set_keys IMPORT_T2_UPSTREAM=api:80
each T2 api
echo "(b) OK : chaque clé n'attire que ses chemins, puis revient à api:80."

set_keys BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 BOARD_T3_UPSTREAM=board:8080 \
  BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board \
  ATTACHMENT_T2_UPSTREAM=attachment:8080 ATTACHMENT_T3_UPSTREAM=attachment:8080 \
  NOTIFICATION_T1_UPSTREAM=notification:8080 NOTIFICATION_T2_UPSTREAM=notification:8080
each T1 api
each T2 api
set_keys IMPORT_T1_UPSTREAM=import:8080 IMPORT_T2_UPSTREAM=import:8080
each T1 import
each T2 import
expect GET /api/boards/1 board
expect GET /api/cards/9/comments board
expect POST /api/uploads attachment
expect GET /api/attachments/7/preview attachment
expect GET /api/notifications notification
expect GET /api/push notification
echo "(c) OK : board, attachment, notification et import ne se capturent pas mutuellement."

big_status() { # chemin, taille en Mio
  head -c "$(($2 * 1024 * 1024))" /dev/zero | curl -s -o /dev/null -w '%{http_code}' --max-time 60 -X POST --data-binary @- -H 'Content-Type: application/octet-stream' "$BASE$1" || true
}
for p in /api/import/trello /api/import/trello/check; do
  [ "$(big_status "$p" 22)" = 413 ] || fail "(d) $p : 22 Mio non refusés (413)"
  [ "$(big_status "$p" 20)" = 200 ] || fail "(d) $p : 20 Mio refusés"
done
[ "$(big_status /api/boards/1/trello-files/transfer 22)" = 200 ] || fail "(d) T2 : limite du serveur modifiée"
echo "(d) OK : 413 au-delà de 21 Mio sur T1 seulement."

refused() {
  before="$(show)"
  if docker exec "$PREFIX-web" taskora-upstream set "$@" > /dev/null 2>&1; then fail "(e) « set $* » accepté"; fi
  [ "$(show)" = "$before" ] || fail "(e) « set $* » refusé mais fichier modifié"
}
set_keys IMPORT_T1_UPSTREAM=api:80 IMPORT_T2_UPSTREAM=api:80
refused IMPORT_T1_UPSTREAM=board:8080
refused IMPORT_T1_UPSTREAM=import:9999
refused IMPORT_T2_UPSTREAM=attachment:8080
refused IMPORT_T3_UPSTREAM=api:80
refused BOARD_T1_UPSTREAM=import:8080
refused NOTIFICATION_T1_UPSTREAM=import:8080
echo "(e) OK : liste fermée."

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
relayed "clés BOARD_* et IMPORT_* sur les services"
set_keys IMPORT_T1_UPSTREAM=api:80 IMPORT_T2_UPSTREAM=api:80 BOARD_T1_UPSTREAM=api:80 BOARD_T2_UPSTREAM=api:80 \
  BOARD_T3_UPSTREAM=api:80 BOARD_T4_UPSTREAM=api:80 BOARD_T5_UPSTREAM=api:80 TRASH_PURGE_OWNER=api
relayed "toutes les clés à api:80"
set_keys BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 BOARD_T3_UPSTREAM=board:8080 \
  BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board
relayed "clés BOARD_* sur board, IMPORT_* à api:80"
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

# (g) fichier d'une image antérieure : retrait des deux lignes d'import, une valeur commutée conservée.
set_keys ATTACHMENT_T2_UPSTREAM=api:80
docker exec "$PREFIX-web" sh -c 'f=/etc/nginx/taskora-upstreams/upstreams.conf; grep -v upstream_import_ "$f" > "$f.old" && mv -f "$f.old" "$f"'
start_web -e IMPORT_T1_UPSTREAM=import:8080
shown="$(show)"
for want in IMPORT_T1_UPSTREAM=api:80 IMPORT_T2_UPSTREAM=api:80 ATTACHMENT_T3_UPSTREAM=attachment:8080 BOARD_T1_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board; do
  grep -qx "$want" <<< "$shown" || fail "(g) « $want » absent après migration"
done
logs="$(docker logs "$PREFIX-web" 2>&1)"
grep -q "MIGRÉ" <<< "$logs" || fail "(g) WARN de migration absent"
grep -q "IMPORT_T1_UPSTREAM=import:8080 (environnement) IGNORÉ" <<< "$logs" || fail "(g) environnement non signalé comme ignoré"
each T1 api
echo "(g) OK : fichier à 15 clés migré, IMPORT_T1/T2 = api:80, environnement ignoré."
echo "TOUS LES CAS OK."
