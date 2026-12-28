#!/bin/bash
# Bascule de T3 d'attachment (aperçus PDF). Une seule clé : ATTACHMENT_T3_UPSTREAM.
# Plan : docs/ops/plan-deploiement-attachment-T3.md. Après le déploiement commun et la tranche précédente.
# A lancer par l'utilisateur, dans un terminal : bash go-attachment-t3.sh
# DRY=1 : portes seulement (lecture), sans sauvegarde, référence ni commutation.
# S'arrête avant toute commutation si une porte est rouge. Après la commutation, un contrôle rouge (ou une
# interruption du script) remet T3 sur api:80.
# SANS_REPETITION=1 : dispense explicite de la répétition de T3.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
set -u -o pipefail
N=3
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
echo "== 5. Sondes sans effet (sans jeton) et convertisseur"
att24_sonde GET /api/attachments/2147483647/preview 401
att24_sonde POST /api/attachments/2147483647/preview 405
# Ouverture TCP seule depuis attachment : aucune donnée envoyée.
docker compose --profile attachment exec -T attachment timeout 8 bash -c 'exec 3<> /dev/tcp/converter/3000' < /dev/null ||
  stop "converter injoignable depuis attachment"
echo "converter joignable depuis attachment"
[ "${DRY:-0}" = 1 ] && { echo "DRY : portes vertes, arrêt avant sauvegarde"; exit 0; }
att24_basculer /api/attachments/0/preview /api/boards /api/me /api/health /uploads/absent.pdf
