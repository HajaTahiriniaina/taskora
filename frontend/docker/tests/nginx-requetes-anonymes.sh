#!/usr/bin/env bash
# Image « web » face à un visiteur sans compte (docs/specs/mise-en-production.md, lot 2) :
#   SC-PROD-209  (a) sans jeton, ou avec un jeton refusé, une requête à gros corps reçoit 401 AVANT que son corps
#                soit lu : des envois parallèles n'écrivent rien sur le disque et rien n'atteint le service ;
#                témoin : les mêmes envois avec un bon jeton passent, et la mesure voit leurs fichiers ;
#                (b) corps de moins de 10 000 octets, connexion et inscription : aucun contrôle ajouté ;
#                (c) 401 au corps du contrat, avec les en-têtes CORS de l'application mobile ;
#                (d) service d'identité arrêté : 502 en JSON, sans écrire le corps ;
#   SC-PROD-210  (e) 300 requêtes et 10 envois simultanés par adresse, au-delà 429 en JSON ; un usage normal
#                (600 requêtes d'affilée) passe ; une autre adresse n'est pas touchée ; les fichiers de
#                l'application ne sont jamais comptés ;
#   SC-PROD-211  (f) robots.txt et X-Robots-Tag.
# Usage : nginx-requetes-anonymes.sh <image web> [préfixe des ressources jetables]
# Réseau et conteneurs jetables, supprimés à la fin ; aucune pile compose. Prérequis : docker, curl.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
IMAGE="${1:?usage : $0 <image web> [préfixe]}"
PREFIX="${2:-taskora-anonymes}-$$"
NET="$PREFIX-net"
FAKE_IMAGE="${FAKE_UPSTREAM_IMAGE:-python:3.13-alpine}"
TMP=
fail() {
  echo "ÉCHEC : $*" >&2
  exit 1
}
cleanup() {
  for name in web gateway; do docker rm -f "$PREFIX-$name" > /dev/null 2>&1 || true; done
  docker network rm "$NET" > /dev/null 2>&1 || true
  if [ -n "$TMP" ]; then rm -rf "$TMP"; fi
}
trap cleanup EXIT

TMP="$(mktemp -d)"
chmod 0755 "$TMP"
cp "$ROOT/frontend/docker/tests/fixtures/fake-upstream.py" "$TMP/"
# Adresse du client choisie par le test, comme derrière Caddy (deploy/nginx/real-ip.conf).
printf 'set_real_ip_from 0.0.0.0/0;\nreal_ip_header X-Forwarded-For;\n' > "$TMP/adresse.conf"
chmod 0644 "$TMP"/*
head -c $((40 * 1024 * 1024)) /dev/zero > "$TMP/40-mio"
head -c $((1536 * 1024)) /dev/zero > "$TMP/1-5-mio"
head -c 9999 /dev/zero > "$TMP/petit"

start_gateway() {
  docker run -d --name "$PREFIX-gateway" --network "$NET" --network-alias gateway --network-alias attachment -e NAME=gateway -e PORT=8080 \
    -e JETON=bon -v "$TMP/fake-upstream.py":/fake-upstream.py:ro "$FAKE_IMAGE" python -u /fake-upstream.py > /dev/null
}
docker network create "$NET" > /dev/null
start_gateway
# Les corps mis en tampon vont dans /var/cache/nginx : à part, pour les mesurer (un fichier temporaire de nginx est
# effacé dès son ouverture, « du » ne le voit pas ; « df » oui).
docker run -d --name "$PREFIX-web" --network "$NET" -p 127.0.0.1::80 --tmpfs /var/cache/nginx:size=1500m \
  -v "$TMP/adresse.conf":/etc/nginx/taskora-proxy/adresse.conf:ro "$IMAGE" > /dev/null
PORT="$(docker inspect -f '{{(index (index .NetworkSettings.Ports "80/tcp") 0).HostPort}}' "$PREFIX-web")"
BASE="http://127.0.0.1:$PORT"
for _ in $(seq 1 60); do
  [ "$(curl -s --max-time 5 "$BASE/api/boards" || true)" = gateway ] && break
  sleep 0.5
done
[ "$(curl -s --max-time 5 "$BASE/api/boards" || true)" = gateway ] || {
  docker logs "$PREFIX-web" >&2 || true
  fail "web ne relaie pas à la gateway"
}

disk_kib() { docker exec "$PREFIX-web" df -k /var/cache/nginx | awk 'END { print $3 }'; }
received() { docker logs "$PREFIX-gateway" 2>&1 | grep -cF -- "$1" || true; }
count() { grep -cxF -- "$2" "$1" || true; } # fichier de codes, code

# parallel <nombre> <fichier des codes> <URL> [options de curl…] : envois simultanés, un code par ligne.
parallel() {
  local n="$1" out="$2" url="$3" i
  shift 3
  : > "$out"
  for i in $(seq 1 "$n"); do
    curl -s -o /dev/null -w '%{http_code}\n' --max-time 60 "$@" "$url" >> "$out" &
  done
  PEAK=0
  while [ -n "$(jobs -rp)" ]; do
    i="$(disk_kib)"
    if [ "$i" -gt "$PEAK" ]; then PEAK="$i"; fi
    sleep 0.1
  done
  wait || true
}

# ---------------------------------------------------------------- (a) SC-PROD-209
base_kib="$(disk_kib)"
parallel 4 "$TMP/codes" "$BASE/api/uploads?envoi=temoin&delai=3" -X POST -H 'Authorization: Bearer bon' \
  -H 'X-Forwarded-For: 203.0.113.1' --data-binary "@$TMP/40-mio"
[ "$(count "$TMP/codes" 200)" = 4 ] || fail "(a) témoin : $(sort "$TMP/codes" | uniq -c | tr '\n' ' '), attendu 4 fois 200"
[ $((PEAK - base_kib)) -ge $((140 * 1024)) ] \
  || fail "(a) témoin : la mesure ne voit pas les corps mis en tampon ($((PEAK - base_kib)) Kio)"
echo "(a) témoin : 4 envois de 40 Mio avec un bon jeton, $((PEAK - base_kib)) Kio sur le disque."
sleep 1

for token in "" "Bearer faux"; do
  auth=()
  [ -z "$token" ] || auth=(-H "Authorization: $token")
  # Débit borné : sans le contrôle préalable, les corps s'accumuleraient sur le disque pendant l'envoi.
  parallel 30 "$TMP/codes" "$BASE/api/uploads?envoi=anonyme" -X POST ${auth[@]+"${auth[@]}"} --limit-rate 20M \
    -H 'X-Forwarded-For: 203.0.113.2' --data-binary "@$TMP/40-mio"
  [ "$(count "$TMP/codes" 401)" = 30 ] \
    || fail "(a) jeton « $token » : $(sort "$TMP/codes" | uniq -c | tr '\n' ' '), attendu 30 fois 401"
  [ $((PEAK - base_kib)) -lt 1024 ] || fail "(a) jeton « $token » : $((PEAK - base_kib)) Kio écrits sur le disque"
  echo "(a) jeton « $token » : 30 envois de 40 Mio refusés, $((PEAK - base_kib)) Kio sur le disque."
done
[ "$(received envoi=anonyme)" = 0 ] || fail "(a) un envoi refusé a atteint le service"

n=0
for entry in "/api/uploads 40-mio" "/api/cards/1/attachments 40-mio" "/api/attachments/1 40-mio" \
  "/api/attachments/1/content 1-5-mio" "/api/attachments/1/preview 1-5-mio" "/api/import/trello 1-5-mio" \
  "/api/import/trello/check 1-5-mio" "/api/boards 1-5-mio" "/api/cards/1/comments 1-5-mio" \
  "/api/boards/1/trello-files 1-5-mio" "/api/push/subscriptions 1-5-mio" "/api/inconnu 1-5-mio" \
  "/uploads/a.png 1-5-mio"; do
  path="${entry% *}" file="$TMP/${entry#* }"
  for method in POST GET; do
    for mode in taille chunked; do
      opts=()
      [ "$mode" = taille ] || opts=(-H 'Transfer-Encoding: chunked')
      got="$(curl -s -o /dev/null -w '%{http_code}' --max-time 30 -X "$method" ${opts[@]+"${opts[@]}"} \
        -H 'X-Forwarded-For: 203.0.113.3' --data-binary "@$file" "$BASE$path?envoi=route" || true)"
      [ "$got" = 401 ] || fail "(a) $method $path ($mode) sans jeton → $got, attendu 401"
      n=$((n + 1))
    done
  done
done
[ "$(received envoi=route)" = 0 ] || fail "(a) un envoi refusé a atteint le service"
echo "(a) OK : $n envois sans jeton refusés sur toutes les routes, rien n'atteint le service."

# ---------------------------------------------------------------- (b) SC-PROD-209
before="$(received 'GET /api/me')"
for path in /api/uploads /api/boards /api/auth/login; do
  got="$(curl -s --max-time 10 -X POST --data-binary "@$TMP/petit" "$BASE$path" || true)"
  [ "$got" = gateway ] || fail "(b) petit corps sur $path → « $got »"
done
for path in /api/auth/login /api/auth/register; do
  got="$(head -c 60000 /dev/zero | curl -s --max-time 10 -X POST --data-binary @- "$BASE$path" || true)"
  [ "$got" = gateway ] || fail "(b) $path, 60 000 octets sans jeton → « $got »"
done
got="$(curl -s --max-time 10 -H 'Authorization: Bearer faux' "$BASE/api/boards" || true)"
[ "$got" = gateway ] || fail "(b) lecture sans corps → « $got »"
[ "$(received 'GET /api/me')" = "$before" ] || fail "(b) contrôle du jeton ajouté à une requête sans gros corps"
echo "(b) OK : petits corps, lectures, connexion et inscription sans contrôle ajouté."

# ---------------------------------------------------------------- (c) SC-PROD-209
refusal() { # options de curl… : corps du 401 ; en-têtes dans $TMP/entetes
  curl -s --max-time 30 -D "$TMP/entetes" -X POST --data-binary "@$TMP/1-5-mio" "$@" "$BASE/api/uploads" || true
}
header() { tr -d '\r' < "$TMP/entetes" | grep -ciF -- "$1" || true; }
got="$(refusal)"
[ "$got" = '{"code":401,"message":"JWT Token not found"}' ] || fail "(c) sans jeton : « $got »"
[ "$(header 'Access-Control-Allow-Origin')" = 0 ] || fail "(c) en-tête CORS sans origine"
got="$(refusal -H 'Authorization: Bearer faux' -H 'Origin: https://localhost')"
[ "$got" = '{"code":401,"message":"Invalid JWT Token"}' ] || fail "(c) jeton refusé : « $got »"
for want in 'HTTP/1.1 401' 'Content-Type: application/json' 'WWW-Authenticate: Bearer' \
  'Cache-Control: no-cache, private' 'X-Content-Type-Options: nosniff' 'Vary: Origin' \
  'Access-Control-Allow-Origin: https://localhost'; do
  [ "$(header "$want")" = 1 ] || fail "(c) en-tête « $want » absent ou répété : $(tr '\r\n' '  ' < "$TMP/entetes")"
done
echo "(c) OK : 401 du contrat, lisible par l'application mobile."

# ---------------------------------------------------------------- (e) SC-PROD-210
# Usage normal : un grand tableau, plusieurs personnes derrière la même adresse.
for _ in $(seq 1 600); do echo "url = \"$BASE/api/attachments/1/content\""; echo 'output = /dev/null'; done > "$TMP/rafale"
curl -s -Z --parallel-max 100 -w '%{http_code}\n' -H 'X-Forwarded-For: 203.0.113.10' -K "$TMP/rafale" > "$TMP/codes" || true
[ "$(count "$TMP/codes" 200)" = 600 ] || fail "(e) 600 requêtes d'affilée : $(sort "$TMP/codes" | uniq -c | tr '\n' ' ')"

# Débit : au-delà de la réserve de 1000.
for _ in $(seq 1 3000); do echo "url = \"$BASE/api/boards\""; echo 'output = /dev/null'; done > "$TMP/rafale"
start="$SECONDS"
curl -s -Z --parallel-max 100 -w '%{http_code}\n' -H 'X-Forwarded-For: 203.0.113.11' -K "$TMP/rafale" > "$TMP/codes" || true
passed="$(count "$TMP/codes" 200)" refused="$(count "$TMP/codes" 429)" elapsed=$((SECONDS - start + 1))
if [ $((passed + refused)) != 3000 ] || [ "$passed" -lt 1000 ] || [ "$passed" -gt $((1001 + 50 * elapsed)) ]; then
  fail "(e) débit : $passed passées et $refused refusées sur 3000 en $elapsed s"
fi
[ "$refused" -gt 0 ] || fail "(e) débit : aucune requête refusée"
got="$(curl -s --max-time 10 -H 'X-Forwarded-For: 203.0.113.12' "$BASE/api/boards" || true)"
[ "$got" = gateway ] || fail "(e) une autre adresse est touchée : « $got »"
echo "(e) débit : $passed passées, $refused refusées (429) sur 3000 en $elapsed s ; autre adresse servie."

# Simultanées : 300 par adresse. L'amont attend 12 s ; trois vagues occupent les places, la quatrième est refusée.
waves=()
for wave in 1 2 3 4; do
  for i in $(seq 1 100); do echo "url = \"$BASE/api/boards?delai=12&n=$wave-$i\""; echo 'output = /dev/null'; done \
    > "$TMP/vague-$wave"
  curl -s -Z --parallel-immediate --parallel-max 100 -w '%{http_code}\n' -H 'X-Forwarded-For: 203.0.113.13' \
    -K "$TMP/vague-$wave" > "$TMP/codes-$wave" &
  waves+=("$!")
  sleep 1
done
curl -s --max-time 10 -D "$TMP/entetes" -H 'X-Forwarded-For: 203.0.113.13' "$BASE/api/x.png" > "$TMP/refus" || true
static="$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 -H 'X-Forwarded-For: 203.0.113.13' "$BASE/" || true)"
other="$(curl -s --max-time 10 -H 'X-Forwarded-For: 203.0.113.14' "$BASE/api/boards" || true)"
wait "${waves[@]}" || true
[ "$(cat "$TMP"/codes-[123] | grep -cx 200)" = 300 ] \
  || fail "(e) 300 requêtes simultanées : $(cat "$TMP"/codes-[123] | sort | uniq -c | tr '\n' ' ')"
[ "$(count "$TMP/codes-4" 429)" = 100 ] \
  || fail "(e) 100 requêtes de plus : $(sort "$TMP/codes-4" | uniq -c | tr '\n' ' '), attendu 100 fois 429"
[ "$(cat "$TMP/refus")" = '{"error":"Trop de requêtes. Réessayez dans quelques secondes."}' ] \
  || fail "(e) corps du 429 : « $(cat "$TMP/refus") »"
for want in 'HTTP/1.1 429' 'Content-Type: application/json' 'Retry-After: 5'; do
  [ "$(header "$want")" = 1 ] || fail "(e) 429 sans « $want » : $(tr '\r\n' '  ' < "$TMP/entetes")"
done
[ "$static" = 200 ] || fail "(e) page de l'application comptée dans la limite : $static"
[ "$other" = gateway ] || fail "(e) une autre adresse est touchée : « $other »"
echo "(e) OK : au-delà de 300 requêtes simultanées, 429 en JSON ; application et autre adresse servies."

# Gros corps : 10 envois simultanés par adresse (disque et partage : nginx-gros-envois.sh).
parallel 110 "$TMP/codes" "$BASE/api/uploads?delai=8" -X POST -H 'Authorization: Bearer bon' \
  -H 'X-Forwarded-For: 203.0.113.15' --data-binary "@$TMP/1-5-mio"
if [ "$(count "$TMP/codes" 200)" -lt 10 ] || [ $(($(count "$TMP/codes" 200) + $(count "$TMP/codes" 429))) != 110 ] \
  || [ "$(count "$TMP/codes" 429)" = 0 ]; then
  fail "(e) 110 envois simultanés : $(sort "$TMP/codes" | uniq -c | tr '\n' ' ')"
fi
echo "(e) OK : 110 envois simultanés, $(count "$TMP/codes" 200) acceptés, $(count "$TMP/codes" 429) refusés."

# ---------------------------------------------------------------- (f) SC-PROD-211
got="$(curl -s --max-time 10 -D "$TMP/entetes" "$BASE/robots.txt" || true)"
[ "$(grep -v '^#' <<< "$got")" = $'User-agent: *\nDisallow: /' ] || fail "(f) robots.txt : « $(head -c 80 <<< "$got") »"
[ "$(header 'Content-Type: text/plain')" = 1 ] || fail "(f) robots.txt n'est pas du texte"
for path in / /robots.txt /boards/1 /manifest.webmanifest /favicon.svg /uploads/a.png; do
  curl -s --max-time 10 -D "$TMP/entetes" -o /dev/null "$BASE$path" || true
  [ "$(header 'X-Robots-Tag: noindex, nofollow')" = 1 ] || fail "(f) $path sans X-Robots-Tag"
done
echo "(f) OK : robots.txt interdit tout, X-Robots-Tag sur l'application et les fichiers."

# ---------------------------------------------------------------- (d) SC-PROD-209
docker rm -f "$PREFIX-gateway" > /dev/null
got="$(curl -s -w ' %{http_code}' --max-time 30 -X POST -H 'Authorization: Bearer bon' -H 'X-Forwarded-For: 203.0.113.20' \
  --data-binary "@$TMP/40-mio" "$BASE/api/uploads" || true)"
[ "$got" = '{"error":"Erreur interne du serveur."} 502' ] || fail "(d) gateway arrêtée : « $got »"
echo "(d) OK : contrôle du jeton impossible, 502 en JSON."
echo "TOUS LES CAS OK."
