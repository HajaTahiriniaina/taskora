#!/bin/bash
# Contrôle après la bascule de T4 d'attachment (plan-deploiement-attachment-T4.md §5).
# Lit la pile de production (docker, journaux, base en lecture) : fait partie d'un go. Nombres et états
# seulement. Usage : check-attachment-t4.sh chaud|essai [T0_UTC]
#   chaud : contrôles techniques (appelé par go-attachment-t4.sh)
#   essai : APRES l'essai réel ; exige en plus la trace des gestes.
# Code de sortie : 0 conforme, 1 au moins un critère rouge (ou usage), 2 seul l'essai est incomplet.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
set -u -o pipefail
N=4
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
p=$(dbq "select count(*) from board.outbox_message where destination='symfony-storage' and status='PENDING' and timestampdiff(second,available_at,utc_timestamp())>60" < /dev/null)
echo "outbox symfony-storage en attente depuis plus d'une minute : $p"
[ "$p" = 0 ] || bad "suppressions en attente (ou base illisible)"
# Appels de board servis par attachment : adresse du conteneur dans le journal de l'écoute 8088.
ips=$(docker inspect "$PROJET-attachment-1" --format '{{range .NetworkSettings.Networks}}{{.IPAddress}} {{end}}') || ips=""
servis() { # servis CHEMIN_REGEX : appels en 200 par attachment
  local ip t=0
  for ip in $ips; do t=$((t + $(n "\"POST $1 HTTP/1\.[01]\" 200 [0-9]+ upstream=${ip//./\\.}:8080/200 "))); done
  echo "$t"
}
e=$(grep -cE '"POST /internal/(storage|attachments)/[^"]*" (4|5)[0-9]{2} ' <<< "$W")
echo "appels internes de stockage en échec : $e"
[ "$e" = 0 ] || bad "appel interne de stockage en 4xx ou 5xx depuis T0"
if [ "$MODE" = essai ]; then
  i=$(servis /internal/storage/inspect)
  t=$(servis '/internal/attachments/[0-9]+/thumbnail')
  r=$(servis /internal/storage/release)
  c=$(g '"PATCH /api/cards/[0-9]+ HTTP/[^"]*" 200 ')
  q=$(dbq "select count(*) from attachment.internal_event_receipt where received_at>='$T0SQL'" < /dev/null)
  echo "essai (depuis T0) : envoi inspecté $i ; miniature $t ; couverture $c ; libération $r ; reçus $q"
  [ "$i" -ge 1 ] || manque "commentaire avec une image collée"
  # Un PATCH de carte seul ne prouve rien : l'appel de miniature ($t) n'est fait par board que pour une couverture.
  [ "$t" -ge 1 ] && [ "$c" -ge 1 ] || manque "couverture avec l'image du commentaire"
  [ "$r" -ge 1 ] && [ "$q" -ge 1 ] || manque "suppression définitive de la carte de recette"
fi
att24_controle_fin
