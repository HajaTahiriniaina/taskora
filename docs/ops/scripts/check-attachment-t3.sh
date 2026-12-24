#!/bin/bash
# Contrôle après la bascule de T3 d'attachment (plan-deploiement-attachment-T3.md §5).
# Lit la pile de production (docker, journaux, base en lecture) : fait partie d'un go. Nombres et états
# seulement. Usage : check-attachment-t3.sh chaud|essai [T0_UTC]
#   chaud : contrôles techniques (appelé par go-attachment-t3.sh)
#   essai : APRES l'essai réel ; exige en plus la trace des gestes.
# Code de sortie : 0 conforme, 1 au moins un critère rouge (ou usage), 2 seul l'essai est incomplet.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
set -u -o pipefail
N=3
OPS=$(cd "$(dirname "$0")" && pwd)
export D="${D_ATTACH:-$HOME/taskora-backups/bascule-attachment}"
stop() { echo "ARRET : $*"; exit 1; }
# shellcheck source=session.sh
. "$OPS/session.sh" || exit 1
# shellcheck source=commun-attachment.sh
. "$OPS/commun-attachment.sh" || exit 1
# shellcheck source=commun-attachment-t24.sh
. "$OPS/commun-attachment-t24.sh" || exit 1
att24_controle_debut "${1:-}" "${2:-}"
if [ "$MODE" = essai ]; then
  a=$(g '"POST /api/cards/[0-9]+/attachments HTTP/[^"]*" 201 ')
  d=$(g '"GET /api/attachments/[0-9]+/preview HTTP/[^"]*" 200 ')
  v=$(g '"GET /uploads/[0-9]{4}/[0-9]{2}/[a-f0-9]{32}/apercu\.pdf HTTP/[^"]*" (200|301|302|304) ')
  i=$(att24_images)
  p=$(att24_pdf)
  s=$(g '"DELETE /api/attachments/[0-9]+ HTTP/[^"]*" 204 ')
  echo "essai (depuis T0) : envois $a ; aperçus de document $d, PDF converti affiché $v ; aperçus image $i, PDF $p ; suppressions $s"
  [ "$a" -ge 1 ] || manque "envoi d'un document neuf"
  [ "$d" -ge 1 ] && [ "$v" -ge 1 ] || manque "aperçu d'un document Word ou PowerPoint"
  [ "$i" -ge 1 ] || manque "aperçu d'image"
  [ "$p" -ge 1 ] || manque "aperçu de PDF"
  [ "$s" -ge 1 ] || manque "suppression"
fi
att24_controle_fin
