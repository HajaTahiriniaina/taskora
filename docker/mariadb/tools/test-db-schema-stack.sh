#!/usr/bin/env bash
# SC-PROD-403 et 404 sur la vraie pile compose (CI), et arrivée de db-schema sur une pile existante.
# Usage : test-db-schema-stack.sh [surcouche.yml…]   (les surcouches ne servent qu'aux mutations de la CI)
# Aucun .env lu (--env-file /dev/null). Projet propre à ce test, seul supprimé (volumes compris). identity, web
# et converter sont remplacés par des bouchons : rien n'est construit en Java ni en Node.
# Codes : 0 = bon ; 1 = au moins une vérification en échec ; 2 = le test lui-même n'a pas pu être joué.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../../.." && pwd)
extra=()
for f in "$@"; do extra+=(-f "$(cd "$(dirname "$f")" && pwd)/$(basename "$f")"); done
cd "$root"

die() { echo "test-db-schema-stack : impossible de jouer le test : $*" >&2; exit 2; }
failures=0
checks=0
ko() {
  failures=$((failures + 1))
  if [ -n "${GITHUB_ACTIONS:-}" ]; then echo "::error::$1"; else echo "KO : $1" >&2; fi
}
pass() { checks=$((checks + 1)); }
expect_eq() { # libellé, obtenu, attendu (jamais vide)
  if [ -n "$3" ] && [ "$2" = "$3" ]; then pass; else ko "$1 : obtenu « $2 », attendu « $3 »"; fi
}

project="taskora-ci-dbschema-$$-$RANDOM"
work=$(mktemp -d "${TMPDIR:-/tmp}/db-schema-stack.XXXXXX")
log="$work/sorties.log"
: >"$log"

db_image=$(awk '/^  database:/ {f=1} f && $1 == "image:" {print $2; exit}' docker-compose.yml)
[ -n "$db_image" ] || die "image de database introuvable"

stub() { # service
  cat <<YML
  $1:
    build: !reset null
    image: $db_image
    entrypoint: ["sleep"]
    command: ["infinity"]
    init: true
    healthcheck:
      disable: true
    environment: !reset {}
    volumes: !reset []
    ports: !reset []
YML
}
{
  echo "services:"
  stub identity
  stub web
  stub converter
  printf '  database:\n    ports: !reset []\n'
} >"$work/bouchons.yml"
for kind in ok echec; do
  printf 'services:\n  db-schema:\n    volumes:\n      - "%s:/taskora/migrations:ro"\n' \
    "$here/test-migrations/$kind" >"$work/$kind.yml"
done

export COMPOSE_PROFILES=identity
unset DB_NAME DB_USER BOARD_GRANT_COMMENT_FILES BOARD_GRANT_TRELLO_IMPORT ATTACHMENT_GRANT_TRELLO_FILES
secrets=(DB_PASSWORD DB_ROOT_PASSWORD IDENTITY_DB_PASSWORD BOARD_DB_PASSWORD ATTACHMENT_DB_PASSWORD
  NOTIFICATION_DB_PASSWORD IMPORT_DB_PASSWORD JWT_PASSPHRASE)
for name in "${secrets[@]}"; do
  value=$(od -An -N24 -tx1 /dev/urandom | tr -d ' \n')
  [ "${#value}" = 48 ] || die "secret éphémère $name non généré"
  export "$name=$value"
  if [ -n "${GITHUB_ACTIONS:-}" ]; then echo "::add-mask::$value"; fi
done

DC=(docker compose --env-file /dev/null -p "$project" -f docker-compose.yml -f "$work/bouchons.yml"
  "${extra[@]+"${extra[@]}"}")
dc() { "${DC[@]}" "$@"; }
dc_mig() { # ok | echec, commande compose
  local kind="$1"
  shift
  "${DC[@]}" -f "$work/$kind.yml" "$@"
}
# Commande compose journalisée ; rend son code.
logged() {
  local code=0
  "$@" >"$work/derniere.log" 2>&1 || code=$?
  cat "$work/derniere.log" >>"$log"
  return "$code"
}
show_last() { tail -n 30 "$work/derniere.log" | sed 's/^/    | /'; }
must() { # libellé, commande : une préparation qui doit réussir
  local label="$1"
  shift
  if logged "$@"; then pass; else
    ko "$label"
    show_last
    exit 1
  fi
}

cleanup() {
  trap '' INT TERM HUP
  dc down -v --remove-orphans --rmi local >/dev/null 2>&1 || true
  rm -rf "$work"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM HUP

services=$(dc config --services) || die "configuration compose invalide"
grep -x 'db-schema' <<<"$services" >/dev/null || { ko "SC-PROD-404 : service db-schema absent de compose"; exit 1; }
must "SC-PROD-404 : construction des images db-schema et jwt-keys" dc build db-schema jwt-keys

root_sql() {
  # shellcheck disable=SC2016 # développé dans le conteneur
  dc exec -T database sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -uroot --batch --skip-column-names'
}
q() { root_sql <<<"$1"; }
cid() { dc ps -a -q "$1"; }
state() { # service -> « absent », ou « statut code »
  local id
  id=$(cid "$1") || die "docker compose ps"
  if [ -z "$id" ]; then echo absent; else docker inspect -f '{{.State.Status}} {{.State.ExitCode}}' "$id"; fi
}
identity_of() { # Id et date de démarrage d'un conteneur en marche
  local id
  id=$(cid "$1") || die "docker compose ps"
  [ -n "$id" ] || { echo "absent"; return; }
  docker inspect -f '{{.Id}} {{.State.StartedAt}} {{.RestartCount}}' "$id"
}
not_started() { # libellé, service : jamais démarré
  case "$(state "$2")" in
    absent | "created "*) pass ;;
    *) ko "$1 : $2 a été démarré ($(state "$2"))" ;;
  esac
}
history_table() { q "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='taskora' AND TABLE_NAME='flyway_schema_history';"; }
history_summary() {
  q "SELECT CONCAT_WS(' ', version, type, success) FROM taskora.flyway_schema_history ORDER BY installed_rank;" 2>/dev/null \
    || echo "historique illisible"
}

grants() { # fichier : SHOW GRANTS des cinq comptes de service, sans empreinte de mot de passe
  local account out
  : >"$1"
  for account in identity board attachment notification import; do
    out=$(q "SHOW GRANTS FOR '$account'@'%';") || die "SHOW GRANTS de $account"
    out=$(sed -E "s/ IDENTIFIED BY PASSWORD '[^']*'//" <<<"$out")
    case "$out" in *IDENTIFIED*) die "empreinte non retirée des droits de $account" ;; esac
    grep -F 'ON `taskora`.' <<<"$out" >/dev/null || die "compte $account sans aucun droit sur taskora : relevé non significatif"
    LC_ALL=C sort <<<"$out" >>"$1"
  done
}
same_grants() { # libellé, référence, relevé
  if [ -s "$2" ] && [ -s "$3" ] && cmp -s "$2" "$3"; then pass; else
    ko "$1 : droits différents"
    diff "$2" "$3" || true
  fi
}
no_ddl() { # libellé, relevé
  local bad
  # Listes de colonnes retirées d'abord (« created_at » n'est pas un droit CREATE).
  bad=$(grep -F -e 'ON `taskora`.' -e 'ON `taskora`.*' -e 'ON *.*' "$2" | sed -E 's/\([^)]*\)//g; s/ ON .*//; s/^GRANT //' \
    | grep -E '(^|, *)(CREATE|ALTER|DROP|INDEX|REFERENCES|ALL|TRIGGER|SUPER)' || true)
  if [ -z "$bad" ]; then pass; else ko "$1 : droit DDL sur taskora ($bad)"; fi
  if grep -F 'WITH GRANT OPTION' "$2" >/dev/null; then ko "$1 : GRANT OPTION"; else pass; fi
}

# ------------------------------------------------------------------ pile existante, sans db-schema

must "SC-PROD-402 : base de la pile existante" dc up -d --wait --wait-timeout 300 database
must "SC-PROD-403 : comptes de service sans db-schema (db-init seul)" dc run --rm --no-deps -T db-init
grants "$work/droits.sans"
no_ddl "SC-PROD-403 : sans db-schema" "$work/droits.sans"
if logged dc up -d --no-deps identity; then pass; else
  ko "SC-PROD-404 : « up -d --no-deps identity » échoue sans historique Flyway"
  show_last
fi
expect_eq "SC-PROD-404 : service démarré avec --no-deps" "$(state identity)" "running 0"
expect_eq "SC-PROD-402 : --no-deps ne pose pas la référence" "$(history_table)" "0"
expect_eq "SC-PROD-404 : db-schema non lancé par --no-deps" "$(state db-schema)" "absent"
database_before=$(identity_of database)

if logged dc up -d; then pass; else
  ko "SC-PROD-404 : « up -d » complet échoue sur la pile existante"
  show_last
fi
expect_eq "SC-PROD-402 : db-schema terminé avec succès" "$(state db-schema)" "exited 0"
expect_eq "SC-PROD-402 : référence posée par « up -d »" "$(history_summary)" "1 BASELINE 1"
expect_eq "SC-PROD-402 : database non recréée ni redémarrée" "$(identity_of database)" "$database_before"
expect_eq "SC-PROD-404 : db-init rejoué après db-schema" "$(state db-init)" "exited 0"

# ------------------------------------------------------------------ SC-PROD-403 : droits inchangés

grants "$work/droits.avec"
same_grants "SC-PROD-403 : droits identiques avec et sans passage de db-schema" "$work/droits.sans" "$work/droits.avec"
must "SC-PROD-403 : migration de test" dc_mig ok run --rm --no-deps -T db-schema
expect_eq "SC-PROD-403 : migration de test appliquée" "$(history_summary)" "$(printf '1 BASELINE 1\n2 SQL 1')"
must "SC-PROD-403 : rejeu de db-init" dc run --rm --no-deps -T db-init
grants "$work/droits.apres"
same_grants "SC-PROD-403 : droits identiques après une migration et un rejeu de db-init" \
  "$work/droits.sans" "$work/droits.apres"
no_ddl "SC-PROD-403 : après migration" "$work/droits.apres"

board_sql() {
  # shellcheck disable=SC2016 # développé dans le conteneur
  dc exec -T database sh -c 'MYSQL_PWD="$BOARD_DB_PASSWORD" exec mariadb -uboard --batch --skip-column-names'
}
expect_eq "SC-PROD-403 : le compte board se connecte" "$(board_sql <<<'SELECT 1;' || echo échec)" "1"
code=0
out=$(board_sql <<<'CREATE TABLE taskora.interdit_board (id int);' 2>&1) || code=$?
if [ "$code" != 0 ] && grep -E 'ERROR (1142|1044)' <<<"$out" >/dev/null; then pass; else
  ko "SC-PROD-403 : CREATE TABLE taskora.x non refusé à board (code $code)"
fi
expect_eq "SC-PROD-403 : table interdite absente" \
  "$(q "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='taskora' AND TABLE_NAME='interdit_board';")" "0"

# ------------------------------------------------------------------ SC-PROD-404 : échec sur une pile démarrée

must "SC-PROD-404 : remise à zéro" dc down -v --remove-orphans
must "SC-PROD-404 : pile saine" dc up -d
running_before=$(identity_of identity)
expect_eq "SC-PROD-404 : ancien service en marche avant l'échec" "$(state identity)" "running 0"
if logged dc_mig echec up -d; then
  ko "SC-PROD-404 : « up -d » rend 0 malgré la migration en échec (pile démarrée)"
else
  pass
fi
expect_eq "SC-PROD-404 : db-schema en échec (pile démarrée)" "$(state db-schema)" "exited 1"
expect_eq "SC-PROD-404 : V2 en échec dans l'historique" "$(history_summary)" "$(printf '1 BASELINE 1\n2 SQL 0')"
expect_eq "SC-PROD-404 : l'ancien service tourne toujours, non recréé" "$(identity_of identity)" "$running_before"
expect_eq "SC-PROD-404 : ancien service en marche" "$(state identity)" "running 0"

# ------------------------------------------------------------------ SC-PROD-404 : échec sur une pile neuve

must "SC-PROD-404 : remise à zéro" dc down -v --remove-orphans
if logged dc_mig echec up -d; then
  ko "SC-PROD-404 : « up -d » rend 0 malgré la migration en échec"
else
  pass
fi
expect_eq "SC-PROD-404 : db-schema en échec (pile neuve)" "$(state db-schema)" "exited 1"
not_started "SC-PROD-404 : db-init non démarré" db-init
not_started "SC-PROD-404 : bouchon non démarré" identity

# ------------------------------------------------------------------ SC-PROD-404 : mise à jour d'une pile démarrée
# Séquence documentée (docs/ci/README.md, « Mise à jour d'une pile existante ») avec une nouvelle configuration
# du service, comme une nouvelle image : « up -d » le recréerait, « run --no-deps db-schema » ne doit pas y toucher.

printf 'services:\n  identity:\n    environment:\n      TASKORA_TEST_VERSION: "2"\n' >"$work/maj.yml"

must "SC-PROD-404 : mise à jour, remise à zéro" dc down -v --remove-orphans
must "SC-PROD-404 : mise à jour, pile saine" dc up -d
expect_eq "SC-PROD-404 : mise à jour, ancien service en marche" "$(state identity)" "running 0"
running_before=$(identity_of identity)
database_before=$(identity_of database)
hash_before=$(dc config --hash identity) || die "empreinte de configuration d'identity"
hash_after=$(dc -f "$work/maj.yml" config --hash identity) || die "empreinte de la nouvelle configuration d'identity"
if [ -n "$hash_before" ] && [ -n "$hash_after" ] && [ "$hash_before" != "$hash_after" ]; then pass; else
  ko "SC-PROD-404 : mise à jour, la configuration d'identity ne change pas : preuve sans portée"
fi

must "SC-PROD-404 : mise à jour, « check » de la séquence documentée" \
  dc_mig echec -f "$work/maj.yml" run --rm --no-deps -T db-schema check
code=0
logged dc_mig echec -f "$work/maj.yml" run --rm --no-deps -T db-schema || code=$?
expect_eq "SC-PROD-404 : mise à jour, « run --no-deps db-schema » en échec" "$code" 1
grep -F 'ÉCHEC de « flyway migrate »' "$work/derniere.log" >/dev/null \
  || { ko "SC-PROD-404 : mise à jour, l'échec ne vient pas de la migration"; show_last; }
expect_eq "SC-PROD-404 : mise à jour, V2 en échec dans l'historique" \
  "$(history_summary)" "$(printf '1 BASELINE 1\n2 SQL 0')"
expect_eq "SC-PROD-404 : mise à jour, ancien conteneur intact après l'échec (Id, StartedAt)" \
  "$(identity_of identity)" "$running_before"
expect_eq "SC-PROD-404 : mise à jour, ancien conteneur toujours en marche" "$(state identity)" "running 0"
expect_eq "SC-PROD-404 : mise à jour, database intacte après l'échec" "$(identity_of database)" "$database_before"

must "SC-PROD-404 : mise à jour, repair après correction" \
  dc_mig ok -f "$work/maj.yml" run --rm --no-deps -T db-schema repair
must "SC-PROD-404 : mise à jour, « run --no-deps db-schema » après correction" \
  dc_mig ok -f "$work/maj.yml" run --rm --no-deps -T db-schema
expect_eq "SC-PROD-404 : mise à jour, ancien conteneur intact avant « up -d »" \
  "$(identity_of identity)" "$running_before"
must "SC-PROD-404 : mise à jour, « up -d » après correction" dc_mig ok -f "$work/maj.yml" up -d
expect_eq "SC-PROD-404 : mise à jour, V2 appliquée" "$(history_summary)" "$(printf '1 BASELINE 1\n2 SQL 1')"
expect_eq "SC-PROD-404 : mise à jour, db-schema terminé avec succès" "$(state db-schema)" "exited 0"
expect_eq "SC-PROD-404 : mise à jour, db-init terminé avec succès" "$(state db-init)" "exited 0"
expect_eq "SC-PROD-404 : mise à jour, nouveau service en marche" "$(state identity)" "running 0"
id_after=$(cid identity) || die "docker compose ps"
if [ -n "$id_after" ] && [ "$id_after" != "${running_before%% *}" ]; then pass; else
  ko "SC-PROD-404 : mise à jour, « up -d » n'a pas recréé le service"
fi

# ------------------------------------------------------------------ aucun mot de passe dans les sorties

logged dc logs --no-color db-schema || die "journal de db-schema"
grep 'db-schema' "$log" >/dev/null || ko "SC-PROD-403 : aucune sortie de db-schema à contrôler"
leaks=0
for name in "${secrets[@]}"; do
  if grep -F -e "${!name}" "$log" >/dev/null; then leaks=$((leaks + 1)); fi
done
expect_eq "SC-PROD-403 : mots de passe absents des sorties" "$leaks" 0

echo "test-db-schema-stack : $checks vérifications réussies, $failures en échec."
[ "$failures" = 0 ]
