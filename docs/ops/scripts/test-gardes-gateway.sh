#!/bin/bash
# Tests de la pile relevée par les contrôles (commun-gateway.sh, session.sh), Symfony présent, arrêté ou
# supprimé, et de l'attente d'import (session.sh), avec des bouchons : aucune commande Docker réelle, aucun secret. Usage : test-gardes-gateway.sh
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées par le bash lancé
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
T=$(mktemp -d "${TMPDIR:-/tmp}/test-gardes-gateway.XXXXXX") || exit 1
ko=0
ok() { echo "OK    $*"; }
bad() { echo "ECHEC $*"; ko=1; }
expect() { if [ "$2" = "$3" ]; then ok "$1"; else bad "$1 : « $2 », attendu « $3 »"; fi; }
dit() { if grep -qF -- "$3" <<< "$2"; then ok "$1"; else bad "$1 : « $3 » absent"; fi; }
mkdir -p "$T/checkout" "$T/shims"

# ---------------------------------------------------------------- retrait de Symfony : api présent, arrêté, supprimé
# Faux docker : « ps » liste api selon STUB_API (marche, arrete, absent ; ko = liste illisible) ; un conteneur
# supprimé n'a ni inspect ni logs.
cat > "$T/shims/docker" << 'STUB'
#!/bin/sh
a="$*"
case "$1" in
  ps)
    [ "${STUB_API:-marche}" != ko ] || exit 1
    case "$a" in *-api-1*)
      case "${STUB_API:-marche}" in
        marche) echo abc ;;
        arrete) case "$a" in "ps -aq "*) echo abc ;; esac ;;
      esac ;;
    esac ;;
  inspect)
    case "$a" in *-api-1*) [ "${STUB_API:-marche}" != absent ] || exit 1 ;; esac
    case "$a" in
      *running=*)
        r=true
        case "$2" in *-api-1) [ "${STUB_API:-marche}" != arrete ] || r=false ;; esac
        echo "running=$r restarts=0 oom=false health=healthy" ;;
      *) echo "img cree demarre" ;;
    esac ;;
  logs)
    case "$a" in
      *-api-1*) [ "${STUB_API:-marche}" != absent ] || exit 1; echo "info rien" ;;
      *-web-1*) echo '10.0.0.1 - - [x] "GET / HTTP/1.1" 200 12' ;;
      *-gateway-1*) echo '- - GET /api/boards 401 BOARD_T1 3ms' ;;
      *) echo "INFO rien" ;;
    esac ;;
  *) exit 1 ;;
esac
STUB
chmod +x "$T/shims/docker"
jouer() { # jouer ETAT_API CODE : CODE après session.sh et commun-gateway.sh ; sortie dans $G, code dans $R
  G=$(env STUB_API="$1" PATH="$T/shims:$PATH" TASKORA_PROJECT=taskora-gw-test TASKORA_CHECKOUT="$T/checkout" \
    TASKORA_URL=http://127.0.0.1:1 D="$T" OPS="$OPS" \
    bash -c 'set -u -o pipefail; . "$0/session.sh"; . "$0/commun-gateway.sh"; '"$2" "$OPS" 2>&1 < /dev/null)
  R=$?
}
for etat in marche arrete absent; do
  jouer "$etat" 'ids'
  expect "$etat : ids lisibles" "$R" 0
  n=0
  grep -q '^api ' <<< "$G" && n=1
  attendu=1
  [ "$etat" != absent ] || attendu=0
  expect "$etat : api dans ids" "$n" "$attendu"
  jouer "$etat" 'etat_conteneurs $(pile_gw)'
  expect "$etat : état de la pile vert" "$R" 0
  n=0
  grep -q '^api:' <<< "$G" && n=1
  attendu=0
  [ "$etat" != marche ] || attendu=1
  expect "$etat : api dans la pile contrôlée" "$n" "$attendu"
  jouer "$etat" 'journaux_gw 2026-12-28T10:00:00Z'
  expect "$etat : journaux verts" "$R" 0
done
jouer ko 'ids'
expect "liste illisible : ids en échec" "$R" 1
jouer ko 'journaux_gw 2026-12-28T10:00:00Z'
expect "liste illisible : journaux rouges" "$R" 1
jouer ko 'pile_gw'
expect "liste illisible : pile en échec" "$R" 1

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

rm -rf "${T:?}"
[ "$ko" = 0 ] && echo "gardes-gateway : tout vert" || echo "gardes-gateway : ROUGE"
exit "$ko"
