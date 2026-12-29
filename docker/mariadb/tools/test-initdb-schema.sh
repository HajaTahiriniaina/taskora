#!/usr/bin/env bash
# SC-RETRAIT-001 et 003, partie statique (aucun Docker) : forme de initdb.d/05-taskora-schema.sql et égalité
# de ses 20 CREATE TABLE avec les quatre copies de test. La comparaison aux migrations Doctrine a été faite en
# dernier au lot R1a ; la base neuve et la base reprise sont jouées par docs/ops/scripts/rehearsal-retrait.sh.
set -euo pipefail

root=$(cd "$(dirname "$0")/../../.." && pwd)
file="${1:-$root/docker/mariadb/initdb.d/05-taskora-schema.sql}"
work=$(mktemp -d "${TMPDIR:-/tmp}/initdb-test.XXXXXX")
trap 'rm -f "$work/code" "$work/tables" "$work/copy" "$work/versions" "$work/expected" "$work/backend"; rmdir "$work"' EXIT

failures=0
ko() { echo "KO : $*" >&2; failures=$((failures + 1)); }

[ -s "$file" ] || { echo "KO : fichier absent ou vide : $file" >&2; exit 1; }
grep -v '^[[:space:]]*--' "$file" >"$work/code"

forbidden() { # motif, libellé
  if grep -i -E -e "$1" "$work/code" >/dev/null; then ko "le fichier contient $2"; fi
}
forbidden '(^|[^A-Za-z_])DROP[[:space:]]' "DROP"
forbidden 'IF[[:space:]]+NOT[[:space:]]+EXISTS' "IF NOT EXISTS"
forbidden 'CREATE[[:space:]]+(DATABASE|SCHEMA)' "CREATE DATABASE"
forbidden '(^|;)[[:space:]]*USE[[:space:]]' "USE"
forbidden '/\*M?!' "un commentaire conditionnel"
forbidden '(^|;)[[:space:]]*(UPDATE|DELETE|TRUNCATE|ALTER|REPLACE)[[:space:]]' "une instruction de modification"

tables() { awk '/^CREATE TABLE/{p=1} p{print} p && /;[[:space:]]*$/{p=0}' "$1"; }
tables "$file" >"$work/tables"
count=$(grep -c '^CREATE TABLE' "$work/tables" || true)
[ "$count" = 20 ] || ko "tables créées : $count, attendu 20"
for service in board attachment import notification; do
  tables "$root/services/$service-service/src/test/resources/schema/taskora-schema.sql" >"$work/copy"
  [ -s "$work/copy" ] || { ko "copie de test de $service illisible"; continue; }
  diff -u "$work/copy" "$work/tables" >&2 || ko "tables différentes de la copie de test de $service-service"
done

# Les 13 versions, écrites ici : backend/migrations disparaît avec Symfony.
for v in 20261125070204 20261125072805 20261125083230 20261125120558 20261125132335 20261125134314 \
  20261125135622 20261125154747 20261125160457 20261125161606 20261125162308 20261125165023 20261128000100; do
  echo "Version$v"
done >"$work/expected"
if [ -d "$root/backend/migrations" ]; then
  (cd "$root/backend/migrations" && ls Version*.php) | sed 's/\.php$//' >"$work/backend"
  diff -u "$work/backend" "$work/expected" >&2 || ko "liste attendue différente de backend/migrations"
fi
grep -o 'DoctrineMigrations\\\\Version[0-9]*' "$work/code" | sed 's/.*\\//' >"$work/versions" || true
diff -u "$work/expected" "$work/versions" >&2 || ko "versions Doctrine différentes des 13 attendues"

inserts=$(grep -c -i '^[[:space:]]*INSERT ' "$work/code" || true)
[ "$inserts" = 1 ] || ko "instructions INSERT : $inserts, attendu 1 (les versions)"
# L'INSERT vient après les tables : un rejeu sur base remplie s'arrête au premier CREATE TABLE.
last_table=$(grep -n '^CREATE TABLE' "$work/code" | tail -n 1 | cut -d: -f1)
first_insert=$(grep -n -i '^[[:space:]]*INSERT ' "$work/code" | head -n 1 | cut -d: -f1)
[ "${first_insert:-0}" -gt "${last_table:-0}" ] || ko "l'INSERT précède une création de table"

[ "$failures" = 0 ] || { echo "test-initdb-schema : $failures échec(s)" >&2; exit 1; }
echo "test-initdb-schema : OK (20 tables, 13 versions, identiques aux quatre copies de test)"
