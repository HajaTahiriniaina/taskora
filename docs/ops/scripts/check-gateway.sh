#!/bin/bash
# Contrôle de la gateway (plan-deploiement-gateway.md §5). Lit la pile de production : fait partie d'un go.
# Usage : check-gateway.sh sonde|chaud|essai [T0_UTC]
#   sonde : quelques secondes, à tout moment : la gateway répond-elle ? (figée ou arrêtée = rouge)
#   chaud : contrôles techniques (après la bascule)
#   essai : APRES l'essai utilisateur ; chaud, traces de l'essai par écran et verify des quatre services
# T0 par défaut : celui de la dernière bascule ($D/gw-T0.txt).
# Rouge, la gateway étant routée : retour-gateway.sh est lancé (RETOUR_AUTO=0 pour l'empêcher).
# « chaud » lancé plus de CHAUD_FRAICHEUR_S (900 s) après T0 : il juge une longue période de journaux ; si la
# gateway et /api/ répondent, le retour est seulement annoncé.
# Code de sortie : 0 = conforme, 1 = au moins un critère rouge (ou usage), 2 = seul l'essai est incomplet.
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
export D="${D_GATEWAY:-$HOME/taskora-backups/bascule-gateway}"
MODE="${1:-}"
case "$MODE" in sonde | chaud | essai) ;; *) echo "usage : check-gateway.sh sonde|chaud|essai [T0_UTC]"; exit 1 ;; esac
T0="${2:-$(cat "$D/gw-T0.txt" 2> /dev/null)}"
# shellcheck source=session.sh
. "$OPS/session.sh" || exit 1
# shellcheck source=commun-gateway.sh
. "$OPS/commun-gateway.sh" || exit 1
ko=0
incomplet=0
bad() { echo "ROUGE : $*"; ko=1; }

# Fin commune : verdict, et retour sur rouge si la gateway est routée (ou si l'amont est illisible).
conclure() {
  if [ "$ko" != 0 ]; then
    trap '' INT TERM HUP PIPE
    echo "CONTROLE $MODE : NON CONFORME"
    routee
    case $? in
      1) echo "gateway non routée : aucun retour à faire" ;;
      *)
        if [ "${RETOUR_AUTO:-1}" = 0 ]; then echo "Retour arrière : bash $OPS/retour-gateway.sh"
        else bash "$OPS/retour-gateway.sh"; fi
        ;;
    esac
    exit 1
  fi
  if [ "$incomplet" = 1 ]; then
    echo "ESSAI INCOMPLET : finis l'essai et relance"
    exit 2
  fi
  echo "CONTROLE $MODE : CONFORME"
  exit 0
}

echo "contrôle gateway ($MODE) à $(date -u +%H:%M:%S) UTC"
# D'abord la sonde courte : une gateway figée ferait attendre tous les contrôles suivants.
if sonde_gateway || { sleep 2 && sonde_gateway; }; then echo "sonde courte : la gateway répond"
else
  bad "la gateway ne répond pas en 3 s (arrêtée ou figée)"
  conclure
fi
sonde_publique || { sleep 2 && sonde_publique; } || bad "/api/ ne répond pas comme attendu (401 sur /api/boards, 200 sur /api/health, en 5 s)"
[ "$MODE" != sonde ] || conclure

[ -n "$T0" ] || { echo "T0 absent : pas de bascule enregistrée dans $D"; exit 1; }
echo "depuis $T0"
if [ "$MODE" = chaud ] && [ "$ko" = 0 ]; then
  age=$(perl -MTime::Local=timegm -e '$ARGV[0] =~ /^(\d+)-(\d+)-(\d+)T(\d+):(\d+):(\d+)Z$/ or exit 1; print time - timegm($6, $5, $4, $3, $2 - 1, $1)' "$T0") || age=""
  if [ -n "$age" ] && [ "$age" -gt "${CHAUD_FRAICHEUR_S:-900}" ]; then
    RETOUR_AUTO=0
    echo "contrôle tardif : aucun retour automatique ($age s après T0)"
  fi
fi
rev=$(revision_gw) || rev=illisible
att=$(cat "$D/gw-commit.txt" 2> /dev/null)
echo "gateway : révision $rev"
[ -n "$att" ] && [ "$rev" = "$att" ] || bad "l'image en service n'est pas celle de la bascule (attendu ${att:-inconnu})"
pile=$(pile_gw) || { bad "liste des conteneurs illisible (api)"; pile=$PILE; }
# shellcheck disable=SC2086 # liste de services à découper
etat_conteneurs $pile || bad "un conteneur n'est pas en marche, sain et sans redémarrage"
if A=$(amonts) && [ -n "$A" ]; then
  grep -E '^(API_GATEWAY_UPSTREAM|GATEWAY_LOGIN_LIMIT)=' <<< "$A"
  grep -qx 'API_GATEWAY_UPSTREAM=gateway:8080' <<< "$A" || bad "/api/ n'est pas servi par la gateway"
  if [ -f "$D/gw-amonts-avant.txt" ]; then
    diff "$D/gw-amonts-avant.txt" <(sed 's#^API_GATEWAY_UPSTREAM=gateway:8080$#API_GATEWAY_UPSTREAM=legacy#' <<< "$A") || bad "un autre amont a changé depuis la bascule"
  else bad "amonts d'avant la bascule absents ($D/gw-amonts-avant.txt)"; fi
else bad "amonts illisibles"; fi
if [ -s "$D/gw-401-avant.txt" ] && R=$(releve_401); then
  if d=$(diff "$D/gw-401-avant.txt" <(printf '%s\n' "$R")); then echo "401 anonymes : identiques à la référence ($(grep -c . "$D/gw-401-avant.txt") routes)"
  else echo "$d"; bad "les réponses anonymes diffèrent de la référence"; fi
else bad "relevé des 401 impossible, ou référence absente"; fi
journaux_gw "$T0" || ko=1
memoire_gw || ko=1
f=$(dbq 'select (select count(*) from board.outbox_message where status="FAILED")+(select count(*) from identity.outbox_message where status="FAILED")')
p=$(dbq 'select count(*) from notification.push_delivery where status="FAILED"')
echo "FAILED : outbox $f ; file push $p"
[ "$f" = 0 ] && [ "$p" = 0 ] || bad "envois en échec (ou base illisible)"
[ "$MODE" = essai ] || conclure

# Essai utilisateur : chaque écran doit avoir réussi à travers la gateway, sur la famille attendue (journal
# de la gateway : « MÉTHODE chemin statut FAMILLE durée »).
if G=$(docker logs --since "$T0" "$PROJET-gateway-1" 2>&1); then
  while IFS='|' read -r ecran motif; do
    n=$(grep -cE " $motif [0-9]+ms" <<< "$G")
    echo "essai | $ecran : $n"
    [ "$n" -ge 1 ] || incomplet=1
  done << 'EOF'
connexion|POST /api/auth/login 200 IDENTITY
profil (enregistrer)|PATCH /api/me 200 IDENTITY
accueil (tableaux)|GET /api/boards 200 BOARD_T1
tableau : créer une carte|POST /api/lists/[0-9]+/cards 201 BOARD_T2
tableau : créer une étiquette|POST /api/boards/[0-9]+/labels 201 BOARD_T3
carte : commenter|POST /api/cards/[0-9]+/comments 201 BOARD_T4
corbeille : supprimer définitivement|DELETE /api/trash/(cards|lists|boards)/[0-9]+ (200|204) BOARD_T5
carte : joindre un document|POST /api/cards/[0-9]+/attachments 201 ATTACHMENT_T2
carte : ouvrir ou télécharger la pièce|GET /api/attachments/[0-9]+/content (200|302) ATTACHMENT_T1
carte : aperçu du document|GET /api/attachments/[0-9]+/preview 200 ATTACHMENT_T3
notifications : tout marquer lu|POST /api/notifications/read-all 200 NOTIFICATION_T1
appareils : activer ce navigateur|POST /api/push/subscriptions 201 NOTIFICATION_T2
import Trello : importer un export|POST /api/import/trello 201 IMPORT_T1
EOF
else bad "journal de la gateway illisible (docker logs)"; fi

for s in $VERIFS; do
  dossier="$D/verify-gw-$s"
  if [ ! -s "$dossier/baseline.json" ]; then bad "référence verify de $s absente ($dossier/baseline.json)"; continue; fi
  journal="$D/verify-check-gw-$s-$(date -u +%m%d-%H%M%S).log"
  verif check "$s" "$dossier" "$journal"
  rc=$?
  echo "verify=check de $s : code $rc"
  [ "$rc" = 0 ] && continue
  [ "$s" = notification ] && [ "$rc" = 2 ] && usage_normal "$journal" "$dossier" && continue
  bad "verify de $s (détail : $journal)"
done
conclure
