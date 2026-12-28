#!/bin/bash
# Pré-contrôle du déploiement commun. LECTURE SEULE sur la pile et le checkout : docker inspect et exec de
# lecture, git en lecture ; n'écrit que la configuration du commit sous ~/taskora-backups/deploiement-commun.
# Aucune valeur de variable n'est affichée. A lancer par l'utilisateur :
#   bash dc-precontrole.sh <commit> <s3|local> <avec-import|sans-import>
# Code : 0 le déploiement peut partir, 1 au moins un point rouge.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
export D="${D_DC:-$HOME/taskora-backups/deploiement-commun}"
stop() { echo "ARRET : $* (aucun conteneur touché)"; exit 1; }
# shellcheck source=session.sh
. "$OPS/session.sh" || stop "session.sh"
# shellcheck source=commun-dc.sh
. "$OPS/commun-dc.sh" || stop "commun-dc.sh"
dc_arguments "$@"
command -v jq > /dev/null || stop "outil absent : jq"
DEPART="${DC_DEPART:-a2b018a}"
[ "$PROJET" != taskora ] || DEPART=a2b018a
ko=0
bad() { echo "ROUGE : $*"; ko=1; }

echo "== Checkout de production"
tete=$(git -C "$CHECKOUT" rev-parse HEAD) || stop "checkout illisible"
base=$(git -C "$CHECKOUT" rev-parse --verify -q "$DEPART^{commit}") || stop "commit de départ $DEPART inconnu"
[ "$tete" = "$base" ] || bad "le checkout est à ${tete:0:12}, attendu ${base:0:12} : l'état réel a changé, revoir le plan"
git -C "$CHECKOUT" merge-base --is-ancestor "$tete" "$COMMIT" || bad "le commit à déployer ne descend pas du checkout"
# DC remplace les images et retire le correctif à chaud : le commit doit porter les mêmes protections.
git -C "$CHECKOUT" merge-base --is-ancestor "$COMMIT_107" "$COMMIT" || bad "le commit à déployer ne contient pas #107 (7a00ffd)"
contient_110 "$COMMIT" || bad "le commit à déployer ne contient pas #110 (multipart de notification coupé)"
limite_dans_nginx "$COMMIT" || bad "le commit à déployer n'a pas la limite de 2 Mo dans frontend/nginx.conf (#109)"
s=$(git -C "$CHECKOUT" status --porcelain --untracked-files=no) || stop "git status illisible"
[ -z "$s" ] || bad "fichiers suivis modifiés dans le checkout (git status)"
n=0
while IFS= read -r f; do
  [ -z "$f" ] || [ ! -e "$CHECKOUT/$f" ] || { bad "fichier non suivi que le changement de commit écraserait : $f"; n=$((n + 1)); }
done <<< "$(git -C "$CHECKOUT" diff --name-only --diff-filter=A "$tete" "$COMMIT")"
echo "checkout ${tete:0:12} -> $COURT ; fichiers en conflit : $n"

echo "== Pile en service"
F=$(fichiers_de notification) || stop "fichiers compose du conteneur notification illisibles"
export COMPOSE_FILE="$F"
SHOW=1 bash "$OPS/precontrole.sh" || bad "pré-contrôle commun rouge"
A=$(amonts) && [ -n "$A" ] || stop "amonts illisibles"
for k in IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 \
  BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board \
  NOTIFICATION_T1_UPSTREAM=notification:8080 NOTIFICATION_T2_UPSTREAM=notification:8080 NOTIFICATION_T3_UPSTREAM=api:80 \
  ATTACHMENT_T1_UPSTREAM=api:80 ATTACHMENT_T2_UPSTREAM=api:80 ATTACHMENT_T3_UPSTREAM=api:80 ATTACHMENT_T4_UPSTREAM=api:80; do
  grep -qx "$k" <<< "$A" || bad "amont attendu absent : $k"
done
ajouts_au_defaut "$A" || bad "import ou gateway déjà routé"
for s in attachment import gateway; do
  c=$(docker ps -aq --filter "name=^$PROJET-$s-1\$") || stop "liste des conteneurs illisible"
  [ -z "$c" ] || bad "un conteneur $s existe déjà"
done
# Par son nom seul : on le signale même sans étiquette. Il garde une copie de la base (arrêt brutal).
c=$(docker ps -aq --filter "name=^$JETABLE\$") || stop "liste des conteneurs illisible"
[ -z "$c" ] || bad "le conteneur $JETABLE existe (copie de la base) : bash $OPS/dc-retour.sh le retire"

echo "== Correctif « corps lu avant l'authentification » (relevé ; le retour le remettra)"
o=$(surcouche_board) || stop "conteneur board illisible"
if [ -n "$o" ] && [ -f "$o" ] && board_coupe; then echo "board : surcouche $o"
else bad "board sans la surcouche du correctif : correctif-corps.sh board d'abord"; fi
m=$(marques_web) || m=illisible
[ "$m" = 14 ] && echo "web : limite posée dans default.conf" || bad "web sans la limite du correctif ($m lignes sur 14) : correctif-corps.sh nginx d'abord"
corps_refuses 15 || bad "un corps annoncé sans jeton n'est pas refusé"

echo "== Droits déjà en place (lecture de la base)"
droits() { dbq "select group_concat(PRIVILEGE_TYPE order by PRIVILEGE_TYPE) from information_schema.TABLE_PRIVILEGES where GRANTEE=\"'$1'@'%'\" and TABLE_NAME='$2'" < /dev/null; }
g=$(droits notification internal_event_receipt) || g=illisible
[ "$g" = "INSERT,SELECT" ] || bad "droits de notification sur internal_event_receipt : $g (T3)"
g=$(droits board attachment) || g=illisible
[ "$g" = "INSERT,SELECT" ] || bad "droits de board sur attachment : $g (fichiers de commentaire, T4)"

r=$(docker inspect "$(cont notification)" --format '{{range $k, $v := .NetworkSettings.Networks}}{{$k}} {{end}}') || r=""
[[ " $r" == *" ${PROJET}_push_egress "* ]] || bad "notification n'est pas sur push_egress : sa recréation ne rendrait pas la sortie push"

echo "== Images du commit"
manque=0
for s in $DC_IMAGES; do
  [ "$(docker image inspect "$PROJET-$s:dc-$COURT" --format '{{index .Config.Labels "taskora.commit"}}' 2> /dev/null)" = "$COMMIT" ] || manque=$((manque + 1))
done
[ "$manque" = 0 ] && echo "images dc-$COURT : présentes" || bad "$manque images absentes : lancer dc-construire.sh $COURT"
for s in $DC_REMPLACES; do
  courante=$(image_de "$s") || { bad "image de $s illisible"; continue; }
  ancienne=$(docker image inspect "$PROJET-$s:avant-dc" --format '{{.Id}}' 2> /dev/null) || ancienne=""
  [ -z "$ancienne" ] || [ "$ancienne" = "$courante" ] || bad "l'étiquette $PROJET-$s:avant-dc désigne une autre image que celle en service"
done

echo "== Variables (noms seulement)"
if ! dc_configuration; then
  bad "la configuration compose du commit ne se résout pas avec le .env racine"
else
  secrets=""
  secret() { # secret SERVICE NOM MINIMUM : présent, assez long, pas un exemple
    local v
    v=$(conf_env "$1" "$2")
    if [ -z "$v" ]; then bad "$2 : absente pour $1 (dc-variables.sh)"; return; fi
    [ "${#v}" -ge "$3" ] || bad "$2 : moins de $3 caractères"
    case "$v" in *change_me*) bad "$2 : valeur d'exemple" ;; esac
  }
  secret api INTERNAL_SECRET_BOARD_TO_NOTIFICATION 32
  secret api INTERNAL_SECRET_BOARD_TO_ATTACHMENT 32
  secret attachment ATTACHMENT_DB_PASSWORD 16
  secret board INTERNAL_SECRET_IMPORT_TO_BOARD 32
  liste="api:INTERNAL_API_SECRET api:INTERNAL_SECRET_IDENTITY_TO_BOARD api:INTERNAL_SECRET_BOARD_TO_SYMFONY api:INTERNAL_SECRET_BOARD_TO_NOTIFICATION api:INTERNAL_SECRET_BOARD_TO_ATTACHMENT board:INTERNAL_SECRET_IMPORT_TO_BOARD"
  if [ "$IMPORT" = avec-import ]; then
    secret import IMPORT_DB_PASSWORD 16
    secret import INTERNAL_SECRET_IMPORT_TO_ATTACHMENT 32
    liste="$liste import:INTERNAL_SECRET_IMPORT_TO_ATTACHMENT"
    [ "$(conf_env attachment INTERNAL_SECRET_IMPORT_TO_ATTACHMENT)" = "$(conf_env import INTERNAL_SECRET_IMPORT_TO_ATTACHMENT)" ] || bad "secret import -> attachment différent"
    [ "$(conf_env board INTERNAL_SECRET_IMPORT_TO_BOARD)" = "$(conf_env import INTERNAL_SECRET_IMPORT_TO_BOARD)" ] || bad "secret import -> board différent"
  fi
  if [ "$IMPORT" = sans-import ]; then
    [ -z "$(conf_env db-init IMPORT_DB_PASSWORD)" ] || bad "IMPORT_DB_PASSWORD posée alors que le déploiement est sans import"
  fi
  [ -n "$(conf_env notification VAPID_PUBLIC_KEY)" ] && [ -n "$(conf_env notification VAPID_PRIVATE_KEY)" ] ||
    bad "clés VAPID absentes de la configuration de notification (T2 basculée)"
  total=0
  for x in $liste; do
    v=$(conf_env "${x%%:*}" "${x#*:}")
    [ -z "$v" ] || { secrets="$secrets$v
"; total=$((total + 1)); }
  done
  uniques=$(printf '%s' "$secrets" | sort -u | grep -c .)
  [ "$uniques" = "$total" ] || bad "deux secrets internes ont la même valeur"
  secrets="" v=""
  for k in NOTIFICATION_INTERNAL_URL STORAGE_INTERNAL_URL; do
    [ "$(conf_env board "$k")" = "$ADRESSE_INTERNE" ] || bad "$k doit valoir $ADRESSE_INTERNE"
  done
  for k in INTERNAL_SECRET_BOARD_TO_NOTIFICATION INTERNAL_SECRET_BOARD_TO_ATTACHMENT; do
    [ "$(conf_env board "$k")" = "$(conf_env api "$k")" ] || bad "$k : board ne le reçoit pas (adresse fixe absente ?)"
  done
  [ "$(conf_env db-init BOARD_GRANT_COMMENT_FILES)" = on ] || bad "BOARD_GRANT_COMMENT_FILES doit valoir on (board T4 basculée)"
  attendu=off
  [ "$IMPORT" != avec-import ] || attendu=on
  [ "$(conf_env db-init BOARD_GRANT_TRELLO_IMPORT)" = "$attendu" ] || bad "BOARD_GRANT_TRELLO_IMPORT doit valoir $attendu"
  [ "$(conf_env db-init ATTACHMENT_GRANT_TRELLO_FILES)" = "$attendu" ] || bad "ATTACHMENT_GRANT_TRELLO_FILES doit valoir $attendu"
  # Même stockage qu'api (R-ATT2), lu dans le conteneur en service.
  noms=STORAGE_DRIVER
  [ "$STOCKAGE" != s3 ] || noms="$noms AWS_S3_BUCKET AWS_S3_REGION AWS_S3_ENDPOINT AWS_S3_PREFIX AWS_S3_PUBLIC_URL"
  [ "$(normalise STORAGE_DRIVER "$(conf_env attachment STORAGE_DRIVER)")" = "$STOCKAGE" ] || bad "STORAGE_DRIVER du .env racine ne vaut pas $STOCKAGE"
  for k in $noms; do
    a=$(valeur_conteneur api "$k") || { bad "environnement d'api illisible"; break; }
    [ "$(normalise "$k" "$a")" = "$(normalise "$k" "$(conf_env attachment "$k")")" ] || bad "stockage différent entre api et attachment : $k"
  done
  if [ "$STOCKAGE" = s3 ]; then
    cle=$(conf_env attachment AWS_ACCESS_KEY_ID)
    [ -n "$cle" ] && [ -n "$(conf_env attachment AWS_SECRET_ACCESS_KEY)" ] || bad "ATTACHMENT_AWS_ACCESS_KEY_ID ou _SECRET_ACCESS_KEY absente"
    a=$(valeur_conteneur api AWS_ACCESS_KEY_ID) || a=""
    [ -z "$cle" ] || [ "$cle" != "$a" ] || bad "attachment utiliserait la clé d'accès d'api (D-ATT-5 : clé distincte)"
  fi
  a="" cle=""
fi

echo "== Ressources"
mem=$(docker info --format '{{.MemTotal}}' 2> /dev/null) || mem=0
# Limites après DC : board 1024, identity 768, notification 512, attachment 1024, import 1536 Mio ; base, Symfony,
# convertisseur et nginx sans limite (environ 2 Gio) ; deux « verify » jetables. Seuil avec import : celui de la
# porte de go-import-t1.sh (9472 Mio, soit 10 Gio alloués à Docker).
mini=7168
[ "$IMPORT" != avec-import ] || mini=9472
echo "mémoire de Docker : $((mem / 1048576)) Mio (minimum $mini)"
[ "$((mem / 1048576))" -ge "$mini" ] || bad "mémoire de Docker insuffisante : l'augmenter (Docker redémarre : relancer avec REDEMARRAGE_VOULU=\"AAAA-MM-JJ HH:MM\", sans attente)"
libre=$(df -g /System/Volumes/Data | awk 'NR==2{print $4}')
echo "disque libre : ${libre} Gio"
[ "${libre:-0}" -ge 5 ] || bad "moins de 5 Gio libres"
# Preuve de restauration : jusqu'à 3 sauvegardes sur le disque, et la base entière en mémoire.
if B=$(taille_base); then
  echo "base : $B Mio ; MariaDB jetable : tmpfs $(jetable_tmpfs "$B") Mio, mémoire $(jetable_memoire "$B") Mio"
  [ "$(jetable_memoire "$B")" -le "$JETABLE_MAX_MIO" ] || bad "base trop grosse pour la preuve de restauration en mémoire (jetable limité à $JETABLE_MAX_MIO Mio)"
  besoin=$((5 + (3 * B + 1023) / 1024))
  [ "${libre:-0}" -ge "$besoin" ] || bad "disque insuffisant pour les sauvegardes : $besoin Gio libres requis"
else
  bad "taille de la base illisible"
fi

[ "$ko" = 0 ] && echo "PRE-CONTROLE DC VERT" || echo "PRE-CONTROLE DC ROUGE : ne pas déployer"
exit "$ko"
