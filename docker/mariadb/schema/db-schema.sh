#!/usr/bin/env bash
# Taskora : contrôle d'écart du schéma « taskora », puis Flyway (docs/specs/mise-en-production.md, lot 4).
# Usage : db-schema [migrate|check|repair]   (défaut : migrate)
#   migrate : sans référence Flyway posée, contrôle d'écart puis « baseline » (version 1) ; ensuite « migrate ».
#   check   : contrôle seul, en lecture seule ; Flyway n'est pas lancé.
#   repair  : « flyway repair », après correction d'une migration en échec.
# Entrées : DB_HOST, DB_PORT (3306), MARIADB_DATABASE (taskora), MARIADB_USER, MARIADB_PASSWORD.
# Codes : 0 = bon ; 1 = écart bloquant ou migration en échec ; 2 = erreur technique (une lecture en échec
# n'est jamais verte). Les mots de passe ne passent que par l'environnement.
set -Eeuo pipefail

reference=/taskora/reference.sql
migrations=/taskora/migrations
wait_seconds=30

die() {
  echo "db-schema : ERREUR : $*" >&2
  exit 2
}
trap 'die "échec inattendu à la ligne $LINENO."' ERR

# ------------------------------------------------------------------ entrées

mode="${1:-migrate}"
[ "$#" -le 1 ] || die "un seul argument attendu : migrate, check ou repair."
case "$mode" in
  migrate | check | repair) ;;
  *) die "mode inconnu : attendu migrate, check ou repair." ;;
esac

host="${DB_HOST:-}"
port="${DB_PORT:-3306}"
db="${MARIADB_DATABASE:-taskora}"
user="${MARIADB_USER:-}"
password="${MARIADB_PASSWORD:-}"
[ -n "$host" ] || die "variable DB_HOST absente."
[ -n "$user" ] || die "variable MARIADB_USER absente."
[ -n "$password" ] || die "variable MARIADB_PASSWORD absente."

validate() { # variable, valeur, caractères admis (classe d'un motif)
  local LC_ALL=C
  # shellcheck disable=SC2254 # la classe doit être interprétée comme un motif
  case "$2" in
    *[!$3]*) die "valeur invalide pour $1." ;;
  esac
}
validate DB_HOST "$host" 'a-zA-Z0-9._-'
validate DB_PORT "$port" '0-9'
validate MARIADB_DATABASE "$db" 'a-zA-Z0-9_'
validate MARIADB_USER "$user" 'a-zA-Z0-9_'

[ -s "$reference" ] || die "référence absente de l'image : $reference."
[ -d "$migrations" ] || die "dossier de migrations absent : $migrations."

work=$(mktemp -d "${TMPDIR:-/tmp}/db-schema.XXXXXX") || die "dossier temporaire impossible à créer."
trap 'rm -rf "$work"' EXIT

# ------------------------------------------------------------------ lectures

# Le client n'écrit jamais : session en lecture seule quel que soit le mode. sql_mode vide : format de
# SHOW CREATE TABLE indépendant de la configuration du serveur. Arrêt à la première erreur.
query() {
  MYSQL_PWD="$password" mariadb --no-defaults --skip-ssl --protocol=tcp --connect-timeout=5 \
    --host="$host" --port="$port" --user="$user" --batch --raw --skip-column-names \
    --default-character-set=utf8mb4 "$db" <<<"SET SESSION TRANSACTION READ ONLY;
SET SESSION sql_mode = '';
$1"
}

# Liste complète ou rien : la dernière ligne « @@fin » atteste que la lecture est allée au bout.
read_list() { # fichier, requête
  local out
  out=$(query "$2
SELECT '@@fin';") || die "lecture de la base impossible."
  case "$out" in
    @@fin) : >"$1" ;;
    *$'\n'@@fin) printf '%s\n' "${out%$'\n'@@fin}" >"$1" ;;
    *) die "lecture tronquée de la base." ;;
  esac
}

read_count() { # requête d'un nombre -> variable « count »
  count=$(query "$1") || die "lecture de la base impossible."
  case "$count" in
    "" | *[!0-9]*) die "lecture vide ou inattendue de la base." ;;
  esac
}

wait_for_database() {
  local deadline=$((SECONDS + wait_seconds)) code err
  while :; do
    code=0
    err=$(query 'SELECT 1;' 2>&1 >/dev/null) || code=$?
    [ "$code" != 0 ] || return 0
    case "$err" in
      *"ERROR 1045 "* | *"ERROR 1698 "*)
        die "authentification refusée pour le compte « $user » (MariaDB 1045). Cause probable : DB_PASSWORD" \
          "diffère de celui de la création du volume db_data (MariaDB ne le change plus ensuite). Remettre" \
          "l'ancienne valeur, ou changer le mot de passe du compte dans MariaDB. Rien n'a été écrit."
        ;;
      *"ERROR 1044 "* | *"ERROR 1049 "*)
        die "le compte « $user » n'accède pas à la base « $db » (base absente, ou droits manquants :" \
          "vérifier DB_NAME et DB_USER). Rien n'a été écrit."
        ;;
    esac
    [ "$SECONDS" -lt "$deadline" ] ||
      die "base injoignable ($host:$port) après $wait_seconds s. Rien n'a été écrit. Dernière erreur : $err"
    sleep 2
  done
}

# Sans le droit TRIGGER, les déclencheurs sont invisibles : le contrôle serait faussement vert.
require_trigger_privilege() {
  local grants line privileges
  grants=$(query 'SHOW GRANTS;') || die "lecture des droits du compte impossible."
  grants=${grants//\\/}
  while IFS= read -r line; do
    case "$line" in
      "GRANT "*" ON *.* TO "* | "GRANT "*" ON \`$db\`.* TO "*)
        privileges=${line#GRANT }
        privileges=", ${privileges%% ON *},"
        case "$privileges" in
          *"ALL PRIVILEGES"* | *" TRIGGER,"*) return 0 ;;
        esac
        ;;
    esac
  done <<<"$grants"
  die "le compte « $user » n'a pas le droit TRIGGER sur « $db » : contrôle impossible. Rien n'a été écrit."
}

# ------------------------------------------------------------------ contrôle d'écart

# Compare la référence (format SHOW CREATE TABLE) au SHOW CREATE TABLE de la base, table par table, comme des
# ensembles de lignes. Arguments : référence, définitions, tables, déclencheurs, versions Doctrine.
# Sortie : lignes BLOQUANT, puis SANS EFFET, puis AUTO_INCREMENT, puis « @@FIN <bloquants> <sans effet> ».
# shellcheck disable=SC2016 # programme awk (POSIX : mawk dans l'image)
compare_program='
function strip(s) { sub(/^[ \t]+/, "", s); sub(/[ \t\r]+$/, "", s); return s }
function quoted(s,   r) { r = substr(s, index(s, "`") + 1); return substr(r, 1, index(r, "`") - 1) }
function block(t, msg) {
  if (t == doctrine) { benign(t, msg); return }
  blocking[++nb] = "BLOQUANT : " t " : " msg
}
function benign(t, msg) { harmless[++nw] = "SANS EFFET : " t " : " msg }
function label(sig) {
  if (sig ~ /^FOREIGN KEY/) return "clé étrangère"
  if (sig ~ /^CHECK/) return "contrainte CHECK"
  if (sig ~ /^UNIQUE KEY/) return "index UNIQUE"
  if (sig ~ /^(FULLTEXT |SPATIAL )?KEY/) return "index"
  return "élément de table"
}
function is_plain_index(sig) { return sig ~ /^(FULLTEXT |SPATIAL )?KEY/ }
function object(side, t, s,   name, sig, i) {
  name = ""
  sig = s
  if (s ~ /^(CONSTRAINT|UNIQUE KEY|FULLTEXT KEY|SPATIAL KEY|KEY) `/) {
    name = quoted(s)
    i = index(s, "`")
    sig = substr(s, 1, i - 1) substr(s, i + length(name) + 3)
    sub(/^CONSTRAINT /, "", sig)
  }
  if (!((t, sig) in seen)) { seen[t, sig] = 1; sigs[t, ++nsig[t]] = sig }
  count[side, t, sig]++
  named[side, t, sig, name] = 1
  names[side, t, sig] = names[side, t, sig] (names[side, t, sig] == "" ? "" : ", ") "`" name "`"
  list[side, t, sig, count[side, t, sig]] = name
}
function parse(side, line,   s, i, c) {
  i = index(line, "CREATE TABLE `")
  if (i == 1 || (side == "base" && i > 0 && substr(line, i - 1, 1) == "\t")) {
    current = quoted(substr(line, i))
    inside = 1
    defined[side, current] = 1
    if (side == "ref") order[++ntables] = current
    return
  }
  if (current == "") return
  if (inside && line ~ /^\)/) {
    sub(/;[ \t]*$/, "", line)
    options[side, current] = line
    inside = 0
    return
  }
  s = strip(line)
  if (!inside) {
    # Partitionnement et autres suites des options (base seulement ; la référence n en a pas).
    if (side == "base" && s != "") options[side, current] = options[side, current] " " s
    return
  }
  sub(/,$/, "", s)
  if (s ~ /^`/) {
    c = quoted(s)
    column[side, current, c] = substr(s, length(c) + 4)
    columns[side, current, ++ncolumns[side, current]] = c
  } else if (s ~ /^PRIMARY KEY/) {
    primary[side, current] = s
  } else if (s != "") {
    object(side, current, s)
  }
}
function compare_columns(t,   i, c, expected, found) {
  for (i = 1; i <= ncolumns["ref", t]; i++) {
    c = columns["ref", t, i]
    if (!(("base", t, c) in column)) {
      block(t, "colonne `" c "` absente (attendu : " column["ref", t, c] ")")
      continue
    }
    expected = expected "," c
    if (column["base", t, c] != column["ref", t, c])
      block(t, "colonne `" c "` différente : attendu « " column["ref", t, c] " », trouvé « " column["base", t, c] " »")
  }
  for (i = 1; i <= ncolumns["base", t]; i++) {
    c = columns["base", t, i]
    if (!(("ref", t, c) in column)) block(t, "colonne `" c "` en trop (" column["base", t, c] ")")
    else found = found "," c
  }
  if (expected != found) benign(t, "ordre des colonnes différent")
}
function compare_objects(t,   i, k, sig, r, b, renamed) {
  for (i = 1; i <= nsig[t]; i++) {
    sig = sigs[t, i]
    r = count["ref", t, sig] + 0
    b = count["base", t, sig] + 0
    if (b < r) block(t, label(sig) " manquant(e) dans la base : " sig " (référence : " names["ref", t, sig] ")")
    else if (b > r && is_plain_index(sig))
      benign(t, "index non unique en trop : " sig " (" names["base", t, sig] ")")
    else if (b > r) block(t, label(sig) " en trop : " sig " (" names["base", t, sig] ")")
    if (r == 0 || b == 0) continue
    renamed = 0
    for (k = 1; k <= r; k++) if (!(("base", t, sig, list["ref", t, sig, k]) in named)) renamed = 1
    if (renamed) benign(t, "nom différent, contenu égal : " sig " (" names["base", t, sig] ")")
  }
}
function compare_options(t,   expected, found, value) {
  expected = options["ref", t]
  found = options["base", t]
  sub(/ AUTO_INCREMENT=[0-9]+/, "", expected)
  if (match(found, / AUTO_INCREMENT=[0-9]+/)) {
    value = substr(found, RSTART + 1, RLENGTH - 1)
    found = substr(found, 1, RSTART - 1) substr(found, RSTART + RLENGTH)
    counters[++na] = "SANS EFFET : " t " : valeur courante " value
  }
  sub(/^\) /, "", expected)
  sub(/^\) /, "", found)
  if (expected != found)
    block(t, "options de table différentes (moteur, jeu ou collation) : attendu « " expected " », trouvé « " found " »")
}
function version_of(line) { return match(line, /Version[0-9]+/) ? substr(line, RSTART, RLENGTH) : line }
BEGIN { doctrine = "doctrine_migration_versions" }
FNR == 1 { current = ""; inside = 0 }
FILENAME == ARGV[1] {
  if ($0 ~ /^INSERT INTO `doctrine_migration_versions`/) { inserting = 1; next }
  if (inserting) {
    if (match($0, /Version[0-9]+/)) expected_version[substr($0, RSTART, RLENGTH)] = 1
    if ($0 ~ /;[ \t]*$/) inserting = 0
    next
  }
  parse("ref", $0)
  next
}
FILENAME == ARGV[2] { parse("base", $0); next }
FILENAME == ARGV[3] { split($0, f, "\t"); type[f[1]] = f[2]; existing[++nexisting] = f[1]; next }
FILENAME == ARGV[4] { split($0, f, "\t"); trigger_table[++ntriggers] = f[1]; trigger_name[ntriggers] = f[2]; next }
FILENAME == ARGV[5] {
  if ($0 == "@@lues") versions_read = 1
  else found_version[version_of($0)] = 1
  next
}
END {
  for (i = 1; i <= ntables; i++) {
    t = order[i]
    isref[t] = 1
    if (!(t in type)) { block(t, "table absente"); continue }
    if (type[t] != "BASE TABLE") { block(t, "n est pas une table ordinaire (" type[t] ")"); continue }
    compare_columns(t)
    if (primary["ref", t] != primary["base", t])
      block(t, "clé primaire différente : attendu « " primary["ref", t] " », trouvé « " primary["base", t] " »")
    compare_objects(t)
    compare_options(t)
  }
  if (versions_read) {
    for (v in expected_version) if (!(v in found_version)) missing++
    for (v in found_version) if (!(v in expected_version)) extra++
    if (missing || extra)
      benign(doctrine, "contenu différent (" missing + 0 " version(s) absente(s), " extra + 0 " en trop)")
  }
  for (i = 1; i <= ntriggers; i++)
    if (trigger_table[i] in isref)
      block(trigger_table[i], "déclencheur `" trigger_name[i] "` sur une table de référence")
  for (i = 1; i <= nexisting; i++) {
    t = existing[i]
    if (!(t in isref) && t != "flyway_schema_history") benign(t, "table en trop, ignorée")
  }
  for (i = 1; i <= nb; i++) print blocking[i]
  for (i = 1; i <= nw; i++) print harmless[i]
  for (i = 1; i <= na; i++) print counters[i]
  print "@@FIN " nb + 0 " " nw + na
}
'

# Affiche les écarts ; pose « blocking_count », « harmless_count » et « table_count ».
compare_schema() {
  local line t types out last
  require_trigger_privilege

  read_list "$work/tables" "SELECT TABLE_NAME, TABLE_TYPE FROM information_schema.TABLES
WHERE TABLE_SCHEMA = '$db' ORDER BY TABLE_NAME;"
  read_list "$work/triggers" "SELECT EVENT_OBJECT_TABLE, TRIGGER_NAME FROM information_schema.TRIGGERS
WHERE EVENT_OBJECT_SCHEMA = '$db' ORDER BY EVENT_OBJECT_TABLE, TRIGGER_NAME;"
  types=$'\n'$(<"$work/tables")$'\n'
  table_count=0
  while IFS= read -r line; do
    [ -z "$line" ] || table_count=$((table_count + 1))
  done <"$work/tables"

  : >"$work/definitions"
  : >"$work/versions"
  local expected=0
  while IFS= read -r line; do
    case "$line" in
      'CREATE TABLE `'*) ;;
      *) continue ;;
    esac
    expected=$((expected + 1))
    t=${line#*\`}
    t=${t%%\`*}
    case "$types" in
      *$'\n'"$t"$'\t'"BASE TABLE"$'\n'*) ;;
      *) continue ;;
    esac
    out=$(query "SHOW CREATE TABLE \`$t\`;") || die "définition de la table « $t » illisible."
    case "$out" in
      *"CREATE TABLE \`$t\` ("*$'\n'") "*) ;;
      *) die "définition vide ou inattendue pour la table « $t »." ;;
    esac
    printf '%s\n' "$out" >>"$work/definitions"
    if [ "$t" = doctrine_migration_versions ]; then
      case "$out" in
        *$'\n  `version` '*)
          read_list "$work/versions" "SELECT \`version\` FROM \`$t\` ORDER BY \`version\`;"
          echo '@@lues' >>"$work/versions"
          ;;
      esac
    fi
  done <"$reference"
  [ "$expected" -gt 0 ] || die "aucune table dans la référence."

  out=$(LC_ALL=C awk "$compare_program" \
    "$reference" "$work/definitions" "$work/tables" "$work/triggers" "$work/versions") ||
    die "comparaison des schémas en échec."
  last=${out##*$'\n'}
  case "$last" in
    "@@FIN "*) ;;
    *) die "comparaison des schémas incomplète." ;;
  esac
  [ "$out" = "$last" ] || printf '%s\n' "${out%$'\n'*}"
  read -r _ blocking_count harmless_count <<<"$last"
}

refuse() {
  echo "db-schema : REFUS : $blocking_count écart(s) bloquant(s) avec la référence. Rien n'a été écrit dans la base."
  if [ "$table_count" = 0 ]; then
    echo "db-schema : la base « $db » est vide : une base neuve est créée par initdb au premier démarrage d'un" \
      "volume db_data neuf (vérifier DB_NAME et le volume utilisé)."
  else
    echo "db-schema : à faire : sauvegarder la base, corriger chaque objet cité pour qu'il corresponde à" \
      "docker/mariadb/initdb.d/05-taskora-schema.sql, puis relancer « db-schema check »."
  fi
  exit 1
}

# ------------------------------------------------------------------ historique Flyway

# Pose « history » (0 ou 1), « baselines » et « failed ».
read_history() {
  read_count "SELECT COUNT(*) FROM information_schema.TABLES
WHERE TABLE_SCHEMA = '$db' AND TABLE_NAME = 'flyway_schema_history';"
  history=$count
  baselines=0
  failed=0
  [ "$history" != 0 ] || return 0
  read_count "SELECT COUNT(*) FROM flyway_schema_history WHERE type = 'BASELINE' AND success = 1;"
  baselines=$count
  read_count "SELECT COUNT(*) FROM flyway_schema_history WHERE success = 0;"
  failed=$count
}

run_flyway() { # commande Flyway
  local code=0
  # Flyway écrit dans le dossier courant : seul /tmp est inscriptible. Aucun accès Internet : contrôle de mise
  # à jour coupé ici, télémétrie par REDGATE_DISABLE_TELEMETRY (Dockerfile).
  (
    cd "$work"
    FLYWAY_URL="jdbc:mariadb://$host:$port/$db" FLYWAY_USER="$user" FLYWAY_PASSWORD="$password" \
      flyway -skipCheckForUpdate \
      -defaultSchema="$db" \
      -locations="filesystem:$migrations" \
      -baselineVersion=1 \
      -baselineOnMigrate=false \
      -cleanDisabled=true \
      -validateMigrationNaming=true \
      -placeholderReplacement=false \
      -outOfOrder=false \
      "$1"
  ) || code=$?
  [ "$code" != 0 ] || return 0
  [ "$code" -lt 126 ] || die "Flyway n'a pas pu s'exécuter (code $code)."
  echo "db-schema : ÉCHEC de « flyway $1 » (code $code)."
  if [ "$1" = migrate ]; then
    echo "db-schema : le DDL MariaDB n'est pas transactionnel. À faire : remettre la base en état (au besoin" \
      "depuis la sauvegarde), corriger la migration, reconstruire l'image, puis « db-schema repair » et" \
      "« db-schema »."
  fi
  exit 1
}

# ------------------------------------------------------------------ modes

wait_for_database
read_history

case "$mode" in
  check)
    if [ "$failed" != 0 ]; then
      echo "db-schema : REFUS : $failed migration(s) en échec dans flyway_schema_history. Rien n'a été écrit." \
        "Corriger la migration et la base, puis « db-schema repair »."
      exit 1
    fi
    if [ "$baselines" != 0 ]; then
      echo "db-schema : référence déjà posée ; pas de contrôle d'écart. Rien n'a été écrit."
      exit 0
    fi
    compare_schema
    [ "$blocking_count" = 0 ] || refuse
    echo "db-schema : schéma conforme à la référence ($harmless_count écart(s) sans effet) ; référence pas encore" \
      "posée. Contrôle en lecture seule : rien n'a été écrit."
    ;;
  migrate)
    if [ "$baselines" = 0 ]; then
      compare_schema
      [ "$blocking_count" = 0 ] || refuse
      echo "db-schema : schéma conforme à la référence ($harmless_count écart(s) sans effet) ; pose de la référence."
      run_flyway baseline
    fi
    run_flyway migrate
    echo "db-schema : base à jour."
    ;;
  repair)
    if [ "$history" = 0 ]; then
      echo "db-schema : aucun historique Flyway : rien à réparer. Rien n'a été écrit."
      exit 0
    fi
    run_flyway repair
    echo "db-schema : historique réparé ; relancer « db-schema » pour appliquer les migrations."
    ;;
esac
