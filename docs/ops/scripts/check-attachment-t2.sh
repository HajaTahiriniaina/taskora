#!/bin/bash
# Contrôle après la bascule de T2 d'attachment (plan-deploiement-attachment-T2.md §5).
# Lit la pile de production (docker, journaux, base en lecture) : fait partie d'un go. Nombres et états
# seulement. Usage : check-attachment-t2.sh chaud|essai [T0_UTC]
#   chaud : contrôles techniques (appelé par go-attachment-t2.sh)
#   essai : APRES l'essai réel ; exige en plus la trace des gestes.
# Code de sortie : 0 conforme, 1 au moins un critère rouge (ou usage), 2 seul l'essai est incomplet.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
set -u -o pipefail
N=2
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
  a=$(att24_evenements AttachmentAdded)
  o=$(att24_evenements AttachmentAdded "a.mime_type regexp 'officedocument|opendocument|msword|ms-excel|ms-powerpoint'")
  s=$(att24_evenements AttachmentRemoved)
  i=$(att24_images)
  p=$(att24_pdf)
  # Le journal ne montre pas le corps d'un PATCH de carte : la couverture est lue en base, sur une pièce jointe
  # ajoutée par attachment-service depuis la bascule.
  c=$(dbq "select count(*) from taskora.card c join attachment.outbox_message o on o.aggregate_id=c.cover_attachment_id where o.type='AttachmentAdded' and o.occurred_at>='$T0SQL'" < /dev/null)
  echo "essai (depuis T0) : envois $a ; document bureautique $o ; aperçus image $i, PDF $p ; couverture $c ; suppressions $s"
  [ "$a" -ge 3 ] || manque "trois envois attendus (image, PDF, document)"
  [ "$o" -ge 1 ] || manque "aucun document bureautique envoyé et encore présent"
  [ "$i" -ge 1 ] || manque "aperçu d'image"
  [ "$p" -ge 1 ] || manque "aperçu de PDF"
  [ "$c" -ge 1 ] || manque "couverture avec l'image envoyée pendant l'essai, à laisser en place"
  [ "$s" -ge 1 ] || manque "suppression"
fi
att24_controle_fin
