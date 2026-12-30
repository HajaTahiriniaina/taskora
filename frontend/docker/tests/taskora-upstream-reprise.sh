#!/usr/bin/env bash
# Tests de taskora-upstream sans docker ni nginx : le fichier d'amonts à quatre clés (D-AMONTS-FIXES) et la
# reprise d'un fichier écrit par une version antérieure. Le script est lancé par « sh » avec UPSTREAMS_DIR
# dans un dossier temporaire ; les fichiers anciens sont écrits par les copies des anciens scripts gardées
# dans fixtures/. Aucune commande « set » acceptée ici (elle exige nginx) : voir les tests de routage.
# Usage : taskora-upstream-reprise.sh [script à tester]
set -u -o pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SCRIPT="${1:-$HERE/../taskora-upstream}"
WORK="$(mktemp -d)" || exit 1
trap 'rm -rf "${WORK:?}"' EXIT
TOOLS="$PATH"
# macOS n'a pas « flock » : doublure (le verrou réel est contrôlé par taskora-upstream-migration.sh).
if ! command -v flock > /dev/null 2>&1; then
  mkdir "$WORK/bin" || exit 1
  printf '#!/bin/sh\nexit 0\n' > "$WORK/bin/flock"
  chmod +x "$WORK/bin/flock"
  TOOLS="$WORK/bin:$PATH"
fi

RED=0
CHECKS=0
ko() {
  echo "ÉCHEC : $*" >&2
  RED=$((RED + 1))
}
expect() { # libellé, obtenu, attendu
  CHECKS=$((CHECKS + 1))
  [ "$2" = "$3" ] || ko "$1 : « $2 », attendu « $3 »"
}
has() { # libellé, texte, extrait
  CHECKS=$((CHECKS + 1))
  case "$2" in *"$3"*) ;; *) ko "$1 : « $3 » absent de : $2" ;; esac
}
lacks() {
  CHECKS=$((CHECKS + 1))
  case "$2" in *"$3"*) ko "$1 : « $3 » présent dans : $2" ;; esac
}

NEW_KEYS="IDENTITY_WRITE_FREEZE TRASH_PURGE_OWNER API_GATEWAY_UPSTREAM GATEWAY_LOGIN_LIMIT"
REMOVED="IDENTITY_UPSTREAM BOARD_T1_UPSTREAM BOARD_T2_UPSTREAM BOARD_T3_UPSTREAM BOARD_T4_UPSTREAM BOARD_T5_UPSTREAM ATTACHMENT_T1_UPSTREAM ATTACHMENT_T2_UPSTREAM ATTACHMENT_T3_UPSTREAM ATTACHMENT_T4_UPSTREAM NOTIFICATION_T1_UPSTREAM NOTIFICATION_T2_UPSTREAM NOTIFICATION_T3_UPSTREAM IMPORT_T1_UPSTREAM IMPORT_T2_UPSTREAM"
# Ordre des 19 clés des fichiers d'avant.
OLD_KEYS="IDENTITY_UPSTREAM IDENTITY_WRITE_FREEZE BOARD_T1_UPSTREAM BOARD_T2_UPSTREAM BOARD_T3_UPSTREAM BOARD_T4_UPSTREAM BOARD_T5_UPSTREAM ATTACHMENT_T1_UPSTREAM ATTACHMENT_T2_UPSTREAM ATTACHMENT_T3_UPSTREAM ATTACHMENT_T4_UPSTREAM TRASH_PURGE_OWNER NOTIFICATION_T1_UPSTREAM NOTIFICATION_T2_UPSTREAM NOTIFICATION_T3_UPSTREAM IMPORT_T1_UPSTREAM IMPORT_T2_UPSTREAM API_GATEWAY_UPSTREAM GATEWAY_LOGIN_LIMIT"
MANDATORY="IDENTITY_UPSTREAM IDENTITY_WRITE_FREEZE BOARD_T1_UPSTREAM BOARD_T2_UPSTREAM BOARD_T3_UPSTREAM BOARD_T4_UPSTREAM BOARD_T5_UPSTREAM"

var_of() {
  case "$1" in
    IDENTITY_WRITE_FREEZE) echo identity_write_freeze ;;
    TRASH_PURGE_OWNER) echo trash_purge_owner ;;
    GATEWAY_LOGIN_LIMIT) echo gateway_login_limit ;;
    *) echo "upstream_$(echo "${1%_UPSTREAM}" | tr '[:upper:]' '[:lower:]')" ;;
  esac
}
header() {
  printf '%s\n' '# Géré par taskora-upstream (frontend/docker/taskora-upstream). Ne pas modifier à la main :'
  printf '%s\n' '# commuter par « docker compose exec web taskora-upstream set CLE=valeur ».'
}
# Fichier à quatre clés attendu : gel, purge, gateway, limite.
new_file() {
  header
  printf 'map "" $identity_write_freeze { default "%s"; }\n' "$1"
  printf 'map "" $trash_purge_owner { default "%s"; }\n' "$2"
  printf 'map "" $upstream_api_gateway { default "%s"; }\n' "$3"
  printf 'map "" $gateway_login_limit { default "%s"; }\n' "$4"
}
# Ligne d'une clé d'un fichier d'avant ; valeur prise dans les paires « CLE=valeur », sinon $DEF.
DEF=api:80
old_file() { # "clés du fichier", paires
  local keys="$1" key pair value
  shift
  header
  for key in $keys; do
    case "$key" in
      IDENTITY_WRITE_FREEZE | GATEWAY_LOGIN_LIMIT) value=off ;;
      TRASH_PURGE_OWNER) value=board ;;
      API_GATEWAY_UPSTREAM) value=gateway:8080 ;;
      *) value="$DEF" ;;
    esac
    for pair in "$@"; do
      [ "${pair%%=*}" != "$key" ] || value="${pair#*=}"
    done
    printf 'map "" $%s { default "%s"; }\n' "$(var_of "$key")" "$value"
  done
}

D=""
new_dir() { D="$(mktemp -d "$WORK/d.XXXXXX")" || exit 1; }
F() { echo "$D/upstreams.conf"; }
# run <script> [VAR=val...] -- arguments ; environnement vide hormis PATH. Sortie : OUT ; code : RC.
run() {
  local script="$1" env=()
  shift
  while [ "$1" != -- ]; do
    env+=("$1")
    shift
  done
  shift
  RC=0
  OUT="$(env -i PATH="$TOOLS" UPSTREAMS_DIR="$D" ${env[@]+"${env[@]}"} sh "$script" "$@" 2>&1)" || RC=$?
}
now() { run "$SCRIPT" "$@"; }
stamp() {
  ls -li "$(F)" 2> /dev/null
  cksum < "$(F)" 2> /dev/null
}
age() { touch -t 202001010000 "$(F)"; }
content() { cat "$(F)" 2> /dev/null; }
shown() {
  now -- show
  echo "$OUT" | tr '\n' ' '
}
line() { echo "IDENTITY_WRITE_FREEZE=$1 TRASH_PURGE_OWNER=$2 API_GATEWAY_UPSTREAM=$3 GATEWAY_LOGIN_LIMIT=$4 "; }

# Environnement d'un .env qui porte encore toutes les anciennes clés.
STALE=()
for k in $REMOVED; do STALE+=("$k=api:80"); done

# ------------------------------------------------------------------ volume neuf
new_dir
now -- init
expect "neuf : code" "$RC" 0
expect "neuf : fichier à quatre clés" "$(content)" "$(new_file off board gateway:8080 off)"
expect "neuf : show" "$(shown)" "$(line off board gateway:8080 off)"

new_dir
now "${STALE[@]}" -- init
expect "neuf, anciennes clés à api:80 : code" "$RC" 0
expect "neuf, anciennes clés à api:80 : sans effet" "$(content)" "$(new_file off board gateway:8080 off)"
for k in $REMOVED; do lacks "neuf, anciennes clés : $k non citée" "$OUT" "$k"; done

new_dir
now IDENTITY_WRITE_FREEZE=on TRASH_PURGE_OWNER=none API_GATEWAY_UPSTREAM=legacy GATEWAY_LOGIN_LIMIT=on -- init
expect "neuf, on none legacy on : fichier" "$(content)" "$(new_file on none legacy on)"

for bad in TRASH_PURGE_OWNER=api API_GATEWAY_UPSTREAM=api:80 GATEWAY_LOGIN_LIMIT=true IDENTITY_WRITE_FREEZE=1; do
  new_dir
  now "$bad" -- init
  [ "$RC" != 0 ] || ko "neuf : $bad accepté"
  [ ! -e "$(F)" ] || ko "neuf : fichier écrit malgré $bad"
done

# ------------------------------------------------------------------ reprise : une version de script par cas
# reprise <libellé> <script qui écrit> <attendu : gel purge gateway limite> [VAR=val... d'écriture]
reprise() {
  local label="$1" old="$2" freeze="$3" purge="$4" gateway="$5" limit="$6" k before written
  shift 6
  new_dir
  run "$old" "$@" -- init
  expect "$label : écrit par l'ancien script" "$RC" 0
  written="$(content)"
  age
  now "${STALE[@]}" -- init
  expect "$label : reprise, code ($OUT)" "$RC" 0
  expect "$label : fichier repris" "$(content)" "$(new_file "$freeze" "$purge" "$gateway" "$limit")"
  has "$label : WARN" "$OUT" "WARN"
  has "$label : migration annoncée" "$OUT" "MIGRÉ"
  for k in $REMOVED; do
    case "$written" in
      *"\$$(var_of "$k") "*) has "$label : clé retirée nommée" "$OUT" "$k" ;;
    esac
  done
  lacks "$label : environnement des anciennes clés non lu" "$OUT" "(environnement) IGNORÉ"
  [ -z "$(find "$D" -name 'upstreams.conf.tmp.*')" ] || ko "$label : fichier temporaire laissé"
  expect "$label : show" "$(shown)" "$(line "$freeze" "$purge" "$gateway" "$limit")"
  age
  before="$(stamp)"
  now "${STALE[@]}" -- init
  expect "$label : second démarrage, code" "$RC" 0
  expect "$label : second démarrage, fichier inchangé" "$(stamp)" "$before"
  lacks "$label : second démarrage sans WARN" "$OUT" "WARN"
}
API80=()
for k in $REMOVED; do API80+=("$k=api:80"); done
reprise "a2b018a (15 clés, api:80)" "$HERE/fixtures/taskora-upstream-a2b018a" on none gateway:8080 off \
  "${API80[@]}" IDENTITY_WRITE_FREEZE=on TRASH_PURGE_OWNER=none
reprise "831a1c3 (19 clés, api:80, legacy)" "$HERE/fixtures/taskora-upstream-831a1c3" on none legacy on \
  "${API80[@]}" IDENTITY_WRITE_FREEZE=on TRASH_PURGE_OWNER=none API_GATEWAY_UPSTREAM=legacy GATEWAY_LOGIN_LIMIT=on
reprise "831a1c3 (19 clés, valeurs Java)" "$HERE/fixtures/taskora-upstream-831a1c3" off board gateway:8080 off \
  IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 \
  BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board \
  API_GATEWAY_UPSTREAM=gateway:8080
reprise "9902741 (19 clés, défauts)" "$HERE/fixtures/taskora-upstream-9902741" off board gateway:8080 off
reprise "9902741 (19 clés, on none legacy on)" "$HERE/fixtures/taskora-upstream-9902741" on none legacy on \
  IDENTITY_WRITE_FREEZE=on TRASH_PURGE_OWNER=none API_GATEWAY_UPSTREAM=legacy GATEWAY_LOGIN_LIMIT=on

# ------------------------------------------------------------------ reprise : fichiers incomplets d'avant
K11="$MANDATORY ATTACHMENT_T1_UPSTREAM ATTACHMENT_T2_UPSTREAM ATTACHMENT_T3_UPSTREAM ATTACHMENT_T4_UPSTREAM"
K12="$K11 TRASH_PURGE_OWNER"
K17="$K12 NOTIFICATION_T1_UPSTREAM NOTIFICATION_T2_UPSTREAM NOTIFICATION_T3_UPSTREAM IMPORT_T1_UPSTREAM IMPORT_T2_UPSTREAM"
incomplete() { # libellé, "clés", attendu (4), paires du fichier
  local label="$1" keys="$2" freeze="$3" purge="$4" gateway="$5" limit="$6"
  shift 6
  new_dir
  old_file "$keys" "$@" > "$(F)"
  now "${STALE[@]}" -- init
  expect "$label : code ($OUT)" "$RC" 0
  expect "$label : fichier" "$(content)" "$(new_file "$freeze" "$purge" "$gateway" "$limit")"
  case " $keys " in
    *" API_GATEWAY_UPSTREAM "*) ;;
    *) has "$label : secours nommé" "$OUT" "taskora-upstream set API_GATEWAY_UPSTREAM=legacy" ;;
  esac
}
incomplete "7 clés" "$MANDATORY" off board gateway:8080 off
incomplete "11 clés, gel" "$K11" on board gateway:8080 off IDENTITY_WRITE_FREEZE=on
incomplete "12 clés, none" "$K12" off none gateway:8080 off TRASH_PURGE_OWNER=none
incomplete "17 clés" "$K17" off board gateway:8080 off
incomplete "18 clés, legacy" "$K17 API_GATEWAY_UPSTREAM" off board legacy off API_GATEWAY_UPSTREAM=legacy
incomplete "trou au milieu" "$MANDATORY TRASH_PURGE_OWNER GATEWAY_LOGIN_LIMIT" off none gateway:8080 on \
  TRASH_PURGE_OWNER=none GATEWAY_LOGIN_LIMIT=on
incomplete "clé retirée à une valeur quelconque" "$OLD_KEYS" off board gateway:8080 off BOARD_T1_UPSTREAM=ailleurs:9999 \
  IDENTITY_UPSTREAM=api:8000 IMPORT_T2_UPSTREAM=api:0080

# ------------------------------------------------------------------ refus : le fichier reste tel quel
refused() { # libellé, extrait attendu ; fichier déjà posé
  local label="$1" before
  age
  before="$(stamp)"
  now -- init
  [ "$RC" != 0 ] || ko "$label : démarrage accepté"
  has "$label" "$OUT" "$2"
  expect "$label : fichier intact" "$(stamp)" "$before"
}
new_dir
{ old_file "$OLD_KEYS"; echo '# ligne ajoutée à la main'; } > "$(F)"
refused "ancien fichier, ligne ajoutée" "ERREUR"
new_dir
old_file "$OLD_KEYS" | grep -v upstream_board_t3 > "$(F)"
refused "ancien fichier sans BOARD_T3" "BOARD_T3_UPSTREAM"
new_dir
{ old_file "$OLD_KEYS"; echo 'map "" $upstream_board_t1 { default "board:8080"; }'; } > "$(F)"
refused "ancien fichier, ligne en double" "ERREUR"
new_dir
old_file "$OLD_KEYS" API_GATEWAY_UPSTREAM=api:80 > "$(F)"
refused "ancien fichier, gateway api:80" "API_GATEWAY_UPSTREAM"
new_dir
old_file "$OLD_KEYS" GATEWAY_LOGIN_LIMIT=true > "$(F)"
refused "ancien fichier, limite true" "GATEWAY_LOGIN_LIMIT"
new_dir
new_file off board gateway:8080 off | grep -v gateway_login_limit > "$(F)"
refused "fichier à quatre clés amputé" "GATEWAY_LOGIN_LIMIT"
new_dir
{ new_file off board gateway:8080 off; echo 'map "" $upstream_board_t1 { default "board:8080"; }'; } > "$(F)"
refused "fichier à quatre clés plus une ancienne ligne" "ERREUR"
new_dir
new_file off board board:8080 off > "$(F)"
refused "fichier à quatre clés, gateway invalide" "API_GATEWAY_UPSTREAM"

# ------------------------------------------------------------------ TRASH_PURGE_OWNER=api
for keys in "$OLD_KEYS" "$NEW_KEYS"; do
  new_dir
  old_file "$keys" TRASH_PURGE_OWNER=api API_GATEWAY_UPSTREAM=legacy > "$(F)"
  refused "purge api ($(echo "$keys" | wc -w | tr -d ' ') clés)" "TRASH_PURGE_OWNER=api refusé"
  has "purge api : réparation nommée" "$OUT" "web init --replace-api"
  now "${STALE[@]}" -- init --replace-api
  expect "purge api : --replace-api, code ($OUT)" "$RC" 0
  expect "purge api : --replace-api, fichier" "$(content)" "$(new_file off board legacy off)"
  has "purge api : remplacement annoncé" "$OUT" "TRASH_PURGE_OWNER"
  age
  before="$(stamp)"
  now -- init --replace-api
  expect "purge api : rejeu, code" "$RC" 0
  expect "purge api : rejeu, inchangé" "$(stamp)" "$before"
done

# ------------------------------------------------------------------ « show » et « set »
new_dir
old_file "$OLD_KEYS" > "$(F)"
age
before="$(stamp)"
now -- show
[ "$RC" != 0 ] || ko "show : ancien fichier accepté (seul « init » convertit)"
now -- set GATEWAY_LOGIN_LIMIT=on
[ "$RC" != 0 ] || ko "set : ancien fichier accepté"
expect "show et set : ancien fichier intact" "$(stamp)" "$before"

new_dir
now -- init
age
before="$(stamp)"
for k in $REMOVED; do
  now -- set "$k=$(echo "${k%%_*}" | tr '[:upper:]' '[:lower:]'):8080"
  [ "$RC" != 0 ] || ko "set $k accepté"
  has "set $k : message" "$OUT" "$k : clé supprimée : adresse fixe"
done
now -- set GATEWAY_LOGIN_LIMIT=on BOARD_T1_UPSTREAM=api:80
[ "$RC" != 0 ] || ko "set : clé retirée acceptée avec une autre"
has "set, avec une autre clé : message" "$OUT" "clé supprimée : adresse fixe"
now -- set TRASH_PURGE_OWNER=api
[ "$RC" != 0 ] || ko "set TRASH_PURGE_OWNER=api accepté"
has "set purge api : correction" "$OUT" "TRASH_PURGE_OWNER=board"
expect "set refusés : fichier intact" "$(stamp)" "$before"

# ------------------------------------------------------------------ retour à l'image d'avant
# Elle refuse le fichier à quatre clés ; « init --from-env » (le sien) le lui réécrit.
new_dir
now API_GATEWAY_UPSTREAM=legacy -- init
run "$HERE/fixtures/taskora-upstream-9902741" -- init
[ "$RC" != 0 ] || ko "retour : l'ancien script lit le fichier à quatre clés"
run "$HERE/fixtures/taskora-upstream-9902741" API_GATEWAY_UPSTREAM=legacy -- init --from-env
expect "retour : « init --from-env » de l'ancien script" "$RC" 0

[ "$CHECKS" -gt 0 ] || ko "aucun contrôle joué"
if [ "$RED" != 0 ]; then
  echo "taskora-upstream-reprise : $RED échec(s) sur $CHECKS contrôles." >&2
  exit 1
fi
echo "taskora-upstream-reprise : $CHECKS contrôles réussis."
