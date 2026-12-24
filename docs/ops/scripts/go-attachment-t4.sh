#!/bin/bash
# Bascule de T4 d'attachment (port de stockage de board). Une seule clé : ATTACHMENT_T4_UPSTREAM.
# Plan : docs/ops/plan-deploiement-attachment-T4.md. Après le déploiement commun et la tranche précédente.
# A lancer par l'utilisateur, dans un terminal : bash go-attachment-t4.sh
# DRY=1 : portes seulement (lecture), sans sauvegarde, référence ni commutation.
# S'arrête avant toute commutation si une porte est rouge. Après la commutation, un contrôle rouge (ou une
# interruption du script) remet T4 sur api:80.
# SANS_REPETITION=1 : dispense explicite de la répétition de T4.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
set -u -o pipefail
N=4
OPS=$(cd "$(dirname "$0")" && pwd)
BOARD_D=$HOME/taskora-backups/bascule-board-2026-12
export D="${D_ATTACH:-$HOME/taskora-backups/bascule-attachment}"
stop() { echo "ARRET : $* (rien n'a été commuté)"; exit 1; }
# shellcheck source=session.sh
. "$OPS/session.sh" || stop "session.sh"
# shellcheck source=commun-attachment.sh
. "$OPS/commun-attachment.sh" || stop "commun-attachment.sh"
# shellcheck source=commun-attachment-t24.sh
. "$OPS/commun-attachment-t24.sh" || stop "commun-attachment-t24.sh"

echo "== 1. Pré-contrôle (services, redémarrages, disque)"
SHOW=1 bash "$OPS/precontrole.sh" || stop "pré-contrôle rouge"
echo "== 2. Amonts attendus"
att24_amonts_avant
echo "== 3. Tranche précédente conforme ; répétition"
att24_precedente_conforme
att24_repetition
echo "== 4. Etat présent (services, stockage, tranches précédentes)"
att24_etat_present
echo "== 5. Mineurs de T4 (plan §7)"
grep -qx 'MINEURS_T4=LEVES' "$OPS"/../../reviews/*.md 2> /dev/null ||
  stop "mineurs 1, 2 et 4 de T4 non levés (aucune ligne MINEURS_T4=LEVES dans docs/reviews) : décision de Paul du 23/12"
echo "mineurs levés (compte rendu)"

echo "== 6. board sur l'adresse fixe, même secret des trois côtés"
a=$(att_valeur board STORAGE_INTERNAL_URL) || stop "environnement de board illisible"
[ "$a" = http://web:8088 ] || stop "board n'appelle pas http://web:8088 (STORAGE_INTERNAL_URL) : déploiement commun incomplet"
a=$(att_valeur api INTERNAL_SECRET_BOARD_TO_ATTACHMENT) || stop "environnement d'api illisible"
[ "${#a}" -ge 32 ] || stop "secret de stockage absent ou trop court pour api"
for s in board attachment; do
  b=$(att_valeur "$s" INTERNAL_SECRET_BOARD_TO_ATTACHMENT) || stop "environnement de $s illisible"
  [ "$a" = "$b" ] || stop "le secret de stockage de $s diffère de celui d'api : release serait perdu (401)"
done
a="" b=""
echo "adresse fixe et secret en place"

echo "== 7. Sondes sans effet sur api, attachment et l'adresse fixe (plan §6)"
# Le secret reste dans le conteneur api : il n'est ni lu ici, ni affiché.
interne() { # interne avec|sans URL CORPS : « corps code »
  docker compose exec -T api sh -c 's=""; [ "$0" = avec ] && s=$INTERNAL_SECRET_BOARD_TO_ATTACHMENT; curl -s -m 10 -w " %{http_code}" -X POST -H "Content-Type: application/json" -H "X-Internal-Secret: $s" -d "$2" "$1"' "$1" "$2" "$3" < /dev/null
}
sonde_interne() { # sonde_interne avec|sans URL CODE MOTIF
  local r
  r=$(interne "$1" "$2" '{}') || stop "sonde sans réponse : $2"
  echo "sonde $2 ($1 secret) : ${r##* }"
  [ "${r##* }" = "$3" ] || stop "sonde $2 : code ${r##* }, attendu $3 : ne pas basculer"
  [ -z "$4" ] || grep -q -- "$4" <<< "$r" || stop "sonde $2 : réponse inattendue"
}
for h in http://api:80 http://attachment:8080 http://web:8088; do
  sonde_interne avec "$h/internal/storage/inspect" 400 'keys'
  sonde_interne avec "$h/internal/storage/release" 400 'eventId'
  sonde_interne avec "$h/internal/attachments/2147483647/thumbnail" 404 ''
  sonde_interne sans "$h/internal/attachments/2147483647/thumbnail" 401 ''
done

echo "== 8. Clés hors motif (V-ATT1) et envois de board"
chmod 700 "$D"
att_verify baseline "$D/verify-att4-porte" "$D/att4-porte.log" || stop "verify d'attachment en échec"
for v in storage_key thumb_key preview_key; do
  grep -qx "V-ATT1.${v}_hors_motif=0" "$D/att4-porte.log" ||
    stop "V-ATT1.${v}_hors_motif non nul : des fichiers ne seraient plus supprimés (D-ATT-T4-3)"
done
echo "V-ATT1 : 0 clé hors motif"
f=$(dbq "select count(*) from board.outbox_message where destination='symfony-storage' and status<>'DELIVERED'" < /dev/null)
[ "$f" = 0 ] || stop "outbox symfony-storage non vide ($f) : attendre ou traiter avant de basculer"
[ "${DRY:-0}" = 1 ] && { echo "DRY : portes vertes, arrêt avant sauvegarde"; exit 0; }
att24_basculer /api/boards /api/me /api/health /uploads/absent.pdf
