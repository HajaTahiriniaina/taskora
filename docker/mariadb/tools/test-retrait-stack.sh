#!/usr/bin/env bash
# Taskora — lot R1a sur la pile compose réelle (SC-RETRAIT-002 partiel, 003, 005). RÉSERVÉ À LA CI : la pile
# porte les noms de projet « retrait-ancien » et « retrait-neuf », sur des ports usuels.
#
#   1. volume existant vide, puis rempli : ajouter 05-taskora-schema.sql n'y change rien (schéma, données,
#      droits), db-init compris ; rejeu à la main = échec sans changement ; jwt-keys ne touche pas la paire ;
#   2. volumes neufs : jwt-keys crée la paire, 05 crée les tables avant Doctrine, `api` n'applique aucune
#      migration, schéma et droits identiques à ceux de la pile sans 05 ; jetons croisés Symfony et identity.
# Aucun secret n'est affiché.
set -euo pipefail

[ "${CI:-}" = true ] || { echo "test-retrait-stack : réservé à la CI (CI=true)" >&2; exit 2; }
cd "$(dirname "$0")/../../.."

work=$(mktemp -d)
for name in DB_PASSWORD DB_ROOT_PASSWORD APP_SECRET JWT_PASSPHRASE INTERNAL_API_SECRET IDENTITY_DB_PASSWORD \
  BOARD_DB_PASSWORD ATTACHMENT_DB_PASSWORD NOTIFICATION_DB_PASSWORD IMPORT_DB_PASSWORD; do
  export "$name=$(openssl rand -hex 24)"
done
export BOARD_GRANT_COMMENT_FILES=on BOARD_GRANT_TRELLO_IMPORT=on ATTACHMENT_GRANT_TRELLO_FILES=on

# « Avant » : initdb.d tel qu'il est sans ce lot (10 seulement).
mkdir "$work/initdb-avant"
cp -p docker/mariadb/initdb.d/10-taskora-init.sh "$work/initdb-avant/"
cat >"$work/avant.yml" <<EOF
services:
  database:
    volumes:
      - $work/initdb-avant:/docker-entrypoint-initdb.d:ro
EOF

base=(-f docker-compose.yml -f docker-compose.identity-dev.yml -f docker/attachment-init/jwt-keys.compose.yml --profile identity)
project=retrait-ancien
dc() { docker compose -p "$project" "${base[@]}" "$@"; }
dc_avant() { docker compose -p "$project" "${base[@]:0:6}" -f "$work/avant.yml" --profile identity "$@"; }

trap 'code=$?; if [ "$code" != 0 ]; then dc ps -a || true; fi; exit $code' EXIT
log() { echo "test-retrait-stack : $*"; }
fail() { echo "::error::$*"; exit 1; }

wait_healthy() { # service
  local deadline=$((SECONDS + 600)) state
  while :; do
    state=$(docker inspect -f '{{.State.Health.Status}}' "$(dc ps -q "$1")" 2>/dev/null || true)
    [ "$state" = healthy ] && return 0
    [ "$SECONDS" -lt "$deadline" ] || fail "$1 n'est pas prêt après 10 min"
    sleep 3
  done
}
# shellcheck disable=SC2016 # variables développées dans le conteneur
sql() { dc exec -T database sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -uroot --batch --skip-column-names "$MARIADB_DATABASE"'; }
table_count() { echo "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE();" | sql; }
schema() {
  # shellcheck disable=SC2016
  dc exec -T database sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb-dump -uroot --no-data --skip-comments "$MARIADB_DATABASE"' |
    sed -E 's/ AUTO_INCREMENT=[0-9]+//'
}
content() {
  # shellcheck disable=SC2016
  dc exec -T database sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb-dump -uroot --skip-comments --order-by-primary --skip-extended-insert "$MARIADB_DATABASE"'
}
grants() {
  local account
  for account in identity board attachment notification import taskora; do
    echo "== $account"
    echo "SHOW GRANTS FOR '$account'@'%';" | sql | sed -E "s/ IDENTIFIED BY PASSWORD '[^']*'//" | LC_ALL=C sort
  done
}
versions() { echo "SELECT version FROM doctrine_migration_versions ORDER BY version;" | sql; }
executed() { echo "SELECT COUNT(*) FROM doctrine_migration_versions WHERE executed_at IS NOT NULL OR execution_time IS NOT NULL;" | sql; }
keys() { dc run --rm --no-deps -T --entrypoint sh jwt-keys -c 'cd /jwt-keys && sha256sum private.pem public.pem && ls -ln'; }
same() { diff -u "$1" "$2" || fail "$3"; }

replay_must_fail() {
  content >"$work/replay.before"
  local code=0
  # shellcheck disable=SC2016
  dc exec -T database sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -uroot "$MARIADB_DATABASE" < /docker-entrypoint-initdb.d/05-taskora-schema.sql' \
    >"$work/replay.log" 2>&1 || code=$?
  [ "$code" != 0 ] || fail "05-taskora-schema.sql rejoué sur une base remplie : succès"
  grep 'ERROR 1050' "$work/replay.log" >/dev/null || { cat "$work/replay.log"; fail "rejeu : échec pour une autre raison"; }
  content >"$work/replay.after"
  same "$work/replay.before" "$work/replay.after" "le rejeu a modifié la base"
  log "rejeu sur base remplie : refusé (ERROR 1050), base inchangée"
}

log "construction des images"
dc build api identity web jwt-keys

log "1. volume existant : initialisé sans 05"
dc_avant up -d database
wait_healthy database
[ "$(table_count)" = 0 ] || fail "volume sans 05 : tables inattendues"
dc up -d database # même volume, initdb.d de ce lot (conteneur recréé)
wait_healthy database
[ "$(table_count)" = 0 ] || fail "05 a été exécuté sur un volume existant"

dc up -d api web
wait_healthy api
curl -fsS -o "$work/account.json" -H 'Content-Type: application/json' \
  --data '{"name":"Recette","email":"recette@exemple.test","password":"recette-motdepasse-1"}' \
  http://127.0.0.1:8081/api/auth/register
printf 'header = "Authorization: Bearer %s"\n' "$(jq -er .token "$work/account.json")" >"$work/auth"
curl -fsS -o /dev/null -K "$work/auth" -H 'Content-Type: application/json' --data '{"title":"Recette"}' \
  http://127.0.0.1:8081/api/boards
dc run --rm --no-deps -T db-init
schema >"$work/ancien.schema"
content >"$work/ancien.content"
grants >"$work/ancien.grants"
versions >"$work/ancien.versions"
keys >"$work/ancien.keys"
[ "$(wc -l <"$work/ancien.versions" | tr -d ' ')" = 13 ] || fail "pile de référence : 13 versions attendues"

log "volume rempli : redémarrage de database, api et db-init avec 05 présent"
dc up -d --force-recreate database api
wait_healthy database
wait_healthy api
dc run --rm --no-deps -T db-init
dc logs --no-color database >"$work/database.log"
if grep -F '05-taskora-schema' "$work/database.log" >/dev/null; then fail "05 joué par le conteneur d'un volume existant"; fi
content >"$work/again.content"
grants >"$work/again.grants"
same "$work/ancien.content" "$work/again.content" "base existante modifiée"
same "$work/ancien.grants" "$work/again.grants" "droits modifiés"
replay_must_fail

dc run --rm --no-deps -T jwt-keys >"$work/jwt-ancien.log" 2>&1
keys >"$work/again.keys"
same "$work/ancien.keys" "$work/again.keys" "jwt-keys a modifié la paire créée par Symfony"
log "volume existant : schéma, données, droits et clés inchangés"
dc down # sans -v

log "2. volumes neufs : jwt-keys, puis la pile"
project=retrait-neuf
dc run --rm --no-deps -T jwt-keys >"$work/jwt-neuf.log" 2>&1 || { cat "$work/jwt-neuf.log"; fail "jwt-keys a échoué"; }
keys >"$work/neuf.keys"
dc up -d database
wait_healthy database
[ "$(table_count)" = 20 ] || fail "volume neuf : 20 tables attendues avant api"
versions >"$work/neuf.versions"
same "$work/ancien.versions" "$work/neuf.versions" "versions différentes avant api"
[ "$(executed)" = 0 ] || fail "versions déjà horodatées avant api"

dc up -d api identity web
wait_healthy api
wait_healthy identity # identity ne démarre que si LexikKeyLoader lit la paire
dc exec -T api php bin/console doctrine:migrations:up-to-date
[ "$(executed)" = 0 ] || fail "Doctrine a exécuté une migration sur la base créée par 05"
versions >"$work/neuf.versions"
schema >"$work/neuf.schema"
grants >"$work/neuf.grants"
same "$work/ancien.versions" "$work/neuf.versions" "versions différentes après api"
same "$work/ancien.schema" "$work/neuf.schema" "schéma différent de la pile sans 05"
same "$work/ancien.grants" "$work/neuf.grants" "droits différents de la pile sans 05"
keys >"$work/again.keys"
same "$work/neuf.keys" "$work/again.keys" "api a remplacé la paire de jwt-keys"

account='{"name":"Neuf","email":"neuf@exemple.test","password":"recette-motdepasse-1"}'
curl -fsS -o "$work/identity.json" -H 'Content-Type: application/json' --data "$account" \
  http://127.0.0.1:8082/api/auth/register
printf 'header = "Authorization: Bearer %s"\n' "$(jq -er .token "$work/identity.json")" >"$work/auth"
curl -fsS -o /dev/null -K "$work/auth" http://127.0.0.1:8081/api/me || fail "jeton d'identity refusé par Symfony"
curl -fsS -o "$work/symfony.json" -H 'Content-Type: application/json' \
  --data '{"email":"neuf@exemple.test","password":"recette-motdepasse-1"}' http://127.0.0.1:8081/api/auth/login ||
  fail "Symfony ne signe pas avec la clé de jwt-keys"
printf 'header = "Authorization: Bearer %s"\n' "$(jq -er .token "$work/symfony.json")" >"$work/auth"
curl -fsS -o /dev/null -K "$work/auth" http://127.0.0.1:8082/api/me || fail "jeton de Symfony refusé par identity"
log "paire de jwt-keys lue par identity et par Symfony (jetons croisés acceptés)"
replay_must_fail

dc logs --no-color >"$work/stack.log" 2>&1
for f in stack.log jwt-ancien.log jwt-neuf.log; do
  if grep -F -e "$JWT_PASSPHRASE" "$work/$f" >/dev/null; then fail "phrase JWT présente dans $f"; fi
done
dc down
log "OK"
