#!/usr/bin/env bash
# Effets sur la production SANS gateway (phase-7-gateway-workorder-g1.md R5 ; phase 8, lot R3) : « web » en
# « legacy » (API_GATEWAY_UPSTREAM=legacy posé dans l'environnement du volume neuf, jamais changé ici),
# aucun conteneur « gateway » (hors R5-e, qui en lance un factice puis le retire). C'est le secours : chaque famille est servie par son service Java et nginx
# répond lui-même au reste.
#   R5-a  web démarre alors qu'aucun service n'existe : page d'accueil, /api/health (200) et route inconnue
#         (404) servies par nginx, board en 502 en 10 s au plus ; board apparaît et répond sans
#         rechargement ni redémarrage de web ;
#   R5-b  board recréé avec une AUTRE adresse IP : retrouvé sans rechargement en 15 s au plus ;
#   R5-c  amont arrêté (board, puis attachment) : 502 ou 504 de nginx en 10 s au plus tant que l'adresse est
#         en cache, puis 502 ; les autres routes sont servies ;
#   R5-d  amont qui accepte la connexion et répond après 8 s : 200 sur les 14 emplacements relayés ; corps
#         de requête envoyé en plus de 5 s : 200, reçu entier (le délai de connexion ne borne rien d'autre) ;
#   R5-e  « set » (vers une gateway de circonstance) pendant une requête longue : « set » n'attend pas la
#         requête, les nouvelles requêtes voient la nouvelle configuration, la requête longue finit entière ;
#   SC-RETRAIT-009, 010  /api/health et 404 rendus par nginx : statut, corps à l'octet près, tous les
#         en-têtes, HEAD sans corps, avec et sans jeton, rien reçu par un service ; aucun de ces en-têtes
#         ajouté à une réponse relayée ; /content, toutes méthodes, à attachment.
# (Le « set » de API_GATEWAY_UPSTREAM pendant une requête longue est dans nginx-routing-gateway.sh.)
# Usage : nginx-routing-legacy.sh [préfixe des ressources jetables]
# Images légères (nginx:1.29-alpine pour web, python:3.13-alpine pour les amonts factices) ; réseau,
# conteneurs et volume jetables, supprimés à la fin. Aucune pile compose. Prérequis : docker, curl.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
IMAGE="${WEB_BASE_IMAGE:-nginx:1.29-alpine}"
FAKE_IMAGE="${FAKE_UPSTREAM_IMAGE:-python:3.13-alpine}"
PREFIX="${1:-taskora-routing-legacy}-$$"
NET="$PREFIX-net"
SCRIPTS=
fail() {
  echo "ÉCHEC : $*" >&2
  exit 1
}
# Les cas notent leurs échecs et vont tous au bout : la CI les montre ensemble.
RED=0
red() {
  echo "ÉCHEC : $*" >&2
  RED=$((RED + 1))
}
# shellcheck source=fixtures/reponses-legacy.sh
. "$ROOT/frontend/docker/tests/fixtures/reponses-legacy.sh"
# shellcheck source=fixtures/tranches.sh
. "$ROOT/frontend/docker/tests/fixtures/tranches.sh" # slice_of
cleanup() {
  local name
  for name in web gateway identity board attachment notification import holder; do
    docker rm -f "$PREFIX-$name" > /dev/null 2>&1 || true
  done
  docker volume rm -f "$PREFIX-v" > /dev/null 2>&1 || true
  docker network rm "$NET" > /dev/null 2>&1 || true
  if [ -n "$SCRIPTS" ]; then rm -rf "$SCRIPTS"; fi
}
trap cleanup EXIT

SCRIPTS="$(mktemp -d)"
cp "$ROOT/frontend/docker/taskora-upstream" "$ROOT/frontend/docker/15-taskora-upstreams.sh" \
  "$ROOT/frontend/docker/tests/fixtures/fake-upstream.py" "$SCRIPTS/"
chmod 0755 "$SCRIPTS" "$SCRIPTS"/*
docker network create "$NET" > /dev/null
docker volume create "$PREFIX-v" > /dev/null

fake() { # nom, port, [réponse (défaut : le nom)]
  docker rm -f "$PREFIX-$1" > /dev/null 2>&1 || true
  docker run -d --name "$PREFIX-$1" --network "$NET" --network-alias "$1" -e NAME="${3:-$1}" -e PORT="$2" \
    -v "$SCRIPTS/fake-upstream.py":/fake-upstream.py:ro "$FAKE_IMAGE" python -u /fake-upstream.py > /dev/null
  for _ in $(seq 1 60); do
    docker exec "$PREFIX-$1" python -c "import socket; socket.create_connection(('127.0.0.1', $2), 1)" \
      > /dev/null 2>&1 && return 0
    sleep 0.25
  done
  docker logs "$PREFIX-$1" >&2 || true
  fail "amont factice $1 non démarré"
}
ip_of() { docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$PREFIX-$1"; }
web_state() { docker inspect -f '{{.State.StartedAt}} {{.RestartCount}}' "$PREFIX-web"; }
workers() {
  docker exec "$PREFIX-web" sh -c 'for p in /proc/[0-9]*; do [ "$(tr "\0" " " < $p/cmdline 2>/dev/null)" = "nginx: worker process " ] && echo ${p#/proc/}; done | sort | tr "\n" " "'
}
set_keys() { docker exec "$PREFIX-web" taskora-upstream set "$@" > /dev/null || fail "set $* refusé"; }

# Les 15 emplacements : « MÉTHODE chemin amont » ; « nginx » : /api/health, répondu par nginx en legacy.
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
  "GET /api/health nginx"
)

# Toutes les routes à la fois. Celles de « perdu » doivent donner une page d'erreur de nginx d'un des
# codes admis en 10 s au plus ; les autres sont servies par leur amont.
outage() { # libellé, amont arrêté, codes admis
  local entry method path slice want code time title i=0 max=0 wrong= dir
  dir="$(mktemp -d "$SCRIPTS/arret.XXXXXX")"
  for entry in "${ROUTES[@]}"; do
    read -r method path slice <<< "$entry"
    i=$((i + 1))
    curl -s -X "$method" --max-time 15 -o "$dir/$i.corps" -w '%{http_code} %{time_total}' "$BASE$path" \
      > "$dir/$i.mesure" &
  done
  wait
  i=0
  for entry in "${ROUTES[@]}"; do
    read -r method path slice <<< "$entry"
    i=$((i + 1))
    code= time=
    read -r code time < "$dir/$i.mesure" || true
    if [ "$slice" != "$2" ]; then
      want="$slice"
      [ "$slice" != nginx ] || want="$HEALTH_BODY"
      [ "$code" = 200 ] && [ "$(cat "$dir/$i.corps")" = "$want" ] \
        || wrong="$wrong | $method $path (servie par $slice) → $code"
      continue
    fi
    case "$code" in
      502) title="502 Bad Gateway" ;;
      504) title="504 Gateway Time-out" ;;
      *) title= ;;
    esac
    case " $3 " in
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
  echo "$1 : requêtes vers $2, la plus longue en $max s (10 s au plus)."
  [ "$(curl -s --max-time 10 "$BASE/" || true)" = "$HOME_PAGE" ] || wrong="$wrong | page d'accueil changée"
  [ -z "$wrong" ] || red "$1 : $3 attendu en 10 s au plus vers $2, le reste servi$wrong"
}

await_body() { # libellé, chemin, corps attendu, secondes au plus
  local start got
  start="$(date +%s)"
  while true; do
    got="$(curl -s --max-time 10 "$BASE$2" || true)"
    if [ "$got" = "$3" ]; then
      echo "$1 : « $3 » servi après $(($(date +%s) - start)) s ($4 s au plus)."
      [ $(($(date +%s) - start)) -le "$4" ] || red "$1 : « $3 » servi après plus de $4 s"
      return 0
    fi
    if [ $(($(date +%s) - start)) -ge "$4" ]; then
      red "$1 : GET $2 ne répond pas « $3 » en $4 s"
      return 0
    fi
    sleep 0.5
  done
}

warm() { # chemin : toutes les caches DNS des workers
  local n
  for n in $(seq 1 32); do
    curl -s -o /dev/null --max-time 10 "$BASE$1?chauffe=$n" &
  done
  wait
}

# ---------------------------------------------------------------- R5-a : web sans aucun service
docker run -d --name "$PREFIX-web" --network "$NET" -p 127.0.0.1::80 -e API_GATEWAY_UPSTREAM=legacy \
  -v "$ROOT/frontend/nginx.conf":/etc/nginx/conf.d/default.conf:ro \
  -v "$SCRIPTS/taskora-upstream":/usr/local/bin/taskora-upstream:ro \
  -v "$SCRIPTS/15-taskora-upstreams.sh":/docker-entrypoint.d/15-taskora-upstreams.sh:ro \
  -v "$PREFIX-v":/etc/nginx/taskora-upstreams "$IMAGE" > /dev/null
PORT="$(docker inspect -f '{{(index (index .NetworkSettings.Ports "80/tcp") 0).HostPort}}' "$PREFIX-web")"
BASE="http://127.0.0.1:$PORT"
started=no
for _ in $(seq 1 60); do
  if [ "$(curl -s -o /dev/null -w '%{http_code}' "$BASE/" || true)" = 200 ]; then
    started=yes
    break
  fi
  sleep 0.5
done
[ "$started" = yes ] || {
  docker logs "$PREFIX-web" >&2 || true
  fail "R5-a : web ne démarre pas sans service"
}
HOME_PAGE="$(curl -s --max-time 10 "$BASE/")"
state_before="$(web_state)"
workers_before="$(workers)"
shown="$(docker exec "$PREFIX-web" taskora-upstream show)"
[ "$(tr '\n' ' ' <<< "$shown")" = "TRASH_PURGE_OWNER=board API_GATEWAY_UPSTREAM=legacy GATEWAY_LOGIN_LIMIT=off " ] \
  || fail "R5 : volume neuf, « $shown »"
# nginx répond seul : curl d'abord (borné), puis la réponse exacte.
measure="$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "$BASE/api/health" || true)"
if [ "$measure" != 200 ]; then
  red "SC-RETRAIT-009 sans aucun service : GET /api/health → $measure, attendu 200"
else
  out="$(legacy_answer "$PORT" GET /api/health health)" || red "SC-RETRAIT-009 sans aucun service : /api/health, $out"
  out="$(legacy_answer "$PORT" GET /api/inconnu notfound)" || red "SC-RETRAIT-010 sans aucun service : /api/inconnu, $out"
fi
measure="$(curl -s -o /dev/null -w '%{http_code} %{time_total}' --max-time 45 "$BASE/api/boards" || true)"
read -r code time <<< "$measure"
echo "R5-a : sans board, GET /api/boards → $code en $time s."
if [ "$code" != 502 ] || ! awk -v t="$time" 'BEGIN { exit !(t + 0 <= 10) }'; then
  red "R5-a : 502 attendu en 10 s au plus sans board, obtenu $code en $time s"
fi
fake board 8080
await_body "R5-a board apparu" /api/boards board 15
[ "$(web_state)" = "$state_before" ] || red "R5-a : web redémarré"
[ "$(workers)" = "$workers_before" ] || red "R5-a : nginx rechargé"

# ---------------------------------------------------------------- R5-b : board recréé, autre adresse
warm /api/boards
old_ip="$(ip_of board)"
docker rm -f "$PREFIX-board" > /dev/null
# Occupe l'adresse libérée : « board » est forcément recréé ailleurs. N'écoute sur aucun port.
docker run -d --name "$PREFIX-holder" --network "$NET" "$FAKE_IMAGE" sleep 3600 > /dev/null
fake board 8080
new_ip="$(ip_of board)"
[ -n "$old_ip" ] && [ -n "$new_ip" ] && [ "$old_ip" != "$new_ip" ] \
  || fail "R5-b : l'adresse de board n'a pas changé (« $old_ip » puis « $new_ip »)"
echo "R5-b : board recréé, $old_ip puis $new_ip."
await_body "R5-b board recréé" /api/boards board 15
[ "$(web_state)" = "$state_before" ] || red "R5-b : web redémarré"
[ "$(workers)" = "$workers_before" ] || red "R5-b : nginx rechargé"
docker rm -f "$PREFIX-holder" > /dev/null

# ---------------------------------------------------------------- R5-c : amont arrêté
for name in identity attachment notification import; do fake "$name" 8080; done
for stopped in board attachment; do
  other=attachment
  [ "$stopped" = board ] || other=board
  await_body "R5-c avant l'arrêt de $stopped, board" /api/boards board 15
  await_body "R5-c avant l'arrêt de $stopped, attachment" /api/attachments/1/content attachment 15
  warm /api/boards
  warm /api/attachments/1/content
  docker stop -t 1 "$PREFIX-$stopped" > /dev/null
  outage "R5-c $stopped arrêté, aussitôt ($other en service)" "$stopped" "502 504"
  sleep 11
  outage "R5-c $stopped arrêté, après expiration du cache DNS" "$stopped" 502
  fake "$stopped" 8080
done
await_body "R5-c retour de board" /api/boards board 15
await_body "R5-c retour d'attachment" /api/attachments/1/content attachment 15

# ---------------------------------------------------------------- R5-d : amont lent à répondre
dir="$(mktemp -d "$SCRIPTS/lent.XXXXXX")"
i=0
for entry in "${ROUTES[@]}"; do
  read -r method path slice <<< "$entry"
  [ "$slice" != nginx ] || continue
  i=$((i + 1))
  curl -s -X "$method" --max-time 60 -o "$dir/$i.corps" -w '%{http_code} %{time_total}' "$BASE$path?delai=8" \
    > "$dir/$i.mesure" &
done
wait
i=0
wrong=
for entry in "${ROUTES[@]}"; do
  read -r method path slice <<< "$entry"
  [ "$slice" != nginx ] || continue
  i=$((i + 1))
  code= time=
  read -r code time < "$dir/$i.mesure" || true
  if [ "$code" != 200 ] || [ "$(cat "$dir/$i.corps")" != "$slice" ] \
    || ! awk -v t="$time" 'BEGIN { exit !(t + 0 >= 7.5) }'; then
    wrong="$wrong | $method $path → $code en $time s"
  fi
done
if [ -z "$wrong" ]; then
  echo "R5-d OK : réponse après 8 s servie sur les $i emplacements."
else
  red "R5-d : réponse lente coupée ou non retardée$wrong"
fi

# Corps de 10 octets envoyé en deux fois, à 7 s d'intervalle (la lenteur est le sujet du cas).
port="${BASE##*:}"
for path in /api/uploads /api/cards/1/comments; do
  exec 3<> "/dev/tcp/127.0.0.1/$port"
  {
    printf 'POST %s HTTP/1.1\r\nHost: taskora.test\r\nContent-Length: 10\r\nConnection: close\r\n\r\n12345' "$path"
    sleep 7
    printf '67890'
  } >&3
  status= length= line=
  IFS= read -r -t 30 status <&3 || true
  while IFS= read -r -t 10 line <&3; do
    line="${line%$'\r'}"
    case "$line" in
      "X-Body-Length: "*) length="${line#X-Body-Length: }" ;;
      "") break ;;
    esac
  done
  exec 3>&-
  echo "R5-d corps envoyé en 7 s, $path → ${status%$'\r'} (reçu : ${length:-?} octets)."
  [[ "$status" == "HTTP/1.1 200"* ]] && [ "$length" = 10 ] || red "R5-d : corps lent sur $path non servi entier"
done

# ---------------------------------------------------------------- R5-e : « set » pendant une requête longue
# 4 Mio à 200 Kio/s (environ 20 s), sur l'emplacement de T4, servie par board.
# La gateway de circonstance répond un corps « UP » (contrôle de santé de « set ») que rien d'autre ne rend.
UP='{"status":"UP"}'
fake gateway 8080 "$UP"
got="$(curl -s -X POST --max-time 10 "$BASE/api/auth/register" || true)"
[ "$got" = identity ] || fail "R5-e : avant « set », POST /api/auth/register → « $got », attendu « identity »"
LONG="$SCRIPTS/longue"
curl -s -D "$LONG.entetes" -o "$LONG.corps" -w '%{http_code}' --max-time 90 \
  "$BASE/api/cards/1/comments?taille=4194304" > "$LONG.code" &
long_pid=$!
for _ in $(seq 1 100); do
  [ -s "$LONG.corps" ] && break
  sleep 0.1
done
[ -s "$LONG.corps" ] || fail "R5-e : la requête longue ne commence pas"
start="$(date +%s)"
# « set » puis, dans le même shell du conteneur, 16 inscriptions simultanées sur une nouvelle connexion.
answers="$(docker exec "$PREFIX-web" sh -c '
  d="$(mktemp -d)"
  taskora-upstream set API_GATEWAY_UPSTREAM=gateway:8080 > /dev/null 2> "$d/err" || { cat "$d/err" >&2; exit 1; }
  for i in $(seq 1 16); do
    curl -s -X POST --noproxy "*" --max-time 10 http://127.0.0.1/api/auth/register > "$d/$i" &
  done
  wait
  for i in $(seq 1 16); do echo "$(cat "$d/$i")"; done')" || fail "R5-e : set API_GATEWAY_UPSTREAM=gateway:8080 refusé"
elapsed=$(($(date +%s) - start))
kill -0 "$long_pid" 2> /dev/null || red "R5-e : requête longue déjà finie au retour de set (set l'a attendue ?)"
[ "$elapsed" -le 10 ] || red "R5-e : set et rafale en $elapsed s pendant une requête longue (10 s au plus)"
new="$(grep -cxF -- "$UP" <<< "$answers" || true)"
[ "$new" = 16 ] || red "R5-e : $new réponse(s) de la gateway sur 16 après le retour de set (configuration non appliquée)"
long_status=0
wait "$long_pid" || long_status=$?
[ "$long_status" = 0 ] || red "R5-e : requête longue interrompue (curl $long_status)"
[ "$(cat "$LONG.code")" = 200 ] || red "R5-e : requête longue → $(cat "$LONG.code"), attendu 200"
[ "$(tr -d '\r' < "$LONG.entetes" | sed -n 's/^X-Amont: //p')" = board ] || red "R5-e : requête longue non servie par board"
head -c 4194304 /dev/zero | cmp -s - "$LONG.corps" || red "R5-e : corps de la requête longue incomplet ou changé"
set_keys API_GATEWAY_UPSTREAM=legacy
docker rm -f "$PREFIX-gateway" > /dev/null
echo "R5-e : cas joué (set et rafale en $elapsed s)."

# ---------------------------------------------------------------- SC-RETRAIT-009 et 010 : réponses de nginx
# « m=nginx-seul » : aucune de ces requêtes ne doit atteindre un service (la chaîne de requête ne compte pas
# pour reconnaître /api/health).
exact() { # méthode, chemin, health|notfound, jeton
  local out
  out="$(legacy_answer "$PORT" "$1" "$2?m=nginx-seul" "$3" "$4")" \
    || red "SC-RETRAIT-009 $1 $2${4:+ avec jeton} : $out"
}
for token in "" jeton-factice; do
  exact GET /api/health health "$token"
  exact HEAD /api/health health "$token"
  for method in POST PUT PATCH DELETE OPTIONS; do exact "$method" /api/health notfound "$token"; done
  # Une extension de fichier statique sous /api/ reste une route de l'API.
  for path in /api/health/ /api/healthz /api/Health /api/internal /api/internal/x /api/boards/ /api/inconnu /api/ \
    /api/notificationsX /api/x.png /api/x.js /api/x.svg; do
    for method in GET HEAD POST PUT PATCH DELETE; do exact "$method" "$path" notfound "$token"; done
  done
done
out="$(legacy_answer "$PORT" GET /api/health health)" || red "SC-RETRAIT-009 sans chaîne de requête : $out"
sleep 1
for name in identity board attachment notification import; do
  logs="$(docker logs "$PREFIX-$name" 2>&1)"
  if grep -qF "nginx-seul" <<< "$logs"; then red "SC-RETRAIT-009 : une requête de nginx a atteint $name"; fi
done
echo "SC-RETRAIT-009/010 : réponses de nginx jouées."

untouched=0
for entry in "${ROUTES[@]}"; do
  read -r method path slice <<< "$entry"
  [ "$slice" != nginx ] || continue
  relayed_untouched "$BASE" "$method" "$path" || {
    red "SC-RETRAIT-009 : $method $path relayée avec des en-têtes de nginx, ou non relayée"
    untouched=1
  }
done
for method in GET HEAD POST PATCH DELETE; do
  if ! relayed_untouched "$BASE" "$method" /api/attachments/1/content \
    || [ "$(slice_of "$BASE" "$method" /api/attachments/1/content)" != attachment ]; then
    red "SC-RETRAIT-010 : $method /api/attachments/1/content non servie par attachment"
    untouched=1
  fi
done
[ "$untouched" = 1 ] || echo "SC-RETRAIT-010 OK : réponses relayées sans en-tête ajouté ; /content à attachment."

[ "$RED" = 0 ] || fail "$RED contrôle(s) en échec (voir ci-dessus)"
echo "TOUS LES CAS OK (R5-a à R5-e, SC-RETRAIT-009 et 010 : production sans gateway)."
