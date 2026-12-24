#!/bin/bash
# Contrôle statique des scripts de bascule T1 : refuse un tube vers un grep qui s'arrête au premier résultat
# (-q, --quiet, --silent, -m, ou sortie vers /dev/null). Sous « set -o pipefail », l'émetteur qui écrit encore
# meurt de SIGPIPE et la condition devient fausse alors que la ligne est là : faux rouge, ou faux vert avec « ! ».
# « > /dev/null » est refusé aussi : GNU grep le détecte et s'arrête comme avec -q.
# A la place : V=$(commande) puis grep -q MOTIF <<< "$V" (et traiter l'échec de la commande : « illisible »).
# Usage : check-tubes.sh [FICHIER...]   (défaut : les scripts de la bascule T1). Code 1 si un tube est trouvé.
set -u -o pipefail
if [ "$#" = 0 ]; then
  cd "$(dirname "$0")" || exit 1
  set -- check-t2.sh check-notification.sh go-notification-n2.sh go-notification-t1.sh precontrole.sh session.sh \
    mesures-notification-n1-n7.sh rehearsal-notification-t1.sh
fi
# Argument de grep : texte entre apostrophes ou guillemets (un « | » y est permis), ou hors séparateurs.
ARG="('[^']*'|\"([^\"\\\\]|\\\\.)*\"|[^'\";&|)<>]|[0-9]?<<?<?|2>&1|2>)"
TUBE='(^|[^|>])\|&?[[:space:]]*(command[[:space:]]+)?[ef]?grep[[:space:]]'
ARRET="$TUBE($ARG*[[:space:]])?(-[A-Za-z]*[qm][A-Za-z0-9]*|--quiet|--silent|--max-count)"
NUL="$TUBE$ARG*(^|[^2])(&|1)?>>?[[:space:]]*/dev/null"
rc=0
for f in "$@"; do
  [ -r "$f" ] || { echo "illisible : $f"; rc=1; continue; }
  # Une commande coupée après « | » ou par « \ » est recollée ; les lignes de commentaire sont ignorées.
  joint=$(awk '/^[[:space:]]*#/ { next }
    { if (tampon == "") debut = NR; tampon = tampon $0 }
    /(^|[^|])\|[[:space:]]*$/ { next }
    /\\$/ { sub(/\\$/, "", tampon); next }
    { print debut ":" tampon; tampon = "" }
    END { if (tampon != "") print debut ":" tampon }' "$f") || { echo "illisible : $f"; rc=1; continue; }
  trouve=$(grep -E -e "$ARRET" -e "$NUL" <<< "$joint")
  case $? in
    0) rc=1; while IFS= read -r l; do echo "$f:$l"; done <<< "$trouve" ;;
    1) ;;
    *) echo "contrôle en échec : $f"; rc=1 ;;
  esac
done
[ "$rc" = 0 ] && echo "tubes : aucun vers un grep à arrêt anticipé ($# fichiers)"
exit "$rc"
