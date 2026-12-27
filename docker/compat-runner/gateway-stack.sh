#!/usr/bin/env bash
# shellcheck disable=SC2034,SC2086 # variables lues par les scripts appelants ; $COMPOSE découpé
# Pile jetable des mesures de la gateway (SC-GW-022, 023). À inclure (« . ») par gateway-latency.sh et
# gateway-memory.sh, depuis la racine du dépôt. Créée et détruite (« down -v ») sur CE projet seulement :
# « taskora » et tout projet qui a déjà des conteneurs sont refusés. Aucun .env lu, secrets éphémères
# générés ici, jamais affichés ni passés en argument.
set -euo pipefail

PROJECT="${PROJECT:-taskora-ci-gateway-mesure-$$}"
WEB_PORT="${WEB_PORT:-18095}"

fail() {
  echo "ÉCHEC : $*" >&2
  exit 1
}

[ "$PROJECT" != taskora ] || fail "PROJECT=taskora refusé : ces mesures exigent une pile jetable"
[ "$WEB_PORT" != 8080 ] || fail "port 8080 refusé (pile en service)"
[ -f docker-compose.yml ] || fail "à lancer depuis la racine du dépôt"
[ ! -e .env ] && [ ! -e backend/.env ] || fail "fichier .env présent : lancer depuis un dépôt propre (CI)"
for tool in docker curl jq openssl awk; do command -v "$tool" > /dev/null || fail "$tool introuvable"; done
[ -z "$(docker ps -aq --filter "label=com.docker.compose.project=$PROJECT")" ] \
  || fail "le projet $PROJECT a déjà des conteneurs"

for name in JWT_PASSPHRASE INTERNAL_API_SECRET INTERNAL_SECRET_IDENTITY_TO_BOARD INTERNAL_SECRET_BOARD_TO_SYMFONY \
  INTERNAL_SECRET_BOARD_TO_ATTACHMENT INTERNAL_SECRET_BOARD_TO_NOTIFICATION IDENTITY_DB_PASSWORD BOARD_DB_PASSWORD \
  ATTACHMENT_DB_PASSWORD NOTIFICATION_DB_PASSWORD DB_PASSWORD DB_ROOT_PASSWORD APP_SECRET; do
  value="$(openssl rand -hex 32)"
  if [ -n "${GITHUB_ACTIONS:-}" ]; then echo "::add-mask::$value"; fi
  export "$name=$value"
done
export WEB_BIND=127.0.0.1 WEB_PORT API_BIND=127.0.0.1 DB_BIND=127.0.0.1
export API_PORT="$((WEB_PORT + 1))" DB_PORT="$((WEB_PORT + 2))"
export IDENTITY_UPSTREAM=identity:8080 TRASH_PURGE_OWNER=board
export BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 BOARD_T3_UPSTREAM=board:8080
export BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080
export ATTACHMENT_T1_UPSTREAM=attachment:8080 ATTACHMENT_T2_UPSTREAM=attachment:8080
export ATTACHMENT_T3_UPSTREAM=attachment:8080 ATTACHMENT_T4_UPSTREAM=attachment:8080
export NOTIFICATION_T1_UPSTREAM=notification:8080 NOTIFICATION_T2_UPSTREAM=notification:8080
export NOTIFICATION_T3_UPSTREAM=notification:8080
export NOTIFICATION_INTERNAL_URL=http://web:8088 STORAGE_INTERNAL_URL=http://web:8088
export API_GATEWAY_UPSTREAM=legacy GATEWAY_LOGIN_LIMIT=off

COMPOSE="docker compose --env-file /dev/null -p $PROJECT -f docker-compose.yml -f docker-compose.attachment-local.yml"
COMPOSE="$COMPOSE ${EXTRA_COMPOSE_FILES:-} --profile identity --profile board --profile attachment --profile notification --profile gateway"
BASE="http://127.0.0.1:$WEB_PORT"

work="$(mktemp -d)"
cleanup() {
  local pids
  pids="$(jobs -p)"
  if [ -n "$pids" ]; then kill $pids 2> /dev/null || true; fi
  $COMPOSE down -v --remove-orphans > /dev/null 2>&1 || true
  rm -rf "$work"
}

stack_up() {
  trap cleanup EXIT
  $COMPOSE up -d --build --wait --wait-timeout 900 database api identity board attachment notification converter gateway web
  local deadline=$((SECONDS + 180))
  until curl -fs -o /dev/null "$BASE/api/health"; do
    [ "$SECONDS" -lt "$deadline" ] || fail "web non prêt"
    sleep 2
  done
  # shellcheck disable=SC2016 # la variable est développée dans le conteneur
  $COMPOSE exec -T database sh -c 'mariadb -uroot -p"$MARIADB_ROOT_PASSWORD" identity -e "ALTER TABLE user_account AUTO_INCREMENT = 1000000"'
}

upstream() { # valeur de API_GATEWAY_UPSTREAM : commute, relit, laisse 5 s à la gateway
  $COMPOSE exec -T web taskora-upstream set "API_GATEWAY_UPSTREAM=$1" > /dev/null
  local seen # lu en entier d'abord : un tube vers « grep -q » coupe « show » (SIGPIPE, pipefail)
  seen="$($COMPOSE exec -T web taskora-upstream show)" || fail "lecture des amonts de web impossible"
  grep -qx "API_GATEWAY_UPSTREAM=$1" <<< "$seen" || fail "API_GATEWAY_UPSTREAM=$1 non effectif"
  sleep 5
}

api() { curl -fsS --max-time 60 -K "$work/auth" "$@"; }

# Compte, tableau, liste, carte et pièce jointe synthétiques ; renseigne board_id, list_id, card_id.
seed() {
  local account registered
  account="$(jq -nc --arg pw "$(openssl rand -hex 20)" '{email: "gw-mesure@exemple.test", name: "Mesure GW", password: $pw}')"
  registered="$(curl -fsS -H 'Content-Type: application/json' --data @- "$BASE/api/auth/register" <<< "$account")"
  (umask 077 && printf 'header = "Authorization: Bearer %s"\n' "$(jq -r .token <<< "$registered")" > "$work/auth")
  board_id="$(api -H 'Content-Type: application/json' --data '{"title":"Mesure"}' "$BASE/api/boards" | jq -er .id)"
  list_id="$(api -H 'Content-Type: application/json' --data '{"title":"Liste"}' "$BASE/api/boards/$board_id/lists" | jq -er .id)"
  card_id="$(api -H 'Content-Type: application/json' --data '{"title":"Carte"}' "$BASE/api/lists/$list_id/cards" | jq -er .id)"
  printf 'mesure' > "$work/petit.txt"
  api -o /dev/null -F "file=@$work/petit.txt;type=text/plain" "$BASE/api/cards/$card_id/attachments"
}
