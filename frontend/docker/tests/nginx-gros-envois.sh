#!/usr/bin/env bash
# Image « web » face à une personne CONNECTÉE qui envoie beaucoup (docs/specs/mise-en-production.md, lot 2) :
#   SC-PROD-212  disque de nginx borné, mesuré pendant des envois parallèles avec un bon jeton :
#                (a) une adresse : 110 envois à la fois, 10 acceptés ;
#                (b) cinq adresses : 60 envois de 104 Mio à la fois, 30 acceptés ;
#                (c) les autres corps (2 Mio au plus) : 40 par adresse, 200 en tout ;
#                (d) aucune autre route n'accepte un corps de plus de 2 Mio ;
#                (e) un téléchargement lent n'écrit rien sur le disque ;
#   SC-PROD-214  (k) avec la limite de mémoire de la production, nginx n'est jamais arrêté par le noyau ;
#   SC-PROD-213  (f) une adresse qui garde toutes ses places n'empêche ni une autre d'envoyer, ni elle-même de lire ;
#                (g) des envois sans jeton valable n'occupent aucune place ;
#                (h) un envoi muet est coupé après 60 s ;
#                (i) refus en JSON français, avec Retry-After, lisible par l'application mobile (CORS) ;
#                (j) même résultat en HTTP/2 à travers Caddy (deploy/Caddyfile).
# Chaque mesure est affichée avant d'être jugée ; tous les cas sont joués même si l'un échoue.
# Usage : nginx-gros-envois.sh <image web> [préfixe des ressources jetables]
# Réseau et conteneurs jetables, supprimés à la fin ; aucune pile compose. Le tampon de nginx est en mémoire vive
# (8 Gio au plus) : CI seulement. Prérequis : docker, curl avec HTTP/2.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
IMAGE="${1:?usage : $0 <image web> [préfixe]}"
PREFIX="${2:-taskora-gros-envois}-$$"
NET="$PREFIX-net"
FAKE_IMAGE="${FAKE_UPSTREAM_IMAGE:-python:3.13-alpine}"
CADDY_IMAGE="$(sed -n 's/^ *image: \(caddy:.*\)$/\1/p' "$ROOT/docker-compose.prod.yml")"
REFUSAL='{"error":"Trop de requêtes. Réessayez dans quelques secondes."}'
TMP=
failures=0
fail() {
  echo "ÉCHEC : $*" >&2
  exit 1
}
red() {
  echo "ÉCHEC : $*" >&2
  failures=$((failures + 1))
}
cleanup() {
  for name in caddy web limite temoin gateway; do docker rm -f "$PREFIX-$name" > /dev/null 2>&1 || true; done
  docker network rm "$NET" > /dev/null 2>&1 || true
  if [ -n "$TMP" ]; then rm -rf "$TMP"; fi
}
trap cleanup EXIT

TMP="$(mktemp -d)"
chmod 0755 "$TMP"
cp "$ROOT/frontend/docker/tests/fixtures/fake-upstream.py" "$TMP/"
printf 'set_real_ip_from 0.0.0.0/0;\nreal_ip_header X-Forwarded-For;\n' > "$TMP/adresse.conf"
chmod 0644 "$TMP"/*
for size in 2 3 20 25 104; do head -c $((size * 1024 * 1024)) /dev/zero > "$TMP/$size-mio"; done

docker network create "$NET" > /dev/null
docker run -d --name "$PREFIX-gateway" --network "$NET" --network-alias gateway --network-alias attachment -e NAME=gateway \
  -e PORT=8080 -e JETON=bon -v "$TMP/fake-upstream.py":/fake-upstream.py:ro "$FAKE_IMAGE" python -u /fake-upstream.py > /dev/null
# /var/cache/nginx à part, pour le mesurer : « du » ne voit pas les fichiers temporaires de nginx, effacés dès
# leur ouverture ; « df » oui.
docker run -d --name "$PREFIX-web" --network "$NET" --network-alias web -p 127.0.0.1::80 --tmpfs /var/cache/nginx:size=8g \
  -v "$TMP/adresse.conf":/etc/nginx/taskora-proxy/adresse.conf:ro "$IMAGE" > /dev/null
docker run -d --name "$PREFIX-caddy" --network "$NET" -p 127.0.0.1::443 -e TASKORA_DOMAIN=taskora.exemple.test \
  -e TASKORA_ACME_EMAIL=internal -v "$ROOT/deploy/Caddyfile":/etc/caddy/Caddyfile:ro "$CADDY_IMAGE" > /dev/null
PORT="$(docker inspect -f '{{(index (index .NetworkSettings.Ports "80/tcp") 0).HostPort}}' "$PREFIX-web")"
TLS_PORT="$(docker inspect -f '{{(index (index .NetworkSettings.Ports "443/tcp") 0).HostPort}}' "$PREFIX-caddy")"
BASE="http://127.0.0.1:$PORT"
for _ in $(seq 1 60); do
  [ "$(curl -s --max-time 5 "$BASE/api/boards" || true)" = gateway ] && break
  sleep 0.5
done
[ "$(curl -s --max-time 5 "$BASE/api/boards" || true)" = gateway ] || {
  docker logs "$PREFIX-web" >&2 || true
  fail "web ne relaie pas à la gateway"
}

MEASURED=web # conteneur mesuré
disk_kib() { docker exec "$PREFIX-$MEASURED" df -k /var/cache/nginx | awk 'END { print $3 }'; }
count() { grep -cxF -- "$2" "$1" || true; } # fichier de codes, code
tally() { sort "$1" | uniq -c | tr -s ' \n' ' '; }
base_kib="$(disk_kib)"

# send <adresse> <fichier> <chemin> [options de curl…] : un envoi avec le bon jeton, son code dans $TMP/codes.
send() {
  local address="$1" file="$2" path="$3"
  shift 3
  curl -s -o /dev/null -w '%{http_code}\n' --max-time 120 -X POST -H 'Authorization: Bearer bon' \
    -H "X-Forwarded-For: $address" --data-binary "@$TMP/$file" "$@" "$BASE$path" >> "$TMP/codes" || true
}
# peak : attend la fin des envois lancés ; PEAK = disque de nginx au plus haut, en Mio.
peak() {
  local now most=0
  while [ -n "$(jobs -rp)" ]; do
    now="$(disk_kib)"
    if [ "$now" -gt "$most" ]; then most="$now"; fi
    sleep 0.1
  done
  wait || true
  PEAK=$(((most - base_kib) / 1024))
  sleep 1
}
# judge <cas> <total> <acceptés> <Mio au plus>
judge() {
  echo "$1 : $(tally "$TMP/codes"); disque au plus haut : $PEAK Mio"
  [ "$(count "$TMP/codes" 200)" = "$3" ] || red "$1 : $(count "$TMP/codes" 200) acceptés, attendu $3"
  [ "$(count "$TMP/codes" 429)" = $(($2 - $3)) ] || red "$1 : $(count "$TMP/codes" 429) refusés en 429, attendu $(($2 - $3))"
  [ "$PEAK" -le "$4" ] || red "$1 : $PEAK Mio sur le disque, au plus $4 attendus"
  [ "$PEAK" -ge $(($4 / 2)) ] || red "$1 : la mesure ne voit que $PEAK Mio"
}

# ---------------------------------------------------------------- (a) SC-PROD-212
: > "$TMP/codes"
for _ in $(seq 1 110); do send 203.0.113.1 25-mio "/api/uploads?delai=12" & done
peak
judge "(a) 110 envois de 25 Mio, une adresse" 110 10 251

# ---------------------------------------------------------------- (b) SC-PROD-212
: > "$TMP/codes"
for i in $(seq 1 60); do
  path=/api/uploads
  [ $((i % 2)) = 0 ] || path="/api/cards/$i/attachments"
  send "203.0.113.$((10 + i % 5))" 104-mio "$path?delai=20" &
done
peak
judge "(b) 60 envois de 104 Mio, cinq adresses" 60 30 3121

# L'import Trello prend les mêmes places.
: > "$TMP/codes"
for i in $(seq 1 15); do
  path=/api/uploads
  [ $((i % 2)) = 0 ] || path=/api/import/trello
  send 203.0.113.20 20-mio "$path?delai=8" &
done
peak
judge "(b) 15 envois et imports de 20 Mio, une adresse" 15 10 201

# ---------------------------------------------------------------- (k) SC-PROD-214
# Comme en production : dossier temporaire sur le vrai disque, et « mem_limit » de web. Le noyau compte les pages
# pas encore écrites dans cette limite : trop basse avec un disque lent, il arrête nginx au milieu des envois. Mesuré
# à 15 Mo/s : 128 Mio, nginx arrêté dès 4 envois ; 256 Mio, un 502 sur 20 ; 512 Mio, aucun refus.
LIMIT="$(awk '/^  [a-z-]+:$/ { s = $1 } s == "web:" && $1 == "mem_limit:" { print $2 }' "$ROOT/docker-compose.prod.yml")"
[ -n "$LIMIT" ] || fail "mem_limit de web introuvable"
# Disque entier de la partition des conteneurs, seul accepté par le noyau pour un débit.
part="/sys/dev/block/$(findmnt -n -o MAJ:MIN -T "$(docker info -f '{{.DockerRootDir}}')" | tr -d ' ')"
part="$(readlink -f "$part")"
[ ! -f "$part/partition" ] || part="$(dirname "$part")"
DISK="/dev/$(basename "$part")"
[ -b "$DISK" ] || fail "disque des conteneurs introuvable ($DISK)"
docker run -d --name "$PREFIX-limite" --network "$NET" -p 127.0.0.1::80 --memory "$LIMIT" --device-write-bps "$DISK:15m" \
  -v "$TMP/adresse.conf":/etc/nginx/taskora-proxy/adresse.conf:ro "$IMAGE" > /dev/null
OPEN="$BASE"
BASE="http://127.0.0.1:$(docker inspect -f '{{(index (index .NetworkSettings.Ports "80/tcp") 0).HostPort}}' "$PREFIX-limite")"
for _ in $(seq 1 60); do
  [ "$(curl -s --max-time 5 "$BASE/api/boards" || true)" = gateway ] && break
  sleep 0.5
done
: > "$TMP/codes"
for together in 4 4 10; do
  for _ in $(seq 1 "$together"); do send 203.0.113.60 104-mio "/api/uploads?rapide=1" & done
  wait || true
  sleep 1
done
killed="$(docker exec "$PREFIX-limite" awk '$1 == "oom_kill" { print $2 }' /sys/fs/cgroup/memory.events || echo conteneur arrêté)"
echo "(k) 4, 4 puis 10 envois de 104 Mio, disque à 15 Mo/s, mémoire de web limitée à $LIMIT : $(tally "$TMP/codes"); arrêts par le noyau : $killed"
[ "$killed" = 0 ] || red "(k) nginx arrêté par manque de mémoire ($killed)"
[ "$(count "$TMP/codes" 200)" = 18 ] || red "(k) $(count "$TMP/codes" 200) envois acceptés sur 18"
docker rm -f "$PREFIX-limite" > /dev/null
BASE="$OPEN"

# ---------------------------------------------------------------- (c) SC-PROD-212
: > "$TMP/codes"
for _ in $(seq 1 60); do send 203.0.113.30 2-mio "/api/boards?delai=10" & done
peak
judge "(c) 60 corps de 2 Mio, une adresse" 60 40 81
: > "$TMP/codes"
for i in $(seq 1 240); do send "203.0.113.$((40 + i % 8))" 2-mio "/api/cards/1/comments?delai=20" & done
peak
judge "(c) 240 corps de 2 Mio, huit adresses" 240 200 401

# ---------------------------------------------------------------- (d) SC-PROD-212
for path in /api/attachments/1/content /api/attachments/1/preview /uploads/a.png /api/inconnu /api/boards; do
  : > "$TMP/codes"
  send 203.0.113.50 3-mio "$path"
  send 203.0.113.50 2-mio "$path"
  [ "$(tr '\n' ' ' < "$TMP/codes")" = "413 200 " ] \
    || red "(d) $path, 3 Mio puis 2 Mio : $(tr '\n' ' ' < "$TMP/codes"), attendu 413 200"
done
echo "(d) joué : corps de plus de 2 Mio réservés aux envois et à l'import."

# ---------------------------------------------------------------- (e) SC-PROD-212
# 100 Mo chacun, bien plus que les tampons du noyau. Témoin : même image sans « proxy_max_temp_file_size », pour
# prouver que la mesure voit ces écritures.
docker exec "$PREFIX-web" sed '/proxy_max_temp_file_size/d' /etc/nginx/conf.d/default.conf > "$TMP/temoin.conf"
chmod 0644 "$TMP/temoin.conf"
docker run -d --name "$PREFIX-temoin" --network "$NET" -p 127.0.0.1::80 --tmpfs /var/cache/nginx:size=2g \
  -v "$TMP/temoin.conf":/etc/nginx/conf.d/default.conf:ro "$IMAGE" > /dev/null
CONTROL="http://127.0.0.1:$(docker inspect -f '{{(index (index .NetworkSettings.Ports "80/tcp") 0).HostPort}}' "$PREFIX-temoin")"
for _ in $(seq 1 60); do
  [ "$(curl -s --max-time 5 "$CONTROL/api/boards" || true)" = gateway ] && break
  sleep 0.5
done
for path in /api/attachments/1/content /uploads/a.bin; do
  for MEASURED in temoin web; do
    url="$BASE"
    [ "$MEASURED" = web ] || url="$CONTROL"
    for _ in $(seq 1 10); do
      curl -s -o /dev/null --max-time 12 --limit-rate 10k "$url$path?taille=100000000&rapide=1" &
    done
    peak
    echo "(e) 10 téléchargements lents de $path, $MEASURED : $PEAK Mio sur le disque"
    if [ "$MEASURED" = web ]; then
      [ "$PEAK" -le 1 ] || red "(e) $path : $PEAK Mio écrits par des téléchargements lents"
    else
      [ "$PEAK" -ge 100 ] || red "(e) $path, témoin : la mesure ne voit que $PEAK Mio"
    fi
  done
done
MEASURED=web

# ---------------------------------------------------------------- (f), (i) SC-PROD-213
: > "$TMP/codes"
for _ in $(seq 1 10); do send 203.0.113.70 25-mio "/api/uploads?lent" --limit-rate 1M & done
sleep 4
header() { tr -d '\r' < "$TMP/entetes" | grep -ciF -- "$1" || true; }
refusal() { # origine ou vide
  local opts=()
  [ -z "$1" ] || opts=(-H "Origin: $1")
  curl -s --max-time 30 -D "$TMP/entetes" -X POST -H 'Authorization: Bearer bon' -H 'X-Forwarded-For: 203.0.113.70' \
    ${opts[@]+"${opts[@]}"} --data-binary "@$TMP/2-mio" "$BASE/api/uploads" || true
}
for origin in https://localhost capacitor://localhost; do
  got="$(refusal "$origin")"
  [ "$got" = "$REFUSAL" ] || red "(i) corps du refus : « $got »"
  for want in 'HTTP/1.1 429' 'Content-Type: application/json' 'Retry-After: 5' 'Vary: Origin' \
    "Access-Control-Allow-Origin: $origin" 'Access-Control-Expose-Headers: ETag, Retry-After'; do
    [ "$(header "$want")" = 1 ] || red "(i) « $want » absent ou répété : $(tr '\r\n' '  ' < "$TMP/entetes")"
  done
done
for origin in "" https://ailleurs.test https://localhost.ailleurs.test; do
  got="$(refusal "$origin")"
  [ "$got" = "$REFUSAL" ] || red "(i) origine « $origin » : « $got »"
  [ "$(header 'Access-Control-Allow-Origin')" = 0 ] || red "(i) origine « $origin » admise"
done
mv "$TMP/codes" "$TMP/codes-lents"
: > "$TMP/codes"
send 203.0.113.71 25-mio /api/uploads
[ "$(cat "$TMP/codes")" = 200 ] || red "(f) autre adresse refusée : $(cat "$TMP/codes")"
got="$(curl -s --max-time 10 -H 'X-Forwarded-For: 203.0.113.70' "$BASE/api/boards" || true)"
[ "$got" = gateway ] || red "(f) lecture refusée à l'adresse qui envoie : « $got »"
# Les envois lents ont ouvert leur fichier de codes au départ : ils écrivent dans « codes-lents ».
peak
[ "$(cat "$TMP/codes" "$TMP/codes-lents" | grep -cx 200)" = 11 ] \
  || red "(f) envois lents : $(tally "$TMP/codes-lents")"
echo "(f), (i) joués : autre adresse servie, refus lisible."

# ---------------------------------------------------------------- (g), (h) SC-PROD-213
# mute <adresse> <jeton> <secondes au plus> : annonce 1 Mo, envoie 5 octets, puis se tait ; affiche la durée tenue.
mute() {
  local start="$SECONDS"
  (
    exec 3<> "/dev/tcp/127.0.0.1/$PORT"
    printf 'POST /api/uploads HTTP/1.1\r\nHost: x\r\nX-Forwarded-For: %s\r\nAuthorization: Bearer %s\r\nContent-Length: 1000000\r\n\r\nabcde' "$1" "$2" >&3
    timeout "$3" cat <&3 > /dev/null || true
  )
  echo $((SECONDS - start))
}
for i in $(seq 1 60); do mute "203.0.113.$((80 + i % 6))" faux 4 > /dev/null & done
sleep 1
: > "$TMP/codes"
send 203.0.113.80 2-mio /api/uploads
wait || true
[ "$(cat "$TMP/codes")" = 200 ] || red "(g) places prises par des envois sans jeton valable : $(cat "$TMP/codes")"
held="$(mute 203.0.113.90 bon 100)"
if [ "$held" -lt 55 ] || [ "$held" -gt 75 ]; then red "(h) envoi muet tenu $held s, attendu 60"; fi
echo "(g), (h) joués : envoi muet coupé après $held s."

# ---------------------------------------------------------------- (j) SC-PROD-213
tls=(--http2 -k --resolve "taskora.exemple.test:$TLS_PORT:127.0.0.1")
for _ in $(seq 1 60); do
  got="$(curl -s --max-time 5 "${tls[@]}" -w ' %{http_version}' "https://taskora.exemple.test:$TLS_PORT/api/boards" || true)"
  [ "$got" = 'gateway 2' ] && break
  sleep 0.5
done
[ "$got" = 'gateway 2' ] || red "(j) Caddy ne relaie pas en HTTP/2 : « $got »"
for _ in $(seq 1 40); do
  echo "url = \"https://taskora.exemple.test:$TLS_PORT/api/uploads?delai=12\""
  echo 'output = /dev/null'
done > "$TMP/rafale"
curl -s -Z --parallel-max 40 "${tls[@]}" -X POST -H 'Authorization: Bearer bon' --data-binary "@$TMP/25-mio" --max-time 120 \
  -w '%{http_code}\n' -K "$TMP/rafale" > "$TMP/codes" &
peak
judge "(j) 40 envois de 25 Mio, HTTP/2 par Caddy" 40 10 251

[ "$failures" = 0 ] || fail "$failures contrôle(s) en échec"
echo "TOUS LES CAS OK."
