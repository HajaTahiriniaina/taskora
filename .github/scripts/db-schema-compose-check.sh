#!/usr/bin/env bash
# SC-PROD-403 et 404, partie statique : service « db-schema » sur « docker compose config », sans construction ni
# démarrage, plus son Dockerfile. Valeurs de contrôle posées ici, aucun .env lu, aucun secret réel.
# Usage (depuis la racine du dépôt) : .github/scripts/db-schema-compose-check.sh [surcouche.yml…]
# (les surcouches ne servent qu'aux mutations de la CI).
set -euo pipefail

files=(-f docker-compose.yml)
for f in "$@"; do files+=(-f "$f"); done
DC=(docker compose --env-file /dev/null -p taskora-ci-dbschema-cfg "${files[@]}")
ALL=(--profile identity --profile board --profile attachment --profile notification --profile import --profile gateway)
errors=0
checks=0
note() { if [ -n "${GITHUB_ACTIONS:-}" ]; then echo "::error::$1"; else echo "KO : $1"; fi; }
check() { # libellé, obtenu, attendu
  checks=$((checks + 1))
  if [ "$2" != "$3" ]; then
    errors=$((errors + 1))
    note "$1 : obtenu « $2 », attendu « $3 »"
  fi
}

# Aucune variable héritée ne doit fausser les valeurs de contrôle.
for v in $(compgen -v | grep -E '^DB_|_DB_PASSWORD$|^INTERNAL_|^JWT_|_AWS_|^NOTIFICATION_VAPID_|^COMPOSE_' || true); do unset "$v"; done

export DB_PASSWORD=sonde-mdp-applicatif DB_USER=sonde_compte DB_NAME=sonde_base
export DB_ROOT_PASSWORD=sonde-secret-root
others=(IDENTITY_DB_PASSWORD BOARD_DB_PASSWORD ATTACHMENT_DB_PASSWORD NOTIFICATION_DB_PASSWORD IMPORT_DB_PASSWORD
  JWT_PASSPHRASE INTERNAL_SECRET_IDENTITY_TO_BOARD INTERNAL_SECRET_BOARD_TO_ATTACHMENT
  INTERNAL_SECRET_BOARD_TO_NOTIFICATION INTERNAL_SECRET_IMPORT_TO_BOARD INTERNAL_SECRET_IMPORT_TO_ATTACHMENT
  ATTACHMENT_AWS_ACCESS_KEY_ID ATTACHMENT_AWS_SECRET_ACCESS_KEY NOTIFICATION_VAPID_PRIVATE_KEY)
for v in "${others[@]}"; do export "$v=sonde-secret-$v"; done

cfg="$("${DC[@]}" "${ALL[@]}" config --format json)"
a() { jq -r "$1" <<<"$cfg"; }
s() { a ".services[\"db-schema\"] | $1"; }

check "SC-PROD-404 : service db-schema présent" "$(a '.services | has("db-schema")')" "true"

# ------------------------------------------------------------------ SC-PROD-403 : qui reçoit quoi

check "SC-PROD-403 : seuls database et db-schema reçoivent la valeur de DB_PASSWORD (environnement, commande, build…)" \
  "$(a '[.services | to_entries[] | select(.value | tostring | contains("sonde-mdp-applicatif")) | .key] | sort | join(",")')" \
  "database,db-schema"
check "SC-PROD-403 : DB_PASSWORD nulle part hors de ces deux services" \
  "$(a '[del(.services.database, .services["db-schema"]) | .. | strings | select(contains("sonde-mdp-applicatif"))] | length')" "0"
# La sonde root est bien posée (database la reçoit) : son absence de db-schema a un sens.
check "SC-PROD-403 : sonde root effective" "$(a .services.database.environment.MARIADB_ROOT_PASSWORD)" "sonde-secret-root"
check "SC-PROD-403 : db-schema ne reçoit ni root ni le secret d'un autre service" \
  "$(s '[.. | strings | select(contains("sonde-secret-"))] | length')" "0"
check "SC-PROD-403 : variables de db-schema (liste fermée, DB_PORT facultatif)" \
  "$(s '.environment // {} | keys - ["DB_PORT"] | sort | join(",")')" \
  "DB_HOST,MARIADB_DATABASE,MARIADB_PASSWORD,MARIADB_USER"
check "SC-PROD-403 : db-schema DB_HOST" "$(s '.environment.DB_HOST')" "database"
check "SC-PROD-403 : db-schema DB_PORT" "$(s '.environment.DB_PORT // "3306" | tostring')" "3306"
check "SC-PROD-403 : db-schema MARIADB_DATABASE suit DB_NAME" "$(s '.environment.MARIADB_DATABASE')" "sonde_base"
check "SC-PROD-403 : db-schema MARIADB_USER suit DB_USER" "$(s '.environment.MARIADB_USER')" "sonde_compte"
check "SC-PROD-403 : db-schema MARIADB_PASSWORD suit DB_PASSWORD" "$(s '.environment.MARIADB_PASSWORD')" "sonde-mdp-applicatif"
check "SC-PROD-403 : ni secrets ni configs compose pour db-schema" \
  "$(s '((.secrets // []) + (.configs // [])) | length')" "0"

# ------------------------------------------------------------------ SC-PROD-404 : ordre de démarrage

deps() { a ".services[\"$1\"].depends_on // {} | to_entries | map(.key + \":\" + .value.condition) | sort | join(\",\")"; }
check "SC-PROD-404 : db-schema attend database saine, rien d'autre" "$(deps db-schema)" "database:service_healthy"
check "SC-PROD-404 : db-init attend database puis db-schema terminé avec succès" \
  "$(deps db-init)" "database:service_healthy,db-schema:service_completed_successfully"
check "SC-PROD-404 : aucune dépendance facultative vers db-schema" \
  "$(a '.services["db-init"].depends_on["db-schema"].required')" "true"
check "SC-PROD-404 : seul db-init dépend de db-schema" \
  "$(a '[.services | to_entries[] | select((.value.depends_on // {}) | has("db-schema")) | .key] | join(",")')" "db-init"
# Chaque service qui attend la base migrée passe par db-init.
for svc in identity board attachment notification import; do
  check "SC-PROD-404 : $svc attend db-init terminé avec succès" \
    "$(a ".services[\"$svc\"].depends_on[\"db-init\"].condition")" "service_completed_successfully"
done
check "SC-PROD-404 : mêmes profils que db-init" \
  "$(s '.profiles // [] | sort | join(",")')" "$(a '.services["db-init"].profiles | sort | join(",")')"
for p in identity board attachment notification import; do
  list="$("${DC[@]}" --profile "$p" config --services)"
  check "SC-PROD-404 : db-schema présent avec le seul profil $p" "$(grep -c -x 'db-schema' <<<"$list" || true)" "1"
done
# Ni commande ni point d'entrée qui sauteraient le contrôle.
cmd="$(s '((.entrypoint // []) + (.command // [])) | join(" ")')"
case "$cmd" in
  "" | "db-schema" | "db-schema migrate" | "migrate") cmd=migrate ;;
esac
check "SC-PROD-404 : db-schema lance la commande par défaut (migrate)" "$cmd" "migrate"
check "SC-PROD-404 : db-schema restart no" "$(s '.restart')" "no"

# ------------------------------------------------------------------ SC-PROD-403 : durcissement et exposition

check "SC-PROD-403 : db-schema user 999:999" "$(s '.user')" "999:999"
check "SC-PROD-403 : db-schema read_only" "$(s '.read_only')" "true"
check "SC-PROD-403 : db-schema tmpfs /tmp seul" "$(s '[.tmpfs // []] | flatten | map(split(":")[0]) | join(",")')" "/tmp"
check "SC-PROD-403 : db-schema no-new-privileges" "$(s '.security_opt // [] | join(",")')" "no-new-privileges:true"
check "SC-PROD-403 : db-schema cap_drop ALL" "$(s '.cap_drop // [] | join(",")')" "ALL"
check "SC-PROD-403 : db-schema sans cap_add ni privileged" \
  "$(s '((.cap_add // []) | length) == 0 and ((.privileged // false) == false)')" "true"
check "SC-PROD-403 : db-schema mem_limit posé" "$(s '(.mem_limit // 0 | tonumber) > 0')" "true"
check "SC-PROD-403 : db-schema pids_limit posé" "$(s '(.pids_limit // 0 | tonumber) > 0')" "true"
check "SC-PROD-403 : db-schema sans port" "$(s '((.ports // []) + (.expose // [])) | length')" "0"
check "SC-PROD-403 : db-schema sur le réseau backend seul" "$(s '.networks // {} | keys | join(",")')" "backend"
check "SC-PROD-403 : db-schema sans network_mode" "$(s '.network_mode // ""')" ""
check "SC-PROD-403 : réseau backend interne (sans Internet)" "$(a '.networks.backend.internal')" "true"
check "SC-PROD-403 : db-schema sans volume (référence et migrations dans l'image)" "$(s '.volumes // [] | length')" "0"

# ------------------------------------------------------------------ image

check "SC-PROD-403 : db-schema construite depuis docker/mariadb" \
  "$(s '.build.context // "" | endswith("/docker/mariadb")')" "true"
check "SC-PROD-403 : Dockerfile de db-schema" "$(s '.build.dockerfile // ""')" "schema/Dockerfile"
db_image="$(a .services.database.image)"
check "SC-PROD-403 : image de database épinglée par empreinte" "$(a '.services.database.image | test("@sha256:[0-9a-f]{64}$")')" "true"
check "SC-PROD-403 : db-init sur la même image que database" "$(a '.services["db-init"].image')" "$db_image"
dockerfile=docker/mariadb/schema/Dockerfile
flyway="flyway/flyway:13.15.0@sha256:9066bae496d1a249a5e70d181e6cf9e0cf3541f7aa9c910c9be28c80cae2e824"
if [ -s "$dockerfile" ]; then
  check "SC-PROD-403 : image finale = image mariadb de database (même empreinte)" \
    "$(awk 'toupper($1) == "FROM" {i = $2} END {print i}' "$dockerfile")" "$db_image"
  for dir in /flyway /opt/java/openjdk; do
    check "SC-PROD-403 : $dir copié depuis l'image Flyway épinglée" \
      "$(grep -c -E "^COPY .*--from=$flyway( +--[^ ]+)* +$dir/? " "$dockerfile" || true)" "1"
  done
  check "SC-PROD-403 : aucun téléchargement hors registre dans le Dockerfile" \
    "$(grep -v '^[[:space:]]*#' "$dockerfile" | grep -c -E '(curl|wget|apt-get|apk |https?://)' || true)" "0"
else
  check "SC-PROD-403 : $dockerfile présent" "absent" "présent"
fi

echo "db-schema-compose-check : $checks contrôles, $errors en échec."
[ "$errors" -eq 0 ]
