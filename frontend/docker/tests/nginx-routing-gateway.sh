#!/usr/bin/env bash
# Commutation de nginx vers la gateway (G1 ; phase-7-gateway-workorder-g1.md §4.2, G-ADR-10) :
#   SC-GW-014  les 15 emplacements relayés de /api/, en « legacy », puis « gateway:8080 », puis « legacy » ;
#              /uploads/, statique, /internal/ et écoute 8088 inchangés ; gel d'identité ; limites de corps ;
#              URI brute et en-têtes ; POST chunked invalide jamais relayé ; /index.php jamais relayé ;
#   SC-GW-015  clés API_GATEWAY_UPSTREAM et GATEWAY_LOGIN_LIMIT : liste fermée, contrôle de santé avant un
#              passage à gateway:8080 (la migration est dans taskora-upstream-migration.sh) ;
#   SC-GW-015  « nginx -t » en échec pendant « set » : ancien fichier restauré, aucun rechargement ;
#   SC-GW-020  gateway arrêtée, supprimée ou bloquée : sans repli, le reste servi, web redémarre,
#              retour en < 5 s ; conteneur arrêté comme supprimé, en 10 s au plus (temps mesuré et
#              affiché) : 502 ou 504 de nginx aussitôt (adresse en cache, P-G1-7), puis 502 après
#              expiration du cache DNS de nginx et après redémarrage de web ;
#   SC-GW-014/020  au retour de « set », aucune nouvelle connexion servie par l'ancienne configuration ;
#              requête longue en cours : « set » réussit en 10 s au plus, elle aboutit entière ;
#   SC-GW-014  « nginx -t » sans aucun « [warn] ».
# Usage : nginx-routing-gateway.sh [préfixe des ressources jetables]
# Image légère (nginx:1.29-alpine, nginx.conf et scripts montés en lecture seule) ; amonts factices qui
# répondent leur nom ; réseau, conteneurs et volume jetables, supprimés à la fin. Aucune pile compose.
# Prérequis : docker, curl.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
IMAGE="${WEB_BASE_IMAGE:-nginx:1.29-alpine}"
PREFIX="${1:-taskora-routing-gateway}-$$"
NET="$PREFIX-net"
SERVICES="api identity board attachment notification import"
SCRIPTS=
fail() {
  echo "ÉCHEC : $*" >&2
  exit 1
}
# Les cas qui utilisent « red » notent leurs échecs et vont tous au bout : la CI les montre ensemble.
RED=0
red() {
  echo "ÉCHEC : $*" >&2
  RED=$((RED + 1))
}
cleanup() {
  for name in web gateway $SERVICES; do docker rm -f "$PREFIX-$name" > /dev/null 2>&1 || true; done
  docker volume rm -f "$PREFIX-v" > /dev/null 2>&1 || true
  docker network rm "$NET" > /dev/null 2>&1 || true
  if [ -n "$SCRIPTS" ]; then rm -rf "$SCRIPTS"; fi
}
trap cleanup EXIT

SCRIPTS="$(mktemp -d)"
cp "$ROOT/frontend/docker/taskora-upstream" "$ROOT/frontend/docker/15-taskora-upstreams.sh" "$SCRIPTS/"
chmod 0755 "$SCRIPTS"/*
docker network create "$NET" > /dev/null

# Amont factice : répond son nom, renvoie ce qu'il a reçu, journalise « méthode URI ».
HEALTH_UP='{"status":"UP"}'
fake() { # nom, code de /actuator/health, corps de /actuator/health
  docker rm -f "$PREFIX-$1" > /dev/null 2>&1 || true
  docker run -d --name "$PREFIX-$1" --network "$NET" --network-alias "$1" -e NAME="$1" -e CODE="${2:-200}" \
    -e HEALTH="${3:-$HEALTH_UP}" --entrypoint sh "$IMAGE" -c '
    cat > /etc/nginx/conf.d/default.conf <<EOF
log_format seen "\$request_method \$request_uri";
server {
  listen 80;
  listen 8080;
  client_max_body_size 200m;
  default_type text/plain;
  access_log /dev/stdout seen;
  location = /actuator/health { return $CODE '\''$HEALTH'\''; }
  location = /api/lent {
    alias /tmp/lent;
    default_type application/octet-stream;
    limit_rate 200k;
    add_header X-Amont $NAME always;
  }
  location / {
    add_header X-Uri \$request_uri always;
    add_header X-Seen-Host \$http_host always;
    add_header X-Seen-Real-IP \$http_x_real_ip always;
    add_header X-Seen-Forwarded-For \$http_x_forwarded_for always;
    add_header X-Seen-Proto \$http_x_forwarded_proto always;
    return 200 "$NAME";
  }
}
EOF
    head -c 4194304 /dev/zero > /tmp/lent
    exec nginx -g "daemon off;"' > /dev/null
}
for name in $SERVICES gateway; do fake "$name"; done
docker volume create "$PREFIX-v" > /dev/null

port() {
  docker inspect -f "{{(index (index .NetworkSettings.Ports \"$1/tcp\") 0).HostPort}}" "$PREFIX-web"
}
start_web() {
  docker rm -f "$PREFIX-web" > /dev/null 2>&1 || true
  docker run -d --name "$PREFIX-web" --network "$NET" -p 127.0.0.1::80 -p 127.0.0.1::8088 \
    -v "$ROOT/frontend/nginx.conf":/etc/nginx/conf.d/default.conf:ro \
    -v "$SCRIPTS/taskora-upstream":/usr/local/bin/taskora-upstream:ro \
    -v "$SCRIPTS/15-taskora-upstreams.sh":/docker-entrypoint.d/15-taskora-upstreams.sh:ro \
    -v "$PREFIX-v":/etc/nginx/taskora-upstreams "$IMAGE" > /dev/null
  PORT="$(port 80)"
  BASE="http://127.0.0.1:$PORT"
  INTERNAL="http://127.0.0.1:$(port 8088)"
  # « / » est servi par nginx lui-même : ne dépend d'aucun amont.
  for _ in $(seq 1 60); do
    [ "$(curl -s -o /dev/null -w '%{http_code}' "$BASE/" || true)" = 200 ] && return 0
    sleep 0.5
  done
  docker logs "$PREFIX-web" >&2 || true
  fail "web ne démarre pas"
}
await_health() { # amont attendu pour GET /api/health
  for _ in $(seq 1 60); do
    [ "$(curl -s --max-time 10 "$BASE/api/health" || true)" = "$1" ] && return 0
    sleep 0.5
  done
  fail "GET /api/health ne répond pas « $1 »"
}
expect() { # libellé, méthode, chemin, amont attendu
  got="$(curl -s -g --path-as-is -X "$2" --max-time 10 "$BASE$3" || true)"
  [ "$got" = "$4" ] || fail "$1 : $2 $3 → « $got », attendu « $4 »"
}
status() { # méthode, URL
  curl -s -g --path-as-is -o /dev/null -w '%{http_code}' -X "$1" --max-time 30 "$2" || true
}
expect_status() { # libellé, méthode, URL, code
  got="$(status "$2" "$3")"
  [ "$got" = "$4" ] || fail "$1 : $2 $3 → $got, attendu $4"
}
set_keys() { docker exec "$PREFIX-web" taskora-upstream set "$@" > /dev/null || fail "set $* refusé"; }
show() { docker exec "$PREFIX-web" taskora-upstream show; }
upstreams_file() { docker exec "$PREFIX-web" cat /etc/nginx/taskora-upstreams/upstreams.conf; }
workers() {
  docker exec "$PREFIX-web" sh -c 'for p in /proc/[0-9]*; do [ "$(tr "\0" " " < $p/cmdline 2>/dev/null)" = "nginx: worker process " ] && echo ${p#/proc/}; done | sort | tr "\n" " "'
}

# Les 15 emplacements relayés : « MÉTHODE chemin amont-de-la-tranche » (clés commutées).
ROUTES=(
  "POST /api/auth/login identity"
  "GET /api/me identity"
  "GET /api/boards board"
  "GET /api/boards/1/lists board"
  "GET /api/boards/1/labels board"
  "GET /api/cards/1/comments board"
  "DELETE /api/trash/cards/1 board"
  "GET /api/attachments/1/content attachment"
  "POST /api/uploads attachment"
  "GET /api/attachments/1/preview attachment"
  "GET /api/notifications notification"
  "GET /api/push notification"
  "POST /api/import/trello import"
  "GET /api/boards/1/trello-files import"
  "GET /api/health api"
)
# Voisins et compléments, tous sur l'amont par défaut en « legacy ».
DEFAULTS=(
  "POST /api/attachments/1/content api"
  "GET /api/notificationsX api"
  "GET /api/boards/1/trello-files/x api"
  "GET /api/import/trello/ api"
  "GET /api/inconnu api"
)

routes_to() { # libellé, « tranches » | amont unique
  local entry method path slice
  for entry in "${ROUTES[@]}" "${DEFAULTS[@]}"; do
    read -r method path slice <<< "$entry"
    [ "$2" = tranches ] || slice="$2"
    expect "$1" "$method" "$path" "$slice"
  done
}

unchanged_outside_api() { # libellé
  expect "$1 /uploads/" GET /uploads/a.png attachment
  [ "$(curl -s --max-time 10 "$BASE/" || true)" = "$HOME_PAGE" ] || fail "$1 : page d'accueil changée"
  expect_status "$1 /internal/" POST "$BASE/internal/invitations/claim" 404
  expect_status "$1 /internal/" GET "$BASE/internal/jwks.json" 404
  local entry path want got
  for entry in "/internal/invitations/claim board" "/internal/notifications notification" \
    "/internal/imports/trello board" "/internal/storage/inspect attachment" \
    "/internal/storage/release attachment" "/internal/attachments/7/thumbnail attachment"; do
    read -r path want <<< "$entry"
    got="$(curl -s -X POST -d '{}' --max-time 10 "$INTERNAL$path" || true)"
    [ "$got" = "$want" ] || fail "$1 : 8088 $path → « $got », attendu « $want »"
  done
  expect_status "$1 8088" GET "$INTERNAL/internal/invitations/claim" 404
  expect_status "$1 8088" POST "$INTERNAL/api/boards" 404
}

freeze() { # libellé, amont de GET /api/me
  set_keys IDENTITY_WRITE_FREEZE=on
  expect_status "$1 gel" POST "$BASE/api/auth/register" 503
  expect_status "$1 gel" PATCH "$BASE/api/me" 503
  body="$(curl -s -X PATCH --max-time 10 "$BASE/api/me" || true)"
  [[ "$body" == *'"error":"Maintenance en cours'* ]] || fail "$1 : corps du gel « $body »"
  expect "$1 gel" GET /api/me "$2"
  set_keys IDENTITY_WRITE_FREEZE=off
}

sized() { # méthode, chemin, taille en octets
  head -c "$3" /dev/zero | curl -s -o /dev/null -w '%{http_code}' --max-time 120 -X "$1" --data-binary @- \
    -H 'Content-Type: application/octet-stream' "$BASE$2" || true
}
limit() { # libellé, méthode, chemin, limite en octets
  got="$(sized "$2" "$3" "$4")"
  [ "$got" = 200 ] || fail "$1 : $2 $3, $4 octets → $got, attendu 200"
  got="$(sized "$2" "$3" "$(($4 + 1))")"
  [ "$got" = 413 ] || fail "$1 : $2 $3, $4 + 1 octets → $got, attendu 413"
}
limits() { # libellé
  limit "$1" POST /api/auth/login $((64 * 1024))
  limit "$1" PATCH /api/me $((64 * 1024))
  body="$(head -c 70000 /dev/zero | curl -s --max-time 30 -X POST --data-binary @- "$BASE/api/auth/login" || true)"
  [ "$body" = '{"error":"Corps de requête trop volumineux."}' ] || fail "$1 : corps du 413 d'identité « $body »"
  limit "$1" POST /api/import/trello $((21 * 1024 * 1024))
  limit "$1" POST /api/uploads $((105 * 1024 * 1024))
}

raw_uri_and_headers() { # libellé
  local uri head
  for uri in '/api/boards/a%2Fb[1]?q[]=%2F&n=a+b%20c' '/api/cards/[1]/comments?x=%5B' '/api/inconnu//x?y=1&y=2'; do
    head="$(curl -s -g --path-as-is -D - -o /dev/null --max-time 10 "$BASE$uri" | tr -d '\r')"
    [ "$(sed -n 's/^X-Uri: //p' <<< "$head")" = "$uri" ] || fail "$1 : URI « $uri » arrivée modifiée"
  done
  head="$(curl -s -D - -o /dev/null --max-time 10 -H 'X-Real-IP: 198.51.100.66' -H 'X-Forwarded-For: 198.51.100.66' \
    -H 'X-Forwarded-Proto: https' "$BASE/api/boards" | tr -d '\r')"
  [ "$(sed -n 's/^X-Seen-Host: //p' <<< "$head")" = 127.0.0.1 ] || fail "$1 : Host changé"
  real="$(sed -n 's/^X-Seen-Real-IP: //p' <<< "$head")"
  if [ -z "$real" ] || [ "$real" = 198.51.100.66 ]; then fail "$1 : X-Real-IP du client non réécrit (« $real »)"; fi
  [ "$(sed -n 's/^X-Seen-Forwarded-For: //p' <<< "$head")" = "198.51.100.66, $real" ] || fail "$1 : X-Forwarded-For changé"
  [ "$(sed -n 's/^X-Seen-Proto: //p' <<< "$head")" = http ] || fail "$1 : X-Forwarded-Proto changé"
}

# Aucun amont n'a journalisé le motif (une requête témoin prouve d'abord que le journal est à jour).
never_received() { # libellé, motif, amont témoin
  local name logs
  curl -s -o /dev/null --max-time 10 "$BASE/api/health?temoin=$RANDOM$RANDOM" || true
  sleep 1
  logs="$(docker logs "$PREFIX-$3" 2>&1)"
  grep -q "temoin=" <<< "$logs" || fail "$1 : requête témoin absente du journal de $3"
  for name in $SERVICES gateway; do
    logs="$(docker logs "$PREFIX-$name" 2>&1 || true)"
    if grep -qF -- "$2" <<< "$logs"; then fail "$1 : « $2 » reçu par $name"; fi
  done
}

# SC-GW-016 à travers nginx : taille de bloc invalide ; nginx répond 400 et n'envoie rien à l'amont.
chunked_refused() { # libellé, amont témoin
  local path chunks line n=0
  for path in /api/boards /api/cards/1/archive /api/auth/login; do
    for chunks in 'zz\r\nhello\r\n0\r\n\r\n' '5\r\nhello\r\nzz\r\nx\r\n0\r\n\r\n'; do
      n=$((n + 1))
      exec 3<> "/dev/tcp/127.0.0.1/$PORT"
      # shellcheck disable=SC2059 # « chunks » est un format : ses « \r\n » doivent être interprétés
      {
        printf 'POST %s?bloc=invalide-%s HTTP/1.1\r\nHost: taskora.test\r\nContent-Type: application/json\r\n' "$path" "$n"
        printf 'Transfer-Encoding: chunked\r\nConnection: close\r\n\r\n'
        printf "$chunks"
      } >&3
      line=
      IFS= read -r -t 10 line <&3 || true
      exec 3>&-
      echo "SC-GW-016 $1 : POST chunked invalide $path → ${line%$'\r'}"
      [[ "$line" == "HTTP/1.1 400"* ]] || fail "SC-GW-016 $1 : $path, statut « $line », attendu 400"
    done
  done
  never_received "SC-GW-016 $1" "bloc=invalide-" "$2"
}

index_php_never_relayed() { # libellé, amont témoin
  local m p got
  for p in /index.php /index.php/api/auth/login /index.php/api/boards /api/../index.php/api/auth/login; do
    for m in GET POST; do
      got="$(curl -s --path-as-is -X "$m" --max-time 10 "$BASE$p" || true)"
      case " $SERVICES gateway " in
        *" $got "*) fail "$1 : $m $p relayé vers « $got »" ;;
      esac
    done
  done
  never_received "$1" "index.php" "$2"
}

switched_checks() { # libellé, amont témoin, amont de GET /api/me
  unchanged_outside_api "$1"
  freeze "$1" "$3"
  limits "$1"
  raw_uri_and_headers "$1"
  chunked_refused "$1" "$2"
  index_php_never_relayed "SC-GW-014 $1" "$2"
}

start_web
await_health api
HOME_PAGE="$(curl -s --max-time 10 "$BASE/")"

# ---------------------------------------------------------------- SC-GW-014 / 015 : état initial
shown="$(show)"
grep -qx "API_GATEWAY_UPSTREAM=legacy" <<< "$shown" || fail "SC-GW-015 : volume neuf, API_GATEWAY_UPSTREAM=legacy absent"
grep -qx "GATEWAY_LOGIN_LIMIT=off" <<< "$shown" || fail "SC-GW-015 : volume neuf, GATEWAY_LOGIN_LIMIT=off absent"
routes_to "SC-GW-014 volume neuf" api
echo "SC-GW-014 OK : volume neuf, toutes les routes /api/ vont à api:80."

set_keys IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 \
  BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board \
  ATTACHMENT_T1_UPSTREAM=attachment:8080 ATTACHMENT_T2_UPSTREAM=attachment:8080 \
  ATTACHMENT_T3_UPSTREAM=attachment:8080 ATTACHMENT_T4_UPSTREAM=attachment:8080 \
  NOTIFICATION_T1_UPSTREAM=notification:8080 NOTIFICATION_T2_UPSTREAM=notification:8080 \
  NOTIFICATION_T3_UPSTREAM=notification:8080 IMPORT_T1_UPSTREAM=import:8080 IMPORT_T2_UPSTREAM=import:8080

# ---------------------------------------------------------------- SC-GW-014 : legacy, gateway, legacy
routes_to "SC-GW-014 legacy" tranches
switched_checks legacy api identity
echo "SC-GW-014 OK : legacy, chaque route à l'amont de sa tranche."

set_keys API_GATEWAY_UPSTREAM=gateway:8080
await_health gateway
routes_to "SC-GW-014 gateway:8080" gateway
switched_checks gateway:8080 gateway gateway
echo "SC-GW-014 OK : gateway:8080, toutes les routes /api/ vont à la gateway ; le reste est inchangé."

set_keys API_GATEWAY_UPSTREAM=legacy
await_health api
routes_to "SC-GW-014 retour legacy" tranches
unchanged_outside_api "SC-GW-014 retour legacy"
echo "SC-GW-014 OK : retour à legacy, amonts des tranches retrouvés."

# ---------------------------------------------------------------- SC-GW-015 : liste fermée et santé
refused() { # libellé, arguments de set
  local label="$1" before_file before_workers
  shift
  before_file="$(upstreams_file)"
  before_workers="$(workers)"
  if docker exec "$PREFIX-web" taskora-upstream set "$@" > /dev/null 2>&1; then fail "$label : « set $* » accepté"; fi
  [ "$(upstreams_file)" = "$before_file" ] || fail "$label : « set $* » refusé mais fichier modifié"
  sleep 0.5
  [ "$(workers)" = "$before_workers" ] || fail "$label : « set $* » refusé mais nginx rechargé"
}
for arg in API_GATEWAY_UPSTREAM=gateway:9999 API_GATEWAY_UPSTREAM=api:80 API_GATEWAY_UPSTREAM=board:8080 \
  API_GATEWAY_UPSTREAM=GATEWAY:8080 API_GATEWAY_UPSTREAM= GATEWAY_LOGIN_LIMIT=true GATEWAY_LOGIN_LIMIT= \
  BOARD_T1_UPSTREAM=gateway:8080 IDENTITY_UPSTREAM=gateway:8080 API_GATEWAY_UPSTREAM_T1=legacy; do
  refused "SC-GW-015 liste fermée" "$arg"
done
set_keys GATEWAY_LOGIN_LIMIT=on
grep -qx "GATEWAY_LOGIN_LIMIT=on" <<< "$(show)" || fail "SC-GW-015 : GATEWAY_LOGIN_LIMIT=on non appliquée"
set_keys GATEWAY_LOGIN_LIMIT=off
echo "SC-GW-015 OK : listes fermées de API_GATEWAY_UPSTREAM et GATEWAY_LOGIN_LIMIT."

# ---------------------------------------------------------------- SC-GW-015 : « nginx -t » en échec
# Configuration rendue invalide par un fichier en plus : « set » écrit, contrôle, puis restaure.
before_file="$(upstreams_file)"
before_workers="$(workers)"
docker exec "$PREFIX-web" sh -c 'echo "directive_inconnue_du_test;" > /etc/nginx/conf.d/zz-panne.conf'
if out="$(docker exec "$PREFIX-web" taskora-upstream set BOARD_T4_UPSTREAM=api:80 2>&1)"; then
  fail "SC-GW-015 nginx -t en échec : « set » accepté"
fi
grep -qF "nginx -t en échec : ancien fichier restauré" <<< "$out" \
  || fail "SC-GW-015 nginx -t en échec : refus sans restauration annoncée : $out"
[ "$(upstreams_file)" = "$before_file" ] || fail "SC-GW-015 nginx -t en échec : ancien fichier non restauré"
sleep 0.5
[ "$(workers)" = "$before_workers" ] || fail "SC-GW-015 nginx -t en échec : nginx rechargé"
docker exec "$PREFIX-web" rm /etc/nginx/conf.d/zz-panne.conf
set_keys BOARD_T4_UPSTREAM=api:80
set_keys BOARD_T4_UPSTREAM=board:8080
[ "$(upstreams_file)" = "$before_file" ] || fail "SC-GW-015 nginx -t en échec : « set » suivant incorrect"
echo "SC-GW-015 OK : « nginx -t » en échec, ancien fichier restauré sans rechargement."

unhealthy() { # libellé
  local start elapsed
  start="$(date +%s)"
  refused "SC-GW-015 $1" API_GATEWAY_UPSTREAM=gateway:8080
  elapsed=$(($(date +%s) - start))
  [ "$elapsed" -le 10 ] || fail "SC-GW-015 $1 : refus en $elapsed s (santé attendue en 3 s au plus)"
  refused "SC-GW-015 $1, avec une autre clé" GATEWAY_LOGIN_LIMIT=on API_GATEWAY_UPSTREAM=gateway:8080
  set_keys API_GATEWAY_UPSTREAM=legacy
}
fake gateway 503 '{"status":"OUT_OF_SERVICE"}'
unhealthy "santé 503"
fake gateway 200 '{"status":"DOWN"}'
unhealthy "santé 200 DOWN"
fake gateway
docker pause "$PREFIX-gateway" > /dev/null
unhealthy "gateway bloquée"
docker unpause "$PREFIX-gateway" > /dev/null
docker rm -f "$PREFIX-gateway" > /dev/null
unhealthy "gateway arrêtée"
fake gateway
for _ in $(seq 1 30); do
  docker exec "$PREFIX-web" taskora-upstream set API_GATEWAY_UPSTREAM=gateway:8080 > /dev/null 2>&1 && break
  sleep 0.5
done
grep -qx "API_GATEWAY_UPSTREAM=gateway:8080" <<< "$(show)" || fail "SC-GW-015 : gateway UP, passage refusé"
await_health gateway
echo "SC-GW-015 OK : passage à gateway:8080 refusé sans santé UP, legacy toujours accepté."

# ---------------------------------------------------------------- SC-GW-020 : gateway arrêtée, puis bloquée
back_to_legacy() { # libellé
  local start
  start="$(date +%s)"
  set_keys API_GATEWAY_UPSTREAM=legacy
  routes_to "SC-GW-020 $1, retour" tranches
  [ $(($(date +%s) - start)) -lt 5 ] || fail "SC-GW-020 $1 : retour à legacy en 5 s ou plus"
}

# Toutes les routes /api/ à la fois (tous les workers, chacun avec son cache DNS) : page d'erreur de nginx
# d'un des codes admis, chacune en 10 s au plus, sans repli vers un autre amont. curl attend 15 s : la
# durée réelle d'un dépassement est mesurée.
all_502() { # libellé, codes admis (« 502 » par défaut ; « 502 504 » tant que l'adresse est en cache)
  local entry method path slice name logs dir code time title i=0 max=0 wrong= marker="arret-$RANDOM$RANDOM"
  local codes="${2:-502}"
  dir="$(mktemp -d "$SCRIPTS/502.XXXXXX")"
  for entry in "${ROUTES[@]}" "${DEFAULTS[@]}"; do
    read -r method path slice <<< "$entry"
    i=$((i + 1))
    curl -s -g --path-as-is -X "$method" --max-time 15 -o "$dir/$i.corps" -w '%{http_code} %{time_total}' \
      "$BASE$path?m=$marker" > "$dir/$i.mesure" &
  done
  wait
  i=0
  for entry in "${ROUTES[@]}" "${DEFAULTS[@]}"; do
    read -r method path slice <<< "$entry"
    i=$((i + 1))
    code= time=
    read -r code time < "$dir/$i.mesure" || true
    case "$code" in
      502) title="502 Bad Gateway" ;;
      504) title="504 Gateway Time-out" ;;
      *) title= ;;
    esac
    case " $codes " in
      *" $code "*) ;;
      *) title= ;;
    esac
    max="$(awk -v a="$max" -v b="$time" 'BEGIN { print (b + 0 > a + 0 ? b : a) }')"
    if [ -z "$title" ] || ! awk -v t="$time" 'BEGIN { exit !(t != "" && t + 0 <= 10) }'; then
      wrong="$wrong | $method $path → $code en $time s"
    elif ! grep -qF "<center><h1>$title</h1></center>" "$dir/$i.corps"; then
      wrong="$wrong | $method $path → $code qui n'est pas la page de nginx"
    fi
  done
  echo "SC-GW-020 $1 : $i requêtes /api/, la plus longue en $max s (10 s au plus)."
  [ -z "$wrong" ] || red "SC-GW-020 $1 : $codes attendu en 10 s au plus$wrong"
  for name in $SERVICES; do
    logs="$(docker logs "$PREFIX-$name" 2>&1)"
    if grep -qF "$marker" <<< "$logs"; then fail "SC-GW-020 $1 : repli vers $name"; fi
  done
}

# Gateway en service et son adresse en cache, puis retirée : mesure aussitôt, puis après expiration du
# cache DNS de nginx (« valid=10s »), quand le nom doit être résolu de nouveau.
gateway_gone() { # libellé, commande docker qui retire le conteneur
  local label="$1"
  shift
  await_health gateway
  for _ in $(seq 1 32); do
    curl -s -o /dev/null --max-time 10 "$BASE/api/health" &
  done
  wait
  docker "$@" "$PREFIX-gateway" > /dev/null
  all_502 "$label, aussitôt" "502 504"
  sleep 11
  all_502 "$label, après expiration du cache DNS"
}

gateway_gone "conteneur arrêté" stop -t 1
fake gateway
gateway_gone "conteneur supprimé" rm -f
unchanged_outside_api "SC-GW-020 gateway arrêtée"
# Commutation d'une tranche pendant la coupure : permise, la santé n'est pas contrôlée.
set_keys BOARD_T4_UPSTREAM=api:80
set_keys BOARD_T4_UPSTREAM=board:8080
start_web
all_502 "après redémarrage de web"
unchanged_outside_api "SC-GW-020 web redémarré"
back_to_legacy "gateway arrêtée"
echo "SC-GW-020 : gateway arrêtée puis supprimée jouée (repli, reste servi, web redémarré, retour en moins de 5 s)."

fake gateway
for _ in $(seq 1 30); do
  docker exec "$PREFIX-web" taskora-upstream set API_GATEWAY_UPSTREAM=gateway:8080 > /dev/null 2>&1 && break
  sleep 0.5
done
await_health gateway
docker pause "$PREFIX-gateway" > /dev/null
unchanged_outside_api "SC-GW-020 gateway bloquée"
back_to_legacy "gateway bloquée"
docker unpause "$PREFIX-gateway" > /dev/null
echo "SC-GW-020 OK : gateway bloquée, le reste servi, retour en moins de 5 s."
# ---------------------------------------------------------------- SC-GW-014/020 : « set » rend la main

# « set » puis, dans le même shell du conteneur (sans le délai de retour de « docker exec »), une rafale de
# requêtes simultanées, chacune sur une nouvelle connexion. Sort une réponse par ligne.
set_then_burst() { # valeur de API_GATEWAY_UPSTREAM
  # shellcheck disable=SC2016 # script exécuté dans le conteneur
  docker exec "$PREFIX-web" sh -c '
    d="$(mktemp -d)"
    taskora-upstream set "API_GATEWAY_UPSTREAM=$1" > /dev/null 2> "$d/err" || { cat "$d/err" >&2; exit 1; }
    for i in $(seq 1 16); do
      p=/api/health
      [ $((i % 2)) = 0 ] || p=/api/boards
      curl -s --noproxy "*" --max-time 10 "http://127.0.0.1$p" > "$d/$i" &
    done
    wait
    for i in $(seq 1 16); do
      p=/api/health
      [ $((i % 2)) = 0 ] || p=/api/boards
      echo "$p $(cat "$d/$i")"
    done
    rm -rf "$d"' sh "$1"
}

stale=0
total=0
for n in $(seq 1 20); do
  if [ $((n % 2)) = 1 ]; then target=gateway:8080; else target=legacy; fi
  answers="$(set_then_burst "$target")" || fail "SC-GW-014/020 commutation $n : set API_GATEWAY_UPSTREAM=$target refusé"
  wrong=
  while read -r path got; do
    total=$((total + 1))
    if [ "$target" = gateway:8080 ]; then want=gateway; elif [ "$path" = /api/boards ]; then want=board; else want=api; fi
    if [ "$got" != "$want" ]; then
      stale=$((stale + 1))
      wrong="$wrong $path=« $got »"
    fi
  done <<< "$answers"
  [ -z "$wrong" ] || echo "SC-GW-014/020 commutation $n vers $target, réponses inattendues :$wrong" >&2
done
if [ "$stale" = 0 ] && [ "$total" = 320 ]; then
  echo "SC-GW-014/020 OK : 20 commutations, $total requêtes immédiates, aucune servie par l'ancien amont."
else
  red "SC-GW-014/020 : $stale réponse(s) sur $total (320 attendues) hors du nouvel amont après le retour de set"
fi

# Requête longue (4 Mio à 200 Kio/s, environ 20 s : plus que les 10 s laissées à « set ») commencée en
# legacy, gateway en service pendant toute la commutation.
set_keys API_GATEWAY_UPSTREAM=legacy
await_health api
LONG="$SCRIPTS/longue"
curl -s -D "$LONG.entetes" -o "$LONG.corps" -w '%{http_code}' --max-time 90 "$BASE/api/lent" > "$LONG.code" &
long_pid=$!
for _ in $(seq 1 100); do
  [ -s "$LONG.corps" ] && break
  sleep 0.1
done
[ -s "$LONG.corps" ] || fail "SC-GW-014/020 : la requête longue ne commence pas"
start="$(date +%s)"
answers="$(set_then_burst gateway:8080)" || fail "SC-GW-014/020 : set refusé pendant une requête longue"
elapsed=$(($(date +%s) - start))
kill -0 "$long_pid" 2> /dev/null || red "SC-GW-014/020 : requête longue déjà finie au retour de set (set l'a attendue ?)"
[ "$elapsed" -le 10 ] || red "SC-GW-014/020 : set et rafale en $elapsed s pendant une requête longue (10 s au plus)"
others="$(grep -cv ' gateway$' <<< "$answers" || true)"
[ "$others" = 0 ] || red "SC-GW-014/020 requête longue en cours : $others nouvelle(s) requête(s) sur 16 hors de la gateway"
long_status=0
wait "$long_pid" || long_status=$?
[ "$long_status" = 0 ] || red "SC-GW-014/020 : requête longue interrompue (curl $long_status)"
[ "$(cat "$LONG.code")" = 200 ] || red "SC-GW-014/020 : requête longue → $(cat "$LONG.code"), attendu 200"
[ "$(tr -d '\r' < "$LONG.entetes" | sed -n 's/^X-Amont: //p')" = api ] || red "SC-GW-014/020 : requête longue non servie par api"
head -c 4194304 /dev/zero | cmp -s - "$LONG.corps" || red "SC-GW-014/020 : corps de la requête longue incomplet ou changé"
set_keys API_GATEWAY_UPSTREAM=legacy
echo "SC-GW-014/020 : cas de la requête longue joué (set et rafale en $elapsed s)."

# nginx.conf du dépôt : aucun avertissement.
test_output="$(docker exec "$PREFIX-web" nginx -t 2>&1)" || fail "SC-GW-014 : nginx -t en échec : $test_output"
if grep -F '[warn]' <<< "$test_output" >&2; then
  red "SC-GW-014 : « nginx -t » écrit un avertissement"
else
  echo "SC-GW-014 OK : « nginx -t » sans avertissement."
fi

[ "$RED" = 0 ] || fail "$RED contrôle(s) en échec (voir ci-dessus)"
echo "TOUS LES CAS OK (SC-GW-014, 015, 016 à travers nginx, 020)."
