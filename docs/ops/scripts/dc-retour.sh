#!/bin/bash
# Retour arrière du déploiement commun. Ordre imposé : services neufs retirés, checkout d'avant, board
# D'ABORD (il rend les nouveaux secrets), puis seulement web, api, identity, notification. Si board ne
# revient pas, api et web gardent leurs nouvelles images. Non interruptible, rejouable.
# Appelé par dc-deployer.sh sur un rouge ; à la main : bash dc-retour.sh  (tant qu'aucune tranche n'est basculée).
# La base, les volumes et les droits ajoutés (additifs) restent ; rien n'est supprimé.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
set -u -o pipefail
trap '' INT TERM HUP PIPE
OPS=$(cd "$(dirname "$0")" && pwd)
export D="${D_DC:-$HOME/taskora-backups/deploiement-commun}"
stop() { echo "ARRET DU RETOUR : $*"; exit 1; }
# shellcheck source=session.sh
. "$OPS/session.sh" || stop "session.sh"
# shellcheck source=commun-dc.sh
. "$OPS/commun-dc.sh" || stop "commun-dc.sh"
case "$OPS/" in "$CHECKOUT"/*) stop "lancer ces scripts depuis un autre dossier que le checkout de production" ;; esac

[ -f "$ETAT" ] && [ "$(etat_lit releve)" = fait ] || { echo "aucun déploiement commun enregistré dans $D : rien à revenir"; exit 0; }
[ "$(etat_lit retour)" != fait ] || { echo "retour déjà fait"; exit 0; }
AVANT=$(etat_lit compose_avant)
APRES=$(etat_lit compose_apres)
COMMIT_AVANT=$(etat_lit commit_avant)
REF_AVANT=$(etat_lit ref_avant)
export COMPOSE_FILE="$AVANT"
[ "$(git -C "$CHECKOUT" rev-parse HEAD)" = "$COMMIT_AVANT" ] || export COMPOSE_FILE="$APRES"

# Une tranche basculée depuis DC dépend de ces images : elle revient d'abord, seule.
if A=$(amonts 2> /dev/null) && [ -n "$A" ]; then
  [ "$(sans_import "$A")" = "$(sans_import "$(cat "$D/dc-amonts-avant.txt")")" ] &&
    [ "$(grep -E '^IMPORT_' <<< "$A" | grep -vc '=api:80$')" = 0 ] ||
    stop "un amont a changé depuis le déploiement commun : revenir d'abord sur cette tranche (taskora-upstream set ...=api:80), rien n'a été touché"
fi
etat_pose retour en-cours
echo "== Retour : services neufs retirés (non routés)"
for s in import attachment; do
  [ -z "$(docker ps -aq --filter "name=^$(cont "$s")\$")" ] || { hors docker rm -f "$(cont "$s")" > /dev/null || stop "retrait de $s"; echo "$s retiré"; }
done
echo "== Checkout d'avant (${COMMIT_AVANT:0:12})"
if [ "$(git -C "$CHECKOUT" rev-parse HEAD)" != "$COMMIT_AVANT" ]; then
  if [ "$REF_AVANT" != "$COMMIT_AVANT" ] && [ "$(git -C "$CHECKOUT" rev-parse "$REF_AVANT" 2> /dev/null)" = "$COMMIT_AVANT" ]; then
    hors git -C "$CHECKOUT" checkout -q "$REF_AVANT" || stop "git checkout $REF_AVANT"
  else
    hors git -C "$CHECKOUT" checkout -q --detach "$COMMIT_AVANT" || stop "git checkout ${COMMIT_AVANT:0:12}"
  fi
fi
export COMPOSE_FILE="$AVANT"

change() { [ "$(cree_de "$1")" != "$(etat_lit "cree_$1")" ] || [ "$(image_de "$1")" != "$(etat_lit "img_$1")" ]; }
ancienne() { hors docker tag "$PROJET-$1:avant-dc" "$PROJET-$1:latest"; }
# remettre SERVICE : image et configuration d'avant, santé.
remettre() {
  ancienne "$1" || { echo "$1 : étiquette avant-dc absente"; return 1; }
  dcc up -d --no-deps --no-build "$1" || { echo "$1 : recréation en échec"; return 1; }
  attendre_sain "$1" || return 1
  [ "$(image_de "$1")" = "$(etat_lit "img_$1")" ] || { echo "$1 : l'image n'est pas celle d'avant"; return 1; }
}

echo "== board d'abord"
board_ok=1
if change board; then remettre board || board_ok=0; fi
if [ "$board_ok" = 1 ]; then
  for k in NOTIFICATION_INTERNAL_URL STORAGE_INTERNAL_URL; do
    v=$(valeur_conteneur board "$k") || board_ok=0
    [ -z "$v" ] || board_ok=0
  done
fi
[ "$PROJET" != taskora ] && [ "${DC_PANNE_RETOUR:-}" = board ] && { echo "PANNE SIMULEE : retour de board"; board_ok=0; }
if [ "$board_ok" != 1 ]; then
  etat_pose retour partiel
  echo "RETOUR PARTIEL : board n'est pas revenu. api et web GARDENT leurs nouvelles images (une ancienne refuserait"
  echo "les secrets de board : envois perdus). Voir : docker logs $(cont board) ; puis relancer : bash $OPS/dc-retour.sh"
  exit 1
fi

ko=0
bad() { echo "ROUGE : $*"; ko=1; }
echo "== web"
if change web; then
  # L'ancienne image refuse un fichier d'amonts qui porte des clés inconnues : il est réécrit par elle, avec
  # les valeurs relevées avant le déploiement (jamais celles du .env).
  ancienne web || stop "étiquette avant-dc de web absente"
  args=()
  while IFS= read -r l; do
    [ -z "$l" ] || { args[${#args[@]}]=-e; args[${#args[@]}]=$l; }
  done < "$D/dc-amonts-avant.txt"
  dcc run --rm --no-deps -T "${args[@]}" --entrypoint taskora-upstream web init --from-env || bad "amonts non réécrits"
  remettre web || bad "web"
fi
for s in api identity notification; do
  echo "== $s"
  if change "$s"; then remettre "$s" || bad "$s"; fi
done
for s in $DC_REMPLACES; do ancienne "$s" || bad "étiquette latest de $s"; done

echo "== Contrôles du retour"
attendre_route /api/health 200 || bad "santé publique"
attendre_route /api/boards 401 || bad "tableaux"
attendre_route /api/notifications 401 || bad "notifications"
attendre_route /api/me 401 || bad "identity"
A=$(amonts) && [ "$A" = "$(cat "$D/dc-amonts-avant.txt")" ] || bad "amonts différents de ceux d'avant"
F=$(for s in database converter; do docker inspect "$(cont "$s")" --format "$s {{.Id}} {{.State.StartedAt}}" || exit 1; done) || F=""
[ "$F" = "$(cat "$D/dc-fixes-avant.txt")" ] || bad "base ou convertisseur recréé ou redémarré"
if [ "$ko" != 0 ]; then
  etat_pose retour partiel
  echo "RETOUR PARTIEL : voir les lignes ROUGE ; board est revenu. Relancer : bash $OPS/dc-retour.sh"
  exit 1
fi
rm -f "$D/dc-fin.txt" "$HOME/taskora-backups/bascule-notification/dc-fin.txt"
etat_pose retour fait
echo "RETOUR COMPLET : images, checkout (${COMMIT_AVANT:0:12}) et amonts d'avant ; base non recréée."
echo "Si vous avez modifié la ligne COMPOSE_FILE du .env, la remettre : COMPOSE_FILE=${AVANT//"$CHECKOUT"\//}"
