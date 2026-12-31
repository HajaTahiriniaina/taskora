#!/usr/bin/env bash
# SC-PROD-202 à 206 sur une pile de production JETABLE déjà démarrée (CI seulement) :
# ports réellement publiés, HSTS et en-têtes à travers Caddy, legal.json, adresse réelle du client,
# limites de connexion, journaux. Lancé depuis la racine du dépôt, avec son .env jetable.
set -euo pipefail

[ "${CI:-}" = true ] || { echo "stack-check.sh : réservé à la CI" >&2; exit 1; }
PROJECT="$(sed -n 's/^COMPOSE_PROJECT_NAME=//p' .env)"
[ -n "$PROJECT" ] && [ "$PROJECT" != taskora ] || { echo "projet jetable exigé" >&2; exit 1; }

DOMAIN=taskora.exemple.test
CADDY=10.213.80.2
CURL_IMAGE=curlimages/curl@sha256:7e4453d5b75226300a567e6b7b865d8c0da503d1550bbf5cd57849d69c8d9d4c
# Version en service (deploy/taskora.sh), exigée par docker-compose.images.yml.
TASKORA_SHA="$(cat var/courant)"
export TASKORA_SHA
work="$(mktemp -d)"
trap 'rm -rf "${work:?}"' EXIT

fail=0
bad() {
  echo "::error::$1"
  fail=1
}
check() { # libellé, obtenu, attendu
  if [ "$2" = "$3" ]; then echo "OK : $1"; else bad "$1 : « $2 », attendu « $3 »"; fi
}

# Depuis l'hôte, par les ports publiés.
host() { curl -sk --max-time 20 --resolve "$DOMAIN:443:127.0.0.1" --resolve "$DOMAIN:80:127.0.0.1" "$@"; }
# Depuis un client d'adresse connue, voisin de Caddy : from <dernier octet> <arguments de curl>.
from() {
  local ip="10.213.80.$1"
  shift
  docker run --rm --network "${PROJECT}_edge" --ip "$ip" "$CURL_IMAGE" \
    -sk --max-time 20 --resolve "$DOMAIN:443:$CADDY" "$@"
}

echo "--- ports publiés (SC-PROD-202)"
published="$(docker ps --filter "label=com.docker.compose.project=$PROJECT" --format '{{.Ports}}' \
  | grep -oE ':[0-9]+->' | tr -cd '0-9\n' | sort -un | tr '\n' ' ')"
check "ports publiés par la pile" "$published" "80 443 "
for port in 3307 8080 8088 9000; do
  if curl -s -o /dev/null --max-time 3 "http://127.0.0.1:$port/"; then bad "le port $port répond sur l'hôte"; fi
done

echo "--- HTTPS, en-têtes et legal.json (SC-PROD-205)"
check "HTTP redirigé vers HTTPS" "$(host -o /dev/null -w '%{http_code}' "http://$DOMAIN/")" 308
host -D "$work/headers" -o /dev/null "https://$DOMAIN/"
grep -qi '^strict-transport-security: max-age=31536000' "$work/headers" && echo "OK : HSTS" || bad "HSTS absent"
grep -qi '^content-security-policy: default-src' "$work/headers" && echo "OK : CSP" || bad "CSP absente"
check "API à travers Caddy" "$(host -o /dev/null -w '%{http_code}' "https://$DOMAIN/api/health")" 200
check "/internal/ fermé" "$(host -o /dev/null -w '%{http_code}' "https://$DOMAIN/internal/notifications")" 404
host -D "$work/headers" -o "$work/legal.json" "https://$DOMAIN/legal.json"
cmp -s legal.json "$work/legal.json" && echo "OK : legal.json servi" || bad "legal.json servi différent du fichier"
grep -qi '^cache-control: no-cache' "$work/headers" || bad "legal.json sans « Cache-Control: no-cache »"
if docker compose exec -T web sh -c 'echo x >> /usr/share/nginx/html/legal.json' 2> /dev/null; then
  bad "legal.json inscriptible depuis web"
fi

echo "--- limites de connexion (SC-PROD-203 et 204)"
seen="$(docker compose exec -T web taskora-upstream show)"
printf '%s\n' "$seen"
case "$seen" in *GATEWAY_LOGIN_LIMIT=on*) echo "OK : limite activée" ;; *) bad "limite de connexion coupée" ;; esac
sleep 5 # la gateway relit le fichier d'amonts en 2 s

from 4 -o /dev/null -H 'X-Forwarded-For: 203.0.113.9' -H 'X-Real-IP: 203.0.113.10' \
  "https://$DOMAIN/api/health?marqueur=adresse"
host -o /dev/null -H 'X-Forwarded-For: 203.0.113.11' -H 'X-Real-IP: 203.0.113.12' \
  "https://$DOMAIN/api/health?marqueur=publie"
sleep 1
docker compose logs --no-color --no-log-prefix web > "$work/web.log" 2>&1
line="$(grep 'marqueur=adresse' "$work/web.log" | head -n 1 || true)"
check "nginx voit l'adresse réelle du client" "${line%% *}" 10.213.80.4
line="$(grep 'marqueur=publie' "$work/web.log" | head -n 1 || true)"
case "${line%% *}" in
  '' | 203.0.113.* | "$CADDY") bad "adresse vue par le port publié : « ${line%% *} »" ;;
  *) echo "OK : adresse vue par le port publié : ${line%% *}" ;;
esac

login() { # client, e-mail, en-tête forgé (dernier octet)
  from "$1" -o /dev/null -w '%{http_code}' -H 'Content-Type: application/json' \
    -H "X-Forwarded-For: 203.0.113.$3" -H "X-Real-IP: 203.0.113.$3" \
    -d "{\"email\":\"$2\",\"password\":\"mot-de-passe-faux\"}" "https://$DOMAIN/api/auth/login"
}

# Par IP (15 en CI) : des e-mails tous différents et une adresse forgée différente à chaque essai.
codes=""
for i in $(seq 1 15); do codes="$codes$(login 4 "inconnu$i@exemple.test" "$i") "; done
check "15 échecs depuis une adresse" "$codes" "401 401 401 401 401 401 401 401 401 401 401 401 401 401 401 "
check "16e essai : limite par IP, en-têtes forgés sans effet" "$(login 4 inconnu16@exemple.test 200)" 429
check "une autre adresse n'est pas bloquée" "$(login 5 autre@exemple.test 201)" 401

# Par e-mail (10).
codes=""
for i in $(seq 1 10); do codes="$codes$(login 5 cible@exemple.test "$i") "; done
check "10 échecs sur un e-mail" "$codes" "401 401 401 401 401 401 401 401 401 401 "
check "11e essai : limite par e-mail" "$(login 5 cible@exemple.test 1)" 429
check "limite par e-mail depuis une autre adresse" "$(login 6 cible@exemple.test 1)" 429

echo "--- journaux (SC-PROD-206)"
password="$(openssl rand -hex 16)"
echo "::add-mask::$password"
email="journal-$(openssl rand -hex 4)@exemple.test"
token="$(from 6 -H 'Content-Type: application/json' \
  -d "{\"email\":\"$email\",\"name\":\"Journal\",\"password\":\"$password\"}" \
  "https://$DOMAIN/api/auth/register" | jq -r '.token // empty')"
if [ -z "$token" ]; then
  bad "inscription impossible"
else
  echo "::add-mask::$token"
  check "session ouverte" "$(from 6 -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $token" "https://$DOMAIN/api/me")" 200
  docker compose logs --no-color > "$work/all.log" 2>&1
  grep -qF -- "$token" "$work/all.log" && bad "jeton dans les journaux" || echo "OK : aucun jeton"
  grep -qF -- "$password" "$work/all.log" && bad "mot de passe dans les journaux" || echo "OK : aucun mot de passe"
  while IFS='=' read -r name value; do
    case "$name" in
      *PASSWORD | *PASSPHRASE | *SECRET*)
        if grep -qF -- "$value" "$work/all.log"; then bad "$name dans les journaux"; fi
        ;;
    esac
  done < .env
fi

for id in $(docker ps -aq --filter "label=com.docker.compose.project=$PROJECT"); do
  info="$(docker inspect -f '{{.Name}} {{.HostConfig.Memory}} {{.HostConfig.LogConfig.Type}} {{index .HostConfig.LogConfig.Config "max-size"}} {{index .HostConfig.LogConfig.Config "max-file"}}' "$id")"
  read -r name memory driver size files <<< "$info"
  [ "$memory" -gt 0 ] && [ "$driver" = json-file ] && [ -n "$size" ] && [ -n "$files" ] \
    || bad "limites absentes du conteneur : $info"
done

exit "$fail"
