#!/bin/bash
# Retour arrière du déploiement commun. Ordre imposé : services neufs retirés, checkout d'avant, board
# D'ABORD (il rend les nouveaux secrets), puis seulement web, api, identity, notification. Si board ne
# revient pas, api et web gardent leurs nouvelles images. Non interruptible, rejouable.
# Le correctif « corps lu avant l'authentification » est remis (surcouche de board, limite nginx) : le retour
# n'est annoncé complet que si un corps annoncé sans jeton rend 401 sur board:8080 et 413 de l'extérieur.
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
COURT=$(etat_lit commit)
COURT=${COURT:0:12}
IMG_WEB_AVANT="$PROJET-web:avant-dc"
CC=$(etat_lit cc_surcouche)
[ -n "$CC" ] && [ -f "$D/dc-nginx-avant.conf" ] || stop "relevé du correctif absent de $D ; rien n'a été touché"
[ -f "$CC" ] || CC="$D/board.override.yml"
[ -f "$CC" ] || stop "surcouche de board introuvable ; rien n'a été touché"

# Une tranche basculée depuis DC dépend de ces images : elle revient d'abord, seule. Amonts illisibles par web
# (arrêté, absent) : lus dans le volume ; illisibles là aussi : refus.
A=$(amonts 2> /dev/null) || A=""
if [ -z "$A" ]; then
  A=$(amonts_du_volume "$IMG_WEB_AVANT" "$PROJET-web:dc-$COURT") && [ -n "$A" ] ||
    stop "amonts illisibles, par web comme dans le volume : impossible de savoir si une tranche est basculée ; rien n'a été touché"
  echo "amonts lus dans le volume (web ne répond pas)"
fi
[ "$(sans_ajouts "$A")" = "$(sans_ajouts "$(cat "$D/dc-amonts-avant.txt")")" ] && ajouts_au_defaut "$A" ||
  stop "un amont a changé depuis le déploiement commun : revenir d'abord sur cette tranche (taskora-upstream set ...=api:80), rien n'a été touché"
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

echo "== board d'abord (avec la surcouche du correctif)"
board_ok=1
if change board || ! board_coupe; then
  export COMPOSE_FILE="$AVANT:$CC"
  remettre board || board_ok=0
  export COMPOSE_FILE="$AVANT"
fi
[ "$board_ok" != 1 ] || board_coupe || { echo "board : variables du correctif absentes"; board_ok=0; }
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
# L'ancienne image de web refuse un fichier d'amonts qui porte des clés inconnues : seules ces lignes-là sont
# retirées (phase-7-gateway-workorder-g1.md §8.4), jamais « init --from-env ». Puis l'ancienne image doit
# relire exactement les amonts d'avant, sinon web n'est pas recréé.
retirer_cles() {
  local v a
  local expr=()
  v=$(volume_amonts) || { echo "volume des amonts introuvable"; return 1; }
  grep -q '^IMPORT_' "$D/dc-amonts-avant.txt" || expr=(-e '/upstream_import_t[12] /d')
  grep -q '^API_GATEWAY_UPSTREAM=' "$D/dc-amonts-avant.txt" ||
    expr=(${expr[@]+"${expr[@]}"} -e '/upstream_api_gateway /d' -e '/gateway_login_limit /d')
  if [ "${#expr[@]}" != 0 ]; then
    # sed de l'image d'avant (BusyBox), comme au §8.4.
    hors docker run --rm --network none -v "$v:/etc/nginx/taskora-upstreams" --entrypoint sh "$IMG_WEB_AVANT" -c \
      'cd /etc/nginx/taskora-upstreams && cp -p upstreams.conf upstreams.conf.avant-retour && sed -i "$@" upstreams.conf' \
      sh "${expr[@]}" || { echo "clés ajoutées non retirées"; return 1; }
  fi
  a=$(amonts_du_volume "$IMG_WEB_AVANT") && [ "$a" = "$(cat "$D/dc-amonts-avant.txt")" ] ||
    { echo "l'ancienne image ne relit pas les amonts d'avant"; return 1; }
}
# Rejoue la limite du correctif dans le conteneur recréé : default.conf tel que relevé avant DC.
rejouer_limite() {
  local voulu="$D/dc-nginx-avant.conf"
  (umask 077; conf_web > "$D/dc-nginx-actuel.conf") || return 1
  cmp -s "$D/dc-nginx-actuel.conf" "$voulu" && return 0
  (umask 077; sed '/# correctif-corps$/d' "$voulu" > "$D/dc-nginx-origine.conf") || return 1
  cmp -s "$D/dc-nginx-actuel.conf" "$D/dc-nginx-origine.conf" ||
    { echo "default.conf de web n'est pas celui d'origine : limite non rejouée"; return 1; }
  hors docker exec "$(cont web)" cp -p "$CONF_NGINX" "$ORIG_NGINX" || return 1
  hors docker cp "$voulu" "$(cont web):$CONF_NGINX.tmp" > /dev/null || return 1
  # « cat > » garde les droits du fichier en place.
  hors docker exec "$(cont web)" sh -c 'cat "$0.tmp" > "$0" && rm -f "$0.tmp" && nginx -t -q && nginx -s reload' "$CONF_NGINX" || return 1
  echo "limite du correctif rejouée dans web"
}
echo "== web"
if change web; then
  ancienne web || stop "étiquette avant-dc de web absente"
  if retirer_cles; then remettre web || bad "web"; else bad "web garde la nouvelle image"; fi
fi
[ "$(image_de web)" != "$(etat_lit img_web)" ] || rejouer_limite || bad "limite nginx du correctif"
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
m=$(marques_web) && [ "$m" = 14 ] || bad "limite du correctif absente de web"
corps_refuses || bad "le défaut « corps lu avant l'authentification » n'est pas refermé"
if [ "$ko" != 0 ]; then
  etat_pose retour partiel
  echo "RETOUR PARTIEL : voir les lignes ROUGE ; board est revenu. Relancer : bash $OPS/dc-retour.sh"
  exit 1
fi
rm -f "$D/dc-fin.txt" "$HOME/taskora-backups/bascule-notification/dc-fin.txt"
etat_pose retour fait
echo "RETOUR COMPLET : images, checkout (${COMMIT_AVANT:0:12}), amonts et correctif d'avant ; base non recréée."
echo "board tourne avec la surcouche $CC : la garder."
echo "Si vous avez modifié la ligne COMPOSE_FILE du .env, la remettre : COMPOSE_FILE=${AVANT//"$CHECKOUT"\//}"
