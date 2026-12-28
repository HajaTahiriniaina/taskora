#!/bin/bash
# Tests des preuves et invariants de la gateway (commun-gateway.sh) et de l'attente d'import (session.sh),
# avec des bouchons : aucune commande Docker réelle, aucun secret. Usage : test-gardes-gateway.sh
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées par le bash lancé
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
T=$(mktemp -d "${TMPDIR:-/tmp}/test-gardes-gateway.XXXXXX") || exit 1
ko=0
ok() { echo "OK    $*"; }
bad() { echo "ECHEC $*"; ko=1; }
expect() { if [ "$2" = "$3" ]; then ok "$1"; else bad "$1 : « $2 », attendu « $3 »"; fi; }
dit() { if grep -qF -- "$3" <<< "$2"; then ok "$1"; else bad "$1 : « $3 » absent"; fi; }
mkdir -p "$T/ops/scripts" "$T/a" "$T/n" "$T/i" "$T/checkout"

jouer() { # jouer CODE [ARGS...] : CODE après commun-gateway.sh ; sortie dans $G, code dans $R
  local code=$1
  shift
  G=$(env OPS="$T/ops/scripts" D="$T" CHECKOUT="$T/checkout" PROJET=taskora-gw-test \
    D_ATTACH="$T/a" D_NOTIF="$T/n" D_IMPORT="$T/i" \
    bash -c 'set -u -o pipefail; . "$0/commun-gateway.sh"; '"$code" "$OPS" "$@" 2>&1 < /dev/null)
  R=$?
}

# ---------------------------------------------------------------- invariants de board
complet="V1.open_card_positions=3 V3.card_seq_behind=0 V3.duplicate_numbers=0 V4.owner=0 V5.assignee_not_member=0 V7.card_list_board=0 V8.outbox_failed=0"
invariants() { # fichier -> code et nom de l'invariant fautif
  jouer 'invariants_nuls board "$1"; r=$?; echo "${INVARIANT:-}"; exit $r' "$1"
}
tr ' ' '\n' <<< "$complet" > "$T/board"
invariants "$T/board"
expect "board : invariants à zéro (V1 non exigé)" "$R" 0
for v in V3.card_seq_behind V3.duplicate_numbers V4.owner V5.assignee_not_member V7.card_list_board V8.outbox_failed; do
  tr ' ' '\n' <<< "$complet" | sed "s/^$v=0\$/$v=1/" > "$T/faux"
  invariants "$T/faux"
  expect "board : $v non nul refusé" "$R $G" "1 $v"
  tr ' ' '\n' <<< "$complet" | grep -v "^$v=" > "$T/faux"
  invariants "$T/faux"
  expect "board : $v absent refusé" "$R $G" "1 $v"
done

# ---------------------------------------------------------------- preuve d'import T2
for n in 1 2 3 4; do
  echo T > "$T/a/at$n-T0.txt"
  echo T > "$T/a/at$n-conforme.txt"
done
echo T1 > "$T/n/n1-T0.txt"
echo T2 > "$T/n/nt2-T0.txt"
echo T3 > "$T/n/nt3-T0.txt"
echo I1 > "$T/i/i1-T0.txt"
registre() {
  {
    for x in identity board-T1 board-T2 board-T3 board-T4 board-T5; do echo "CONFORME $x ref"; done
    echo "CONFORME notification-T1 T0=T1 ref"
    echo "CONFORME notification-T2 T0=T2 ref"
    echo "CONFORME notification-T3 T0=T3 ref"
    echo "CONFORME import-T1 T0=I1 ref"
    [ $# = 0 ] || echo "$1"
  } > "$T/ops/conformite-tranches.md"
}
preuves() { jouer 'conformite_tranches "$1"' "$1"; }
sans=$(printf 'API_GATEWAY_UPSTREAM=legacy\nIMPORT_T2_UPSTREAM=api:80')
avec=$(printf 'API_GATEWAY_UPSTREAM=legacy\nIMPORT_T2_UPSTREAM=import:8080')
registre
preuves "$sans"
expect "T2 sur api:80 : aucune preuve exigée" "$R" 0
preuves "$avec"
expect "T2 routée sans preuve : refus" "$R" 1
dit "T2 routée sans preuve : nommée" "$G" "tranche non conforme : import-T2"
echo I2 > "$T/i/i2-T0.txt"
registre "CONFORME import-T2 T0=ancien ref"
preuves "$avec"
expect "T2 routée, preuve d'une autre bascule : refus" "$R" 1
registre "CONFORME import-T2 T0=I2 ref"
preuves "$avec"
expect "T2 routée et prouvée" "$R" 0
preuves ""
expect "amont d'import T2 illisible : refus" "$R" 1

# ---------------------------------------------------------------- attente d'import : pas quand un rouge est acquis
attendre() { # attendre INITIALISATION : un 503 « import en cours » que rien ne suit
  : > "$T/appels"
  G=$(APPELS="$T/appels" bash -c '
    set -u -o pipefail
    TASKORA_PROJECT=taskora-gw-test TASKORA_CHECKOUT="$1" TASKORA_URL=x D="$1"
    . "$0/session.sh"
    docker() {
      echo appel >> "$APPELS"
      echo "x - - [28/Dec/2026:10:00:00 +0000] \"POST /api/import/trello HTTP/1.1\" 503 69 \"-\" \"-\" rt=20.001"
    }
    '"$1"'
    IMPORT_ATTENTE_S=1 import_attendre 2026-12-28T10:00:00Z' "$OPS" "$T/checkout" 2>&1)
  R=$?
  L=$(cat "$T/appels")
}
attendre ':'
expect "ko non défini : journal relu" "${L:+oui}" oui
attendre 'ko=0; KO=0'
expect "aucun rouge : journal relu" "${L:+oui}" oui
attendre 'ko=1'
expect "rouge acquis (ko) : aucune attente" "$R ${L:-rien}" "0 rien"
attendre 'KO=1'
expect "rouge acquis (KO) : aucune attente" "$R ${L:-rien}" "0 rien"

# Le contrôle à chaud est un autre processus : le go doit lui transmettre son rouge. On rejoue la ligne qui
# précède l'appel et l'appel, avec un contrôle factice qui affiche l'attente reçue.
mkdir -p "$T/faux-ops"
for s in go-import-t1 go-notification-t1 go-notification-t2 go-notification-t3; do
  appel=$(grep -B1 -E '^bash "\$OPS/check-[a-z0-9-]+\.sh" chaud ' "$OPS/$s.sh")
  nom=$(sed -nE 's/^bash "\$OPS\/(check-[a-z0-9-]+\.sh)".*/\1/p' <<< "$appel")
  [ -n "$nom" ] || { bad "$s : appel du contrôle à chaud introuvable"; continue; }
  printf 'echo "attente=${IMPORT_ATTENTE_S:-defaut}"\n' > "$T/faux-ops/$nom"
  for k in 0 1; do
    G=$(env -u IMPORT_ATTENTE_S OPS="$T/faux-ops" T0=x bash -c 'set -u; bad() { :; }; ko=$1; eval "$2"' sh "$k" "$appel" 2>&1)
    attendu=defaut
    [ "$k" = 0 ] || attendu=0
    expect "$s, ko=$k : attente transmise au contrôle à chaud" "$G" "attente=$attendu"
  done
done

rm -rf "${T:?}"
[ "$ko" = 0 ] && echo "gardes-gateway : tout vert" || echo "gardes-gateway : ROUGE"
exit "$ko"
