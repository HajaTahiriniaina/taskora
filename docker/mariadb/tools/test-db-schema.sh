#!/usr/bin/env bash
# SC-PROD-401 à 405 : image « db-schema » (contrôle d'écart puis Flyway) contre une MariaDB jetable.
# Usage : test-db-schema.sh <image>
# Docker requis (CI). Les conteneurs et le réseau portent un nom propre à ce test et sont les seuls supprimés.
# Codes : 0 = bon ; 1 = au moins une vérification en échec ; 2 = le test lui-même n'a pas pu être joué.
set -euo pipefail

image="${1:?usage : test-db-schema.sh <image>}"
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../../.." && pwd)
reference="$root/docker/mariadb/initdb.d/05-taskora-schema.sql"
prefix="taskora-test-dbschema-$$-$RANDOM"
db="$prefix-db"
net="$prefix-net"
run_name="$prefix-run"
work=$(mktemp -d "${TMPDIR:-/tmp}/db-schema-test.XXXXXX")
all_log="$work/sorties.log"
: >"$all_log"

failures=0
checks=0
runs=0
CODE=0
OUT="$all_log"

die() { echo "test-db-schema : impossible de jouer le test : $*" >&2; exit 2; }
ko() {
  failures=$((failures + 1))
  if [ -n "${GITHUB_ACTIONS:-}" ]; then echo "::error::$1"; else echo "KO : $1" >&2; fi
}
pass() { checks=$((checks + 1)); }

cleanup() {
  trap '' INT TERM HUP
  docker rm -f "$run_name" >/dev/null 2>&1 || true
  docker rm -f -v "$db" >/dev/null 2>&1 || true
  docker network rm "$net" >/dev/null 2>&1 || true
  rm -rf "$work"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM HUP

[ -s "$reference" ] || die "référence absente : $reference"
docker image inspect "$image" >/dev/null 2>&1 || die "image absente : $image"
db_image=$(awk '/^  database:/ {f=1} f && $1 == "image:" {print $2; exit}' "$root/docker-compose.yml")
[ -n "$db_image" ] || die "image de database introuvable dans docker-compose.yml"

random_hex() { od -An -N24 -tx1 /dev/urandom | tr -d ' \n'; }
app_pw=$(random_hex)
root_pw=$(random_hex)
bad_pw=$(random_hex)
nopriv_pw=$(random_hex)
reader_pw=$(random_hex)
[ "${#app_pw}" = 48 ] && [ "$app_pw" != "$root_pw" ] || die "mots de passe de test non générés"

# Dossiers de migrations montés sur /taskora/migrations. « aucune » rend les cas indépendants des futures V2+.
mkdir "$work/aucune"
chmod 755 "$work/aucune"
mig_none="$work/aucune"
mig_ok="$here/test-migrations/ok"
mig_ko="$here/test-migrations/echec"

# ------------------------------------------------------------------ outils

# SQL (entrée standard) en root dans la base donnée.
sql() {
  # shellcheck disable=SC2016 # développé dans le conteneur
  docker exec -i "$db" sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -uroot --batch --skip-column-names "$1"' sh "$1"
}
q() { # base, requête
  sql "$1" <<<"$2"
}

# Lance db-schema. $1 = base, $2 = mode (« - » : commande par défaut de l'image), $3 = dossier de migrations
# (« - » : celles de l'image), $4 = variable à NE PAS fournir (« - » : aucune), suite : options docker.
schema() {
  local base="$1" mode="$2" migrations="$3" without="$4" var
  shift 4
  runs=$((runs + 1))
  OUT="$work/run-$runs.log"
  local args=(run --rm --name "$run_name" --network "$net" --user 999:999 --read-only --tmpfs /tmp
    --cap-drop ALL --security-opt no-new-privileges)
  for var in DB_HOST MARIADB_USER MARIADB_PASSWORD; do
    [ "$var" = "$without" ] || args+=(-e "$var")
  done
  # « taskora » est le défaut de l'image : non fourni, pour le vérifier.
  [ "$base" = taskora ] || args+=(-e "MARIADB_DATABASE=$base")
  [ "$migrations" = - ] || args+=(-v "$migrations:/taskora/migrations:ro")
  [ "$#" = 0 ] || args+=("$@")
  CODE=0
  if [ "$mode" = - ]; then
    DB_HOST="$db" MARIADB_USER=taskora MARIADB_PASSWORD="$app_pw" \
      timeout 300 docker "${args[@]}" "$image" >"$OUT" 2>&1 || CODE=$?
  else
    DB_HOST="$db" MARIADB_USER=taskora MARIADB_PASSWORD="$app_pw" \
      timeout 300 docker "${args[@]}" --entrypoint db-schema "$image" "$mode" >"$OUT" 2>&1 || CODE=$?
  fi
  cat "$OUT" >>"$all_log"
}

show_output() {
  sed -e "s/$app_pw/***/g" -e "s/$root_pw/***/g" -e "s/$bad_pw/***/g" -e "s/$nopriv_pw/***/g" -e "s/$reader_pw/***/g" \
    -e 's/^/    | /' "$OUT"
}
expect_code() { # libellé, code attendu
  if [ "$CODE" = "$2" ]; then pass; else ko "$1 : code $CODE, attendu $2"; show_output; fi
}
expect_line() { # libellé, expression étendue
  if grep -E -e "$2" "$OUT" >/dev/null; then pass; else ko "$1 : aucune ligne « $2 »"; show_output; fi
}
refuse_line() { # libellé, expression étendue
  if grep -E -e "$2" "$OUT" >/dev/null; then ko "$1 : ligne « $2 » inattendue"; show_output; else pass; fi
}
expect_eq() { # libellé, obtenu, attendu (jamais vide)
  if [ -n "$3" ] && [ "$2" = "$3" ]; then pass; else ko "$1 : obtenu « $2 », attendu « $3 »"; fi
}
same_file() { # libellé, avant, après
  if [ ! -s "$2" ] || [ ! -s "$3" ]; then
    ko "$1 : relevé vide"
  elif cmp -s "$2" "$3"; then
    pass
  else
    ko "$1 : différence"
    diff "$2" "$3" | head -n 20 || true
  fi
}

# Tout ce que contient la base (définitions, contenus, déclencheurs), hors historique Flyway.
snapshot() { # base, fichier
  local base="$1" out="$2" tables t script
  tables=$(q mysql "SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA='$base'
    AND TABLE_NAME <> 'flyway_schema_history' ORDER BY TABLE_NAME;") || die "liste des tables de $base"
  script="SELECT 'BASE', '$base';
SHOW TRIGGERS;"
  for t in $tables; do
    script="$script
SHOW CREATE TABLE \`$t\`;
CHECKSUM TABLE \`$t\`;"
  done
  sql "$base" <<<"$script" >"$out" || die "relevé de la base $base"
  grep '^BASE' "$out" >/dev/null || die "relevé vide de la base $base"
}

has_history() { # base -> 0 ou 1
  q mysql "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='$1' AND TABLE_NAME='flyway_schema_history';"
}
expect_no_history() { # libellé, base
  local n
  n=$(has_history "$2") || die "lecture de information_schema"
  expect_eq "$1 : aucune table flyway_schema_history" "$n" 0
}
history_summary() { # base
  q "$1" "SELECT CONCAT_WS(' ', version, type, success) FROM flyway_schema_history ORDER BY installed_rank;" 2>/dev/null \
    || echo "historique illisible"
}
history_full() { # base, fichier
  q "$1" "SELECT installed_rank, version, description, type, script, checksum, installed_by, installed_on,
    execution_time, success FROM flyway_schema_history ORDER BY installed_rank;" >"$2" 2>/dev/null || : >"$2"
}
marker_count() { # base
  q "$1" 'SELECT COUNT(*) FROM test_flyway_marqueur;' 2>/dev/null || echo "table absente"
}

new_database() { # base vide, avec les droits du compte applicatif
  sql mysql <<<"CREATE DATABASE \`$1\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
GRANT ALL PRIVILEGES ON \`$1\`.* TO 'taskora'@'%';" || die "création de la base $1"
}
new_schema() { # base au schéma de référence
  new_database "$1"
  sql "$1" <"$reference" || die "chargement de la référence dans $1"
}
mutate() { # base, SQL : le changement doit être visible
  snapshot "$1" "$work/mutation.avant"
  sql "$1" <<<"SET FOREIGN_KEY_CHECKS = 0;
$2" || die "mutation refusée par MariaDB ($1) : $2"
  snapshot "$1" "$work/mutation.apres"
  if cmp -s "$work/mutation.avant" "$work/mutation.apres"; then die "mutation sans effet ($1) : $2"; fi
}

tables_ref=$(sed -n 's/^CREATE TABLE `\([a-z_]*\)`.*/\1/p' "$reference" | grep -v '^doctrine_migration_versions$')
ref_count=$(grep -c . <<<"$tables_ref")
[ "$ref_count" = 19 ] || die "tables de référence : $ref_count, attendu 19"
ref_in=""
for t in $tables_ref test_flyway_marqueur test_flyway_partiel; do ref_in="${ref_in:+$ref_in,}'$t'"; done

# Schéma structurel des tables de référence : sans ordre de colonnes ni noms d'index et de contraintes.
structure() { # base, fichier
  sql mysql >"$work/structure.brut" <<SQL || die "relevé de la structure de $1"
SELECT 'colonne', TABLE_NAME, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, IFNULL(COLUMN_DEFAULT, '<aucun>'), EXTRA,
  IFNULL(CHARACTER_SET_NAME, '-'), IFNULL(COLLATION_NAME, '-')
  FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='$1' AND TABLE_NAME IN ($ref_in);
SELECT 'index', TABLE_NAME, NON_UNIQUE, IF(INDEX_NAME='PRIMARY', 'primaire', '-'),
  GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX)
  FROM information_schema.STATISTICS WHERE TABLE_SCHEMA='$1' AND TABLE_NAME IN ($ref_in)
  GROUP BY TABLE_NAME, INDEX_NAME, NON_UNIQUE;
SELECT 'cle_etrangere', k.TABLE_NAME, GROUP_CONCAT(k.COLUMN_NAME ORDER BY k.ORDINAL_POSITION), k.REFERENCED_TABLE_NAME,
  GROUP_CONCAT(k.REFERENCED_COLUMN_NAME ORDER BY k.ORDINAL_POSITION), r.DELETE_RULE, r.UPDATE_RULE
  FROM information_schema.KEY_COLUMN_USAGE k JOIN information_schema.REFERENTIAL_CONSTRAINTS r
  ON r.CONSTRAINT_SCHEMA=k.CONSTRAINT_SCHEMA AND r.CONSTRAINT_NAME=k.CONSTRAINT_NAME AND r.TABLE_NAME=k.TABLE_NAME
  WHERE k.TABLE_SCHEMA='$1' AND k.TABLE_NAME IN ($ref_in) AND k.REFERENCED_TABLE_NAME IS NOT NULL
  GROUP BY k.TABLE_NAME, k.CONSTRAINT_NAME, k.REFERENCED_TABLE_NAME, r.DELETE_RULE, r.UPDATE_RULE;
SELECT 'check', TABLE_NAME, CHECK_CLAUSE FROM information_schema.CHECK_CONSTRAINTS
  WHERE CONSTRAINT_SCHEMA='$1' AND TABLE_NAME IN ($ref_in);
SELECT 'table', TABLE_NAME, ENGINE, TABLE_COLLATION FROM information_schema.TABLES
  WHERE TABLE_SCHEMA='$1' AND TABLE_NAME IN ($ref_in);
SQL
  LC_ALL=C sort "$work/structure.brut" >"$2"
  [ "$(grep -c . "$2")" -gt 100 ] || die "structure de $1 presque vide"
}

# ------------------------------------------------------------------ contenu de l'image

img() { # commande exécutée dans l'image, sans réseau
  docker run --rm --name "$run_name" --network none --entrypoint sh "$image" -c "$1"
}
if img 'cat /taskora/reference.sql' >"$work/reference.image" 2>>"$all_log"; then
  same_file "SC-PROD-401 : /taskora/reference.sql de l'image identique à 05-taskora-schema.sql" \
    "$reference" "$work/reference.image"
else
  ko "SC-PROD-401 : /taskora/reference.sql illisible dans l'image"
fi
: >"$work/migrations.depot"
for f in "$root"/docker/mariadb/migrations/V*.sql; do
  [ -e "$f" ] || continue
  echo "/taskora/migrations/$(basename "$f")" >>"$work/migrations.depot"
done
if img 'test -d /taskora/migrations && { find / -xdev -type f -name "V*__*.sql" 2>/dev/null || true; }' \
  >"$work/migrations.image" 2>>"$all_log"; then
  LC_ALL=C sort -o "$work/migrations.depot" "$work/migrations.depot"
  LC_ALL=C sort -o "$work/migrations.image" "$work/migrations.image"
  if cmp -s "$work/migrations.depot" "$work/migrations.image"; then
    pass
  else
    ko "SC-PROD-401 : migrations de l'image différentes de docker/mariadb/migrations (aucune migration de test)"
    diff "$work/migrations.depot" "$work/migrations.image" || true
  fi
else
  ko "SC-PROD-401 : /taskora/migrations absent de l'image"
fi

# ------------------------------------------------------------------ serveur jetable (base neuve : 05 par initdb)

docker network create --internal "$net" >/dev/null || die "création du réseau"
MARIADB_PASSWORD="$app_pw" MARIADB_ROOT_PASSWORD="$root_pw" \
  docker run -d --name "$db" --network "$net" \
  -e MARIADB_PASSWORD -e MARIADB_ROOT_PASSWORD -e MARIADB_USER=taskora -e MARIADB_DATABASE=taskora \
  -v "$reference:/docker-entrypoint-initdb.d/05-taskora-schema.sql:ro" \
  "$db_image" --character-set-server=utf8mb4 --collation-server=utf8mb4_unicode_ci >/dev/null \
  || die "démarrage de MariaDB"
deadline=$((SECONDS + 180))
until docker exec "$db" healthcheck.sh --connect --innodb_initialized >/dev/null 2>&1; do
  [ "$SECONDS" -lt "$deadline" ] || { docker logs --tail 30 "$db" >&2; die "MariaDB pas prête après 180 s"; }
  sleep 2
done

# ------------------------------------------------------------------ SC-PROD-402 : base existante remplie

new_schema remplie
sql remplie <<'SQL' || die "lignes synthétiques"
INSERT INTO `user` VALUES (11, 'a@exemple.test', 'Personne A', 'empreinte-factice', 'blue', '[]', '2026-01-01 10:00:00');
INSERT INTO `user` VALUES (12, 'b@exemple.test', 'Personne B', 'empreinte-factice', 'red', '[]', '2026-01-02 10:00:00');
INSERT INTO `board` (id, title, background, created_at, owner_id, card_seq) VALUES (7, 'Tableau', 'blue', '2026-01-03', 11, 1);
INSERT INTO `board_member` (role, favorite, joined_at, board_id, user_id) VALUES ('owner', 0, '2026-01-03', 7, 11);
INSERT INTO `board_list` (id, title, position, board_id) VALUES (3, 'Liste', 0, 7);
INSERT INTO `card` (id, title, position, completed, priority, created_at, list_id, number, board_id)
  VALUES (5, 'Carte', 0, 0, 'none', '2026-01-04', 3, 1, 7);
INSERT INTO `comment` (content, created_at, card_id, author_id) VALUES ('Commentaire', '2026-01-05', 5, 12);
INSERT INTO `activity` (type, data, created_at, card_id, actor_id) VALUES ('created', '{}', '2026-01-05', 5, 11);
INSERT INTO `invitation` (email, created_at, board_id) VALUES ('c@exemple.test', '2026-01-06', 7);
SQL
snapshot remplie "$work/402.avant"

sql mysql <<<"SET GLOBAL log_output = 'TABLE'; TRUNCATE mysql.general_log; SET GLOBAL general_log = ON;" \
  || die "journal général"
schema remplie check "$mig_ok" -
sql mysql <<<"SET GLOBAL general_log = OFF;" || die "journal général"
expect_code "SC-PROD-402 : check sur base remplie" 0
expect_line "SC-PROD-402 : check rend un résumé" '^db-schema : '
refuse_line "SC-PROD-402 : check sans écart bloquant" '^BLOQUANT'
snapshot remplie "$work/402.check"
same_file "SC-PROD-402 : check ne change ni définitions ni contenus" "$work/402.avant" "$work/402.check"
expect_no_history "SC-PROD-402 : check ne lance pas Flyway" remplie
from_app="FROM mysql.general_log WHERE user_host LIKE 'taskora[%' AND command_type IN ('Query', 'Execute')"
n=$(q mysql "SELECT COUNT(*) $from_app AND CONVERT(argument USING utf8mb4) LIKE '%SESSION TRANSACTION READ ONLY%';")
if [ "$n" -ge 1 ]; then pass; else ko "SC-PROD-402 : check n'impose pas SET SESSION TRANSACTION READ ONLY"; fi
n=$(q mysql "SELECT COUNT(*) $from_app AND CONVERT(argument USING utf8mb4)
  REGEXP '^[[:space:]]*(INSERT|UPDATE|DELETE|REPLACE|CREATE|ALTER|DROP|TRUNCATE|RENAME|GRANT)[[:space:]]';")
expect_eq "SC-PROD-402 : aucune instruction d'écriture pendant check" "$n" 0

schema remplie migrate "$mig_none" -
expect_code "SC-PROD-402 : premier migrate" 0
expect_line "SC-PROD-402 : premier migrate rend un résumé" '^db-schema : '
refuse_line "SC-PROD-402 : premier migrate sans écart bloquant" '^BLOQUANT'
snapshot remplie "$work/402.premier"
same_file "SC-PROD-402 : le premier migrate ne change ni SHOW CREATE TABLE ni CHECKSUM TABLE" \
  "$work/402.avant" "$work/402.premier"
expect_eq "SC-PROD-402 : une seule ligne, BASELINE version 1" "$(history_summary remplie)" "1 BASELINE 1"
n=$(q remplie "SELECT installed_by FROM flyway_schema_history LIMIT 1;" 2>/dev/null || echo illisible)
expect_eq "SC-PROD-403 : référence posée par le compte applicatif, pas par root" "$n" taskora
history_full remplie "$work/402.historique"

schema remplie migrate "$mig_none" -
expect_code "SC-PROD-402 : second migrate" 0
history_full remplie "$work/402.historique2"
same_file "SC-PROD-402 : second migrate, historique identique" "$work/402.historique" "$work/402.historique2"
snapshot remplie "$work/402.second"
same_file "SC-PROD-402 : second migrate, base identique" "$work/402.avant" "$work/402.second"

schema remplie check "$mig_none" -
expect_code "SC-PROD-402 : check, référence déjà posée" 0
expect_line "SC-PROD-402 : check, référence déjà posée, rend un résumé" '^db-schema : '
history_full remplie "$work/402.historique3"
same_file "SC-PROD-402 : check, historique identique" "$work/402.historique" "$work/402.historique3"

data_checksum() { q remplie 'CHECKSUM TABLE `user`, `board_member`, `card`, `comment`, `activity`, `invitation`;'; }
data_before=$(data_checksum) || die "CHECKSUM des lignes synthétiques"
schema remplie migrate "$mig_ok" -
expect_code "SC-PROD-402 : migration de test après la référence" 0
expect_eq "SC-PROD-402 : V2 inscrite une fois" "$(history_summary remplie)" "$(printf '1 BASELINE 1\n2 SQL 1')"
expect_eq "SC-PROD-402 : V2 appliquée une fois" "$(marker_count remplie)" 1
history_full remplie "$work/402.v2"
schema remplie migrate "$mig_ok" -
expect_code "SC-PROD-402 : rejeu après V2" 0
history_full remplie "$work/402.v2bis"
same_file "SC-PROD-402 : rejeu après V2, historique identique" "$work/402.v2" "$work/402.v2bis"
expect_eq "SC-PROD-402 : V2 non rejouée" "$(marker_count remplie)" 1
expect_eq "SC-PROD-402 : lignes synthétiques inchangées" "$(data_checksum)" "$data_before"

# ------------------------------------------------------------------ SC-PROD-401 : base neuve et base existante

# Base neuve : « taskora », créée par initdb. Aucun écart, pas même bénin.
schema taskora check - -
expect_code "SC-PROD-401 : check sur base neuve" 0
refuse_line "SC-PROD-401 : base neuve sans écart bloquant" '^BLOQUANT'
refuse_line "SC-PROD-401 : base neuve sans écart bénin" '^SANS EFFET'
# Commande et migrations de l'image, base par défaut.
schema taskora - - -
expect_code "SC-PROD-401 : commande par défaut de l'image (migrate) sur base neuve" 0
expect_eq "SC-PROD-401 : base neuve, référence posée" "$(history_summary taskora | head -n 1)" "1 BASELINE 1"
schema taskora migrate "$mig_ok" -
expect_code "SC-PROD-401 : base neuve, migration de test" 0

new_schema existante
mutate existante 'ALTER TABLE `label` MODIFY `color` varchar(20) NOT NULL AFTER `id`;
ALTER TABLE `card` MODIFY `title` varchar(255) NOT NULL AFTER `number`;
ALTER TABLE `activity` RENAME INDEX `idx_activity_card_date` TO `ancien_index_activite`;
ALTER TABLE `user` RENAME INDEX `UNIQ_8D93D649E7927C74` TO `ancien_unique_email`;
ALTER TABLE `label` DROP FOREIGN KEY `FK_EA750E8E7EC5785`;
ALTER TABLE `label` ADD CONSTRAINT `ancienne_cle_label` FOREIGN KEY (`board_id`) REFERENCES `board` (`id`) ON DELETE CASCADE;
CREATE TABLE `messenger_messages` (`id` bigint(20) NOT NULL AUTO_INCREMENT, `body` longtext NOT NULL, PRIMARY KEY (`id`));
DROP TABLE `doctrine_migration_versions`;'
schema existante migrate "$mig_ok" -
expect_code "SC-PROD-401 : base existante, référence puis migration de test" 0
refuse_line "SC-PROD-401 : base existante sans écart bloquant" '^BLOQUANT'
expect_line "SC-PROD-405 : table résiduelle signalée sans effet" '^SANS EFFET : messenger_messages : '
expect_line "SC-PROD-405 : doctrine absente signalée sans effet" '^SANS EFFET : doctrine_migration_versions : '

structure taskora "$work/401.neuve"
structure existante "$work/401.existante"
same_file "SC-PROD-401 : même schéma structurel, base neuve et base existante" "$work/401.neuve" "$work/401.existante"
expect_eq "SC-PROD-401 : même version, base neuve et base existante" \
  "$(history_summary existante)" "$(history_summary taskora)"
expect_eq "SC-PROD-401 : version atteinte" "$(history_summary existante | tail -n 1)" "2 SQL 1"

# ------------------------------------------------------------------ SC-PROD-404 : migration en échec

new_schema echec
schema echec migrate "$mig_ko" -
expect_code "SC-PROD-404 : migration en échec" 1
expect_eq "SC-PROD-404 : référence posée, V2 en échec" "$(history_summary echec)" "$(printf '1 BASELINE 1\n2 SQL 0')"
schema echec migrate "$mig_ko" -
expect_code "SC-PROD-404 : passage suivant toujours en échec" 1
schema echec migrate "$mig_ok" -
expect_code "SC-PROD-404 : migration corrigée sans repair, toujours en échec" 1
schema echec check "$mig_ok" -
expect_code "SC-PROD-404 : check avec une ligne en échec dans l'historique" 1
schema echec repair "$mig_ok" -
expect_code "SC-PROD-404 : repair après correction" 0
schema echec migrate "$mig_ok" -
expect_code "SC-PROD-404 : migrate après correction et repair" 0
expect_eq "SC-PROD-404 : V2 appliquée après repair" "$(history_summary echec)" "$(printf '1 BASELINE 1\n2 SQL 1')"
expect_eq "SC-PROD-404 : V2 appliquée une fois" "$(marker_count echec)" 1

# ------------------------------------------------------------------ SC-PROD-405 : écarts bloquants

refused() { # base, libellé : la base est refusée en check et en migrate, sans aucune écriture
  local base="$1" label="$2" table="$3" detail="$4" mode
  snapshot "$base" "$work/405.avant"
  for mode in check migrate; do
    schema "$base" "$mode" "$mig_ok" -
    expect_code "SC-PROD-405 : $label ($mode)" 1
    expect_line "SC-PROD-405 : $label ($mode), ligne qui nomme la table et l'objet" \
      "^BLOQUANT : $table : .*($detail)"
    expect_line "SC-PROD-405 : $label ($mode), résumé" '^db-schema : '
    snapshot "$base" "$work/405.apres"
    same_file "SC-PROD-405 : $label ($mode), base inchangée" "$work/405.avant" "$work/405.apres"
    expect_no_history "SC-PROD-405 : $label ($mode)" "$base"
  done
}
blocking() { # nom de base, libellé, table, motif du détail, SQL
  new_schema "$1"
  mutate "$1" "$5"
  refused "$1" "$2" "$3" "$4"
}

blocking b_table "table absente" internal_event_receipt 'internal_event_receipt|table' \
  'DROP TABLE `internal_event_receipt`;'
blocking b_col_absente "colonne absente" label 'color' 'ALTER TABLE `label` DROP COLUMN `color`;'
blocking b_col_trop "colonne en trop" label 'colonne_en_trop' 'ALTER TABLE `label` ADD COLUMN `colonne_en_trop` int(11);'
blocking b_type "type différent" user 'email' 'ALTER TABLE `user` MODIFY `email` varchar(181) NOT NULL;'
blocking b_nullite "nullité différente" label 'name' 'ALTER TABLE `label` MODIFY `name` varchar(60) DEFAULT NULL;'
blocking b_defaut "défaut différent" board 'card_seq' 'ALTER TABLE `board` ALTER COLUMN `card_seq` SET DEFAULT 1;'
blocking b_autoinc "AUTO_INCREMENT retiré" notification '`id`|\bid\b' \
  'ALTER TABLE `notification` MODIFY `id` int(11) NOT NULL;'
blocking b_collation_col "jeu ou collation de colonne" label 'name' \
  'ALTER TABLE `label` MODIFY `name` varchar(60) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL;'
blocking b_check_absent "CHECK absent" user 'roles' \
  'ALTER TABLE `user` MODIFY `roles` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL;'
blocking b_check_trop "CHECK en trop" label 'chk_test|name' \
  'ALTER TABLE `label` ADD CONSTRAINT `chk_test` CHECK (char_length(`name`) > 0);'
blocking b_primaire "clé primaire différente" card_label 'PRIMARY|primaire' \
  'ALTER TABLE `card_label` DROP PRIMARY KEY, ADD PRIMARY KEY (`label_id`, `card_id`);'
blocking b_index_absent "index absent" activity 'card_id.*created_at' \
  'ALTER TABLE `activity` DROP INDEX `idx_activity_card_date`;'
blocking b_index_ordre "ordre des colonnes d'un index" trello_import_file 'board_id.*status|status.*board_id' \
  'ALTER TABLE `trello_import_file` DROP INDEX `idx_trello_file_status`, ADD KEY `idx_trello_file_status` (`status`, `board_id`);'
blocking b_unicite "unicité perdue" push_subscription 'endpoint_hash' \
  'ALTER TABLE `push_subscription` DROP INDEX `uniq_push_endpoint`, ADD KEY `uniq_push_endpoint` (`endpoint_hash`);'
blocking b_unique_trop "index UNIQUE en trop" board 'title' 'ALTER TABLE `board` ADD UNIQUE KEY `uq_test` (`title`);'
blocking b_fk_absente "clé étrangère absente" activity 'actor_id' \
  'ALTER TABLE `activity` DROP FOREIGN KEY `FK_AC74095A10DAF24A`;'
blocking b_fk_trop "clé étrangère en trop" label 'board_id' \
  'ALTER TABLE `label` ADD CONSTRAINT `fk_en_trop` FOREIGN KEY (`board_id`) REFERENCES `user` (`id`);'
blocking b_fk_delete "règle ON DELETE différente" activity 'card_id' \
  'ALTER TABLE `activity` DROP FOREIGN KEY `FK_AC74095A4ACC9A20`;
ALTER TABLE `activity` ADD CONSTRAINT `fk_test` FOREIGN KEY (`card_id`) REFERENCES `card` (`id`);'
blocking b_fk_update "règle ON UPDATE différente" activity 'actor_id' \
  'ALTER TABLE `activity` DROP FOREIGN KEY `FK_AC74095A10DAF24A`;
ALTER TABLE `activity` ADD CONSTRAINT `fk_test` FOREIGN KEY (`actor_id`) REFERENCES `user` (`id`) ON DELETE SET NULL ON UPDATE CASCADE;'
blocking b_moteur "moteur de table" internal_event_receipt 'MyISAM|ENGINE|moteur' \
  'ALTER TABLE `internal_event_receipt` ENGINE = MyISAM;'
blocking b_collation_table "collation de table" internal_event_receipt 'general_ci' \
  'ALTER TABLE `internal_event_receipt` COLLATE = utf8mb4_general_ci;'
blocking b_declencheur "déclencheur sur une table de référence" label 'trg_test' \
  'CREATE TRIGGER `trg_test` BEFORE INSERT ON `label` FOR EACH ROW SET NEW.`name` = NEW.`name`;'

new_database b_vide
refused b_vide "base vide" user 'user|table'
n=$(q mysql "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='b_vide';")
expect_eq "SC-PROD-405 : base vide, aucune table créée" "$n" 0
for t in $tables_ref; do
  expect_line "SC-PROD-405 : base vide, $t signalée" "^BLOQUANT : $t : "
done

# ------------------------------------------------------------------ SC-PROD-405 : écarts sans effet

harmless() { # nom de base, libellé, table, SQL
  new_schema "$1"
  mutate "$1" "$4"
  schema "$1" migrate "$mig_none" -
  expect_code "SC-PROD-405 : sans effet, $2" 0
  expect_line "SC-PROD-405 : sans effet, $2, signalé" "^SANS EFFET : $3 : "
  refuse_line "SC-PROD-405 : sans effet, $2, rien de bloquant" '^BLOQUANT'
  expect_eq "SC-PROD-405 : sans effet, $2, référence posée" "$(history_summary "$1")" "1 BASELINE 1"
}

harmless s_ordre "ordre des colonnes" label 'ALTER TABLE `label` MODIFY `color` varchar(20) NOT NULL AFTER `id`;'
harmless s_nom_index "nom d'un index" label 'ALTER TABLE `label` RENAME INDEX `IDX_EA750E8E7EC5785` TO `autre_nom`;'
harmless s_nom_contrainte "nom d'une contrainte" label \
  'ALTER TABLE `label` DROP FOREIGN KEY `FK_EA750E8E7EC5785`;
ALTER TABLE `label` ADD CONSTRAINT `autre_nom` FOREIGN KEY (`board_id`) REFERENCES `board` (`id`) ON DELETE CASCADE;'
harmless s_index_trop "index non unique en trop" label 'ALTER TABLE `label` ADD KEY `idx_en_trop` (`color`);'
harmless s_autoinc "valeur courante AUTO_INCREMENT" label 'ALTER TABLE `label` AUTO_INCREMENT = 500;'
harmless s_table_trop "table en trop" messenger_messages 'CREATE TABLE `messenger_messages` (`id` int(11) PRIMARY KEY);'
harmless s_doctrine_absente "doctrine_migration_versions absente" doctrine_migration_versions \
  'DROP TABLE `doctrine_migration_versions`;'
harmless s_doctrine_differente "doctrine_migration_versions différente" doctrine_migration_versions \
  'ALTER TABLE `doctrine_migration_versions` ADD COLUMN `autre` int(11);'
harmless s_doctrine_contenu "doctrine_migration_versions au contenu différent" doctrine_migration_versions \
  "DELETE FROM \`doctrine_migration_versions\` WHERE \`version\` LIKE '%20261128000100';"

# ------------------------------------------------------------------ erreurs techniques : code 2

new_schema technique
sql mysql <<<"CREATE USER 'sansdroit'@'%' IDENTIFIED BY '$nopriv_pw';" || die "compte sans droit"
snapshot technique "$work/tech.avant"
technical() { # libellé, mode, variable retirée, options docker...
  local label="$1" mode="$2" without="$3"
  shift 3
  schema technique "$mode" "$mig_none" "$without" "$@"
  expect_code "SC-PROD-405 : erreur technique, $label ($mode)" 2
}
for mode in check migrate; do
  technical "base injoignable" "$mode" - -e DB_HOST=hote.absent.invalid
  technical "mot de passe refusé" "$mode" - -e "MARIADB_PASSWORD=$bad_pw"
  technical "base inexistante (lecture en échec)" "$mode" - -e MARIADB_DATABASE=absente
  technical "compte sans droit sur la base (lecture en échec)" "$mode" - \
    -e MARIADB_USER=sansdroit -e "MARIADB_PASSWORD=$nopriv_pw"
done
technical "port fermé" check - -e DB_PORT=1
technical "DB_HOST absent" migrate DB_HOST
technical "MARIADB_USER absent" migrate MARIADB_USER
technical "MARIADB_PASSWORD absent" migrate MARIADB_PASSWORD
technical "nom de base invalide" migrate - -e 'MARIADB_DATABASE=technique;x'
technical "nom de compte invalide" migrate - -e "MARIADB_USER=task'ora"
technical "mode inconnu" inconnu -
snapshot technique "$work/tech.apres"
same_file "SC-PROD-405 : erreurs techniques, base inchangée" "$work/tech.avant" "$work/tech.apres"
expect_no_history "SC-PROD-405 : erreurs techniques" technique

# ------------------------------------------------------------------ compte en SELECT seul, sans droit TRIGGER
# Il se connecte et lit toutes les tables, mais ne voit pas les déclencheurs : sans la garde, « schéma conforme ».

new_schema sans_trigger
mutate sans_trigger 'CREATE TRIGGER `trg_invisible` BEFORE INSERT ON `label` FOR EACH ROW SET NEW.`name` = NEW.`name`;'
sql mysql <<<"CREATE USER 'lecteur'@'%' IDENTIFIED BY '$reader_pw';
GRANT SELECT ON \`sans_trigger\`.* TO 'lecteur'@'%';" || die "compte en lecture seule"
triggers_sql="SELECT COUNT(*) FROM information_schema.TRIGGERS WHERE EVENT_OBJECT_SCHEMA='sans_trigger';"
n=$(q mysql "$triggers_sql") || die "lecture des déclencheurs"
[ "$n" = 1 ] || die "déclencheur de test absent"
n=$(MYSQL_PWD="$reader_pw" docker exec -i -e MYSQL_PWD "$db" mariadb -ulecteur --batch --skip-column-names sans_trigger \
  <<<"SELECT COUNT(*) FROM \`label\`; $triggers_sql") || die "le compte en lecture seule ne lit pas la base"
[ "$n" = "$(printf '0\n0')" ] || die "le compte en lecture seule devrait lire les tables sans voir le déclencheur"

reader=(-e MARIADB_USER=lecteur -e "MARIADB_PASSWORD=$reader_pw")
snapshot sans_trigger "$work/trigger.avant"
for mode in check migrate; do
  label="SC-PROD-405 : compte en SELECT seul, sans droit TRIGGER ($mode)"
  schema sans_trigger "$mode" "$mig_ok" - "${reader[@]}"
  expect_code "$label" 2
  expect_line "$label, message" '^db-schema : ERREUR : .*droit TRIGGER.*Rien n.a été écrit'
  refuse_line "$label, jamais déclaré conforme" 'conforme à la référence'
  snapshot sans_trigger "$work/trigger.apres"
  same_file "$label, rien d'écrit" "$work/trigger.avant" "$work/trigger.apres"
  expect_no_history "$label" sans_trigger
done
# Le même compte avec TRIGGER voit le déclencheur : le refus ci-dessus ne tient qu'à ce droit.
sql mysql <<<"GRANT TRIGGER ON \`sans_trigger\`.* TO 'lecteur'@'%';" || die "droit TRIGGER"
schema sans_trigger check "$mig_ok" - "${reader[@]}"
expect_code "SC-PROD-405 : même compte avec TRIGGER (check)" 1
expect_line "SC-PROD-405 : même compte avec TRIGGER, déclencheur signalé" '^BLOQUANT : label : .*trg_invisible'

# ------------------------------------------------------------------ aucun mot de passe dans les sorties

grep 'db-schema' "$all_log" >/dev/null || ko "SC-PROD-403 : aucune sortie de db-schema à contrôler"
leaks=0
for secret in "$app_pw" "$root_pw" "$bad_pw" "$nopriv_pw" "$reader_pw"; do
  if grep -F -e "$secret" "$all_log" >/dev/null; then leaks=$((leaks + 1)); fi
done
expect_eq "SC-PROD-403 : mots de passe absents des sorties" "$leaks" 0

echo "test-db-schema : $checks vérifications réussies, $failures en échec."
[ "$failures" = 0 ]
