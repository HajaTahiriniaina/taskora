#!/bin/bash
# Gardes des portes de la chaîne qui suit le déploiement commun, avec des bouchons (aucun Docker). macOS :
# bash 3.2 et date BSD. Usage : test-gardes-chaine.sh   ; code 0 si tout est vert.
# shellcheck disable=SC2016 # motifs littéraux
# shellcheck disable=SC2034 # PROJET, IMPORT_MARGE, WEB, BOARD et IMP sont lus par le bloc évalué
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
ko=0
ok() { echo "OK    $*"; }
bad() { echo "ECHEC $*"; ko=1; }
expect() { if [ "$2" = "$3" ]; then ok "$1"; else bad "$1 : « $2 », attendu « $3 »"; fi; }

# Porte « état présent » d'import T1 : la fenêtre jugée commence 180 s APRES le dernier démarrage de web, board
# ou import. Sans cette marge, les 502 du démarrage de board (déploiement commun) la rendent rouge une heure.
bloc=$(awk '/^echo "== 6\./ { f = 1; next } f { print } f && /^echo "depuis \$DEPUIS"/ { exit }' "$OPS/go-import-t1.sh")
[ -n "$bloc" ] || bad "bloc « == 6 » de go-import-t1.sh introuvable"
il_y_a() { date -u -v-"$1"S +%Y-%m-%dT%H:%M:%S; }
plus() { date -j -u -v+"$2"S -f '%Y-%m-%dT%H:%M:%S' "$1" +%Y-%m-%dT%H:%M:%SZ; }
porte() { # porte WEB BOARD IMPORT [MARGE] : sortie du bloc
  (
    PROJET=t
    unset IMPORT_MARGE
    [ -z "${4:-}" ] || IMPORT_MARGE=$4
    stop() { echo "ARRET : $*"; exit 1; }
    docker() {
      local v
      case "$2" in t-web-1) v=$WEB ;; t-board-1) v=$BOARD ;; *) v=$IMP ;; esac
      [ "$v" != illisible ] || return 1
      echo "$v.123456789Z"
    }
    WEB=$1 BOARD=$2 IMP=$3
    eval "$bloc"
  ) 2>&1
}

b=$(il_y_a 300)
expect "board recréé il y a 5 min : fenêtre 180 s après son démarrage" "$(porte "$(il_y_a 600)" "$b" "$(il_y_a 900)")" "depuis $(plus "$b" 180)"
v=$(il_y_a 7200)
h1=$(date -u -v-1H +%s)
s=$(porte "$v" "$v" "$v")
s=$(date -j -u -f '%Y-%m-%dT%H:%M:%SZ' "${s#depuis }" +%s 2> /dev/null) || s=0
if [ $((s - h1)) -ge 0 ] && [ $((s - h1)) -le 5 ]; then ok "rien de recréé depuis 2 h : dernière heure"; else bad "rien de recréé depuis 2 h : écart de $((s - h1)) s avec la dernière heure"; fi
b=$(il_y_a 60)
s=$(porte "$v" "$b" "$v")
expect "board recréé il y a 1 min : arrêt qui dit quand relancer" "$s" "ARRET : un service vient d'être recréé : relancer après $(plus "$b" 180)"
expect "répétition (IMPORT_MARGE=0) : fenêtre au démarrage" "$(porte "$v" "$b" "$v" 0)" "depuis ${b}Z"
expect "board illisible : arrêt" "$(porte "$v" illisible "$v")" "ARRET : board illisible"

[ "$ko" = 0 ] && echo "gardes de la chaîne : tout vert" || echo "gardes de la chaîne : ROUGE"
exit "$ko"
