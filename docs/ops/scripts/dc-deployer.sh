#!/bin/bash
# Déploiement commun (plan-deploiement-commun.md) : sauvegarde, étiquettes de retour, checkout de production
# sur le commit construit, comptes et droits, puis les services un par un (--no-deps), sondes sans écriture
# dans les données, contrôles complets, dc-fin.txt. AUCUNE route n'est commutée. La base n'est pas recréée.
# A lancer par l'utilisateur, dans un terminal, après dc-construire.sh :
#   bash dc-deployer.sh <commit> <s3|local> <avec-import|sans-import>      ;  DRY=1 : portes seulement
# Un point rouge, un Ctrl-C ou la fermeture du terminal ramène l'état d'avant (dc-retour.sh). Après un arrêt
# brutal (coupure de courant, processus tué), relancer la même commande reprend là où elle s'est arrêtée.
# Dérogation explicite : SANS_REPETITION=1.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
export D="${D_DC:-$HOME/taskora-backups/deploiement-commun}"
stop() { echo "ARRET : $*"; exit 1; }
# shellcheck source=session.sh
. "$OPS/session.sh" || stop "session.sh"
# shellcheck source=commun-dc.sh
. "$OPS/commun-dc.sh" || stop "commun-dc.sh"
case "$OPS/" in "$CHECKOUT"/*) stop "ces scripts changent le checkout de production : les lancer depuis un autre dossier (worktree)" ;; esac
dc_arguments "$@"

# ---------------------------------------------------------------- où en est-on ?
REPRISE=0
if [ -f "$ETAT" ]; then
  if [ "$(etat_lit releve)" = fait ] && [ "$(etat_lit retour)" = "" ]; then
    [ "$(etat_lit commit) $(etat_lit stockage) $(etat_lit import)" = "$COMMIT $STOCKAGE $IMPORT" ] ||
      stop "un autre déploiement est en cours ou terminé (commit $(etat_lit commit)) : dc-retour.sh d'abord"
    if [ "$(etat_lit fini)" = oui ]; then echo "DEJA TERMINE : déploiement commun de $COURT (dc-fin.txt : $(cat "$D/dc-fin.txt" 2> /dev/null))"; exit 0; fi
    REPRISE=1
  elif [ "$(etat_lit retour)" = en-cours ] || [ "$(etat_lit retour)" = partiel ]; then
    stop "un retour arrière n'est pas terminé : bash $OPS/dc-retour.sh"
  else
    mv "$ETAT" "$D/dc-etat-$(date -u +%Y%m%d-%H%M%S)-$$.txt" || stop "état précédent impossible à archiver"
  fi
fi
if grep -qx "REPETITION_DC=REUSSIE $COMMIT" "$OPS"/../../reviews/*repetition-deploiement-commun*.md 2> /dev/null; then echo "répétition : réussie sur ce commit"
elif [ "${SANS_REPETITION:-0}" = 1 ]; then echo "répétition : DISPENSEE (SANS_REPETITION=1)"
else stop "aucun compte rendu « REPETITION_DC=REUSSIE $COMMIT » dans docs/reviews (dispense explicite : SANS_REPETITION=1) ; rien n'a été recréé"; fi

if [ "$REPRISE" = 1 ]; then
  echo "REPRISE du déploiement de $COURT, dernière étape faite : $(etat_lit etape)"
  AVANT=$(etat_lit compose_avant)
  export COMPOSE_FILE="$AVANT"
  [ "$(git -C "$CHECKOUT" rev-parse HEAD)" != "$COMMIT" ] || COMPOSE_FILE=$(etat_lit compose_apres)
else
  bash "$OPS/dc-precontrole.sh" "$COMMIT" "$STOCKAGE" "$IMPORT" || stop "pré-contrôle rouge ; rien n'a été recréé"
  AVANT=$(fichiers_de notification) || stop "fichiers compose illisibles"
  export COMPOSE_FILE="$AVANT"
fi
[ "${DRY:-0}" = 1 ] && { echo "DRY : portes vertes, arrêt avant sauvegarde"; exit 0; }

# ---------------------------------------------------------------- accords
confirme() { # confirme EXPLICATION : « OUI » au terminal, sinon arrêt
  local r=""
  echo "$1"
  [ -t 0 ] || stop "ce point demande de taper OUI : lancer le script dans un terminal ; rien n'a été recréé"
  printf 'Tapez OUI pour continuer : '
  read -r r || r=""
  [ "$r" = OUI ] || stop "non confirmé ; rien n'a été recréé"
}
if [ "$REPRISE" = 0 ]; then
  confirme "Coupures brèves à prévoir, service par service (notifications, Symfony, tout le site quelques secondes, connexion, tableaux). Personne ne doit importer ni téléverser pendant le déploiement."
  [ "$IMPORT" != avec-import ] || confirme "avec-import : la surcouche import-egress donne à import l'accès à tout Internet et sans doute à ce Mac et à votre réseau local (Docker ne filtre pas ; la limite à Trello est dans le code)."
  [ "$STOCKAGE" != local ] || confirme "Stockage local : des ACL sont posées sur le volume réel « uploads » (métadonnées, fichiers inchangés) pour qu'attachment puisse les lire."
fi

# ---------------------------------------------------------------- relevé avant tout changement
panne() { # panne ETAPE : répétition seulement (pile jetable)
  [ "$PROJET" != taskora ] || return 0
  case "${DC_PANNE:-}" in
    "$1") echo "PANNE SIMULEE : $1"; exit 1 ;;
    "$1:coupure") echo "PANNE SIMULEE : $1:coupure"; kill -9 $$ ;;
    "$1:attente") echo "PANNE SIMULEE : $1:attente"; sleep 30 ;;
  esac
}
etape() { etat_pose etape "$1"; echo "== étape $1 faite"; panne "$1"; }
if [ "$REPRISE" = 0 ]; then
  echo "== Sauvegarde, étiquettes de retour, relevés"
  (umask 077; : > "$ETAT") || stop "état impossible à écrire"
  etat_pose commit "$COMMIT"
  etat_pose stockage "$STOCKAGE"
  etat_pose import "$IMPORT"
  etat_pose commit_avant "$(git -C "$CHECKOUT" rev-parse HEAD)"
  etat_pose ref_avant "$(git -C "$CHECKOUT" symbolic-ref -q --short HEAD || git -C "$CHECKOUT" rev-parse HEAD)"
  etat_pose compose_avant "$AVANT"
  etat_pose compose_apres "$(fichiers_apres "$AVANT")"
  # Avant db-init : la sauvegarde n'est retenue qu'une fois restaurée et comparée.
  sauvegarde_prouvee "avant-dc-$(date -u +%Y%m%d-%H%M%S)" || stop "sauvegarde non prouvée restaurable ; rien n'a été recréé"
  # Correctif en place avant DC : ce que le retour devra remettre.
  o=$(surcouche_board) && [ -n "$o" ] || stop "surcouche de board illisible ; rien n'a été recréé"
  (umask 077; cp "$o" "$D/board.override.yml") || stop "copie de la surcouche ; rien n'a été recréé"
  etat_pose cc_surcouche "$o"
  (umask 077; conf_web > "$D/dc-nginx-avant.conf") && [ -s "$D/dc-nginx-avant.conf" ] || stop "default.conf de web illisible ; rien n'a été recréé"
  for s in $DC_REMPLACES; do
    i=$(image_de "$s") && [ -n "$i" ] || stop "image de $s illisible ; rien n'a été recréé"
    docker tag "$i" "$PROJET-$s:avant-dc" || stop "étiquette de retour de $s ; rien n'a été recréé"
    etat_pose "img_$s" "$i"
    etat_pose "cree_$s" "$(cree_de "$s")"
  done
  amonts > "$D/dc-amonts-avant.txt" && [ -s "$D/dc-amonts-avant.txt" ] || stop "amonts illisibles ; rien n'a été recréé"
  for s in database converter; do docker inspect "$(cont "$s")" --format "$s {{.Id}} {{.State.StartedAt}}" || exit 1; done > "$D/dc-fixes-avant.txt" || stop "base ou convertisseur illisible"
  mkdir -p "$D/verify-dc" && chmod 700 "$D" && chmod 777 "$D/verify-dc" || stop "dossier de la référence"
  rm -f "$D/verify-dc/baseline.json"
  R=$(verify_baseline dc 2>&1)
  case "$R" in *'exit=0'*) ;; *) echo "$R" | tail -5; stop "référence de board en échec ; rien n'a été recréé" ;; esac
  etat_pose releve fait
  if [ "$PROJET" != taskora ] && [ "${DC_PANNE:-}" = releve ]; then
    etat_pose retour fait
    echo "PANNE SIMULEE : releve ; rien n'a été recréé"
    exit 1
  fi
fi

# ---------------------------------------------------------------- à partir d'ici, tout rouge revient en arrière
VERT=0
sortie() {
  trap '' INT TERM HUP PIPE
  [ "$VERT" = 1 ] && return
  echo "== ROUGE ou interruption : retour à l'état d'avant"
  hors bash "$OPS/dc-retour.sh"
}
trap sortie EXIT
trap 'trap "" INT TERM HUP; exit 130' INT TERM HUP
rouge() { echo "ROUGE : $*"; exit 1; }

echo "== Checkout de production sur $COURT"
if [ "$(git -C "$CHECKOUT" rev-parse HEAD)" != "$COMMIT" ]; then
  # Hors du groupe du terminal : un Ctrl-C ne coupe pas git au milieu de l'écriture des fichiers.
  hors git -C "$CHECKOUT" checkout -q --detach "$COMMIT" || rouge "changement de commit refusé par git"
fi
COMPOSE_FILE=$(etat_lit compose_apres)
export COMPOSE_FILE
etape checkout

image_cible() { docker image inspect "$PROJET-$1:dc-$COURT" --format '{{.Id}}'; }
etiqueter() { hors docker tag "$PROJET-$1:dc-$COURT" "$PROJET-$1:latest" || rouge "étiquette de $1"; }
# recreer SERVICE : la simulation ne doit toucher que lui ; image attendue, santé. Sans effet s'il est déjà à jour.
recreer() {
  local r n
  etiqueter "$1"
  r=$(dcc --dry-run up -d --no-deps --no-build "$1" 2>&1) || rouge "simulation de $1"
  n=$(grep -vi orphan <<< "$r" | grep -oE "$PROJET-[a-z-]+-[0-9]+" | sort -u | tr '\n' ' ')
  [ "$n" = "$(cont "$1") " ] || rouge "la simulation de $1 touche : ${n:-rien}"
  dcc up -d --no-deps --no-build "$1" || rouge "recréation de $1"
  attendre_sain "$1" || rouge "$1 non sain"
  [ "$(image_de "$1")" = "$(image_cible "$1")" ] || rouge "$1 n'a pas l'image de $COURT"
}
une_fois() { # une_fois SERVICE [ARGS] : conteneur jetable, code 0 exigé
  dcc run --rm --no-deps -T "$@" || rouge "$1 en échec"
}
code_depuis_api() { # METHODE URL
  docker compose exec -T api curl -s -m 10 -o /dev/null -w '%{http_code}' -X "$1" "$2" < /dev/null
}

echo "== Comptes et droits (base non recréée)"
# Mots de passe de board et notification vidés : leurs comptes et droits ne sont ni retirés ni réécrits.
sans=(-e BOARD_DB_PASSWORD= -e NOTIFICATION_DB_PASSWORD=)
[ "$IMPORT" = avec-import ] || sans=("${sans[@]}" -e IMPORT_DB_PASSWORD=)
une_fois "${sans[@]}" db-init
if [ "$IMPORT" = avec-import ]; then
  base_app=$(docker exec "$(cont database)" printenv MARIADB_DATABASE) || rouge "nom de la base illisible"
  dbq "GRANT INSERT ON \`$base_app\`.\`trello_import_file\` TO 'board'@'%'" || rouge "droit INSERT de board sur trello_import_file"
fi
etape base

echo "== attachment (neuf, non routé)"
etiqueter jwt-public
une_fois jwt-public
if [ "$STOCKAGE" = local ]; then
  etiqueter uploads-acl
  une_fois uploads-acl
fi
recreer attachment
une_fois attachment --attachment.storage-check
c=$(code_depuis_api GET http://attachment:8080/api/attachments/0/content) || c=000
[ "$c" = 401 ] || rouge "attachment sans jeton : $c au lieu de 401"
etape attachment

if [ "$IMPORT" = avec-import ]; then
  echo "== import (neuf, non routé)"
  recreer import
  c=$(code_depuis_api POST http://import:8080/api/import/trello) || c=000
  [ "$c" = 401 ] || rouge "import sans jeton : $c au lieu de 401"
  etape import
fi

echo "== notification"
recreer notification
attendre_route /api/notifications 401 || rouge "notifications par web"
etape notification

echo "== api (Symfony : second secret accepté)"
recreer api
attendre_route /api/health 200 || rouge "Symfony par web"
etape api

echo "== web (emplacements internes ; amonts conservés)"
recreer web
attendre_route /api/health 200 || rouge "site après web"
A=$(amonts) && [ -n "$A" ] || rouge "amonts illisibles"
[ "$(sans_ajouts "$A")" = "$(sans_ajouts "$(cat "$D/dc-amonts-avant.txt")")" ] || rouge "un amont a changé"
[ "$(grep -cE "$CLES_AJOUTEES" <<< "$A")" = 4 ] && ajouts_au_defaut "$A" || rouge "clés d'import ou de gateway absentes ou routées"
etape web

echo "== identity"
recreer identity
attendre_route /api/me 401 || rouge "identity par web"
etape identity

# ---------------------------------------------------------------- sondes sans écriture AVANT board
echo "== Sondes de l'adresse fixe (board pas encore recréé)"
interne() { # interne VARIABLE_DU_SECRET|- URL : POST {} depuis api, « corps code » ; le secret reste dans le conteneur
  # printf est interne au shell et curl lit l'en-tête sur son entrée : le secret n'est dans aucun argument.
  docker compose exec -T api sh -c 's=""; [ "$0" = - ] || s=$(printenv "$0"); printf "X-Internal-Secret: %s\n" "$s" | curl -s -m 10 -w " %{http_code}" -X POST -H "Content-Type: application/json" -H @- -d "{}" "$1"' "$1" "$2" < /dev/null
}
sonde() { # sonde SECRET URL CODE MOTIF
  local r
  r=$(interne "$1" "$2") || rouge "sonde sans réponse : $2"
  [ "${r##* }" = "$3" ] || rouge "sonde $2 : ${r##* } au lieu de $3 (401 : secret ; 404 : image ou emplacement)"
  [ -z "$4" ] || grep -q -- "$4" <<< "$r" || rouge "sonde $2 : réponse inattendue"
}
for h in http://api:80 http://notification:8080 "$ADRESSE_INTERNE"; do
  sonde INTERNAL_SECRET_BOARD_TO_NOTIFICATION "$h/internal/notifications" 400 eventId
done
for h in http://api:80 http://attachment:8080 "$ADRESSE_INTERNE"; do
  sonde INTERNAL_SECRET_BOARD_TO_ATTACHMENT "$h/internal/storage/inspect" 400 keys
  sonde INTERNAL_SECRET_BOARD_TO_ATTACHMENT "$h/internal/storage/release" 400 eventId
  sonde INTERNAL_SECRET_BOARD_TO_ATTACHMENT "$h/internal/attachments/2147483647/thumbnail" 404 ''
  sonde - "$h/internal/attachments/2147483647/thumbnail" 401 ''
done
echo "sondes conformes (notifications, stockage)"
etape sondes

echo "== board (1024 Mio et tas à 60 % ensemble ; adresses fixes et secrets)"
recreer board
[ "$(docker inspect "$(cont board)" --format '{{.HostConfig.Memory}}')" = 1073741824 ] || rouge "limite mémoire de board"
for k in NOTIFICATION_INTERNAL_URL STORAGE_INTERNAL_URL; do
  [ "$(valeur_conteneur board "$k")" = "$ADRESSE_INTERNE" ] || rouge "board sans $k"
done
attendre_route /api/boards 401 || rouge "tableaux par web"
if [ "$IMPORT" = avec-import ]; then
  c=$(code_depuis_api POST "$ADRESSE_INTERNE/internal/imports/trello") || c=000
  [ "$c" = 401 ] || rouge "relais d'import sans secret : $c au lieu de 401"
  # Secret accepté par board : requête sans clé d'idempotence, refusée en 400 sans rien écrire.
  c=$(docker compose exec -T import bash -c 'exec 3<> /dev/tcp/web/8088 && printf "POST /internal/imports/trello HTTP/1.0\r\nHost: web\r\nX-Internal-Secret: %s\r\nContent-Type: application/json\r\nContent-Length: 2\r\n\r\n{}" "$INTERNAL_SECRET_IMPORT_TO_BOARD" >&3 && head -n 1 <&3' < /dev/null 2> /dev/null) || c=""
  case "$c" in *" 400 "*) ;; *) rouge "board refuse le secret d'import : ${c:-aucune réponse}" ;; esac
fi
# Relais de l'import T2 (attachment et board), sans écriture : sans secret, 401 du service visé.
for u in /internal/imports/files /internal/imports/trello/2147483647/abandon; do
  c=$(code_depuis_api POST "$ADRESSE_INTERNE$u") || c=000
  [ "$c" = 401 ] || rouge "relais $u sans secret : $c au lieu de 401"
done
if [ "$IMPORT" = avec-import ]; then
  # Secrets acceptés : requêtes refusées en 400 avant toute lecture (ni en-têtes d'import, ni fichier à abandonner).
  for x in "/internal/imports/files INTERNAL_SECRET_IMPORT_TO_ATTACHMENT {}" \
    '/internal/imports/trello/2147483647/abandon INTERNAL_SECRET_IMPORT_TO_BOARD {"files":[]}'; do
    read -r u k b <<< "$x"
    c=$(docker compose exec -T import bash -c 'exec 3<> /dev/tcp/web/8088 && printf "POST %s HTTP/1.0\r\nHost: web\r\nX-Internal-Secret: %s\r\nContent-Type: application/json\r\nContent-Length: %s\r\n\r\n%s" "$0" "${!1}" "${#2}" "$2" >&3 && head -n 1 <&3' "$u" "$k" "$b" < /dev/null 2> /dev/null) || c=""
    case "$c" in *" 400 "*) ;; *) rouge "relais $u avec le secret d'import : ${c:-aucune réponse}" ;; esac
  done
fi
etape board

# ---------------------------------------------------------------- contrôles complets
echo "== Contrôles complets"
services="web api identity board notification database converter attachment"
[ "$IMPORT" != avec-import ] || services="$services import"
for s in $services; do
  l=$(docker inspect "$(cont "$s")" --format 'running={{.State.Running}} restarts={{.RestartCount}} health={{if .State.Health}}{{.State.Health.Status}}{{else}}-{{end}}') || rouge "$s illisible"
  echo "$s: $l"
  case "$l" in "running=true restarts=0 health=healthy" | "running=true restarts=0 health=-") ;; *) rouge "$s : $l" ;; esac
done
F=$(for s in database converter; do docker inspect "$(cont "$s")" --format "$s {{.Id}} {{.State.StartedAt}}" || exit 1; done) || rouge "base ou convertisseur illisible"
[ "$F" = "$(cat "$D/dc-fixes-avant.txt")" ] || rouge "la base ou le convertisseur a été recréé ou redémarré"
droits() { dbq "select group_concat(PRIVILEGE_TYPE order by PRIVILEGE_TYPE) from information_schema.TABLE_PRIVILEGES where GRANTEE=\"'$1'@'%'\" and TABLE_NAME='$2'"; }
g=$(droits notification internal_event_receipt)
[ "$g" = "INSERT,SELECT" ] || rouge "droits de notification sur internal_event_receipt : $g"
g=$(droits attachment attachment)
[ "$g" = "DELETE,INSERT,SELECT" ] || rouge "droits d'attachment sur attachment : $g"
g=$(droits board attachment)
[ "$g" = "INSERT,SELECT" ] || rouge "droits de board sur attachment (fichiers de commentaire) : $g"
if [ "$IMPORT" = avec-import ]; then
  g=$(droits board trello_import_file)
  [ "$g" = "INSERT,SELECT" ] || rouge "droits de board sur trello_import_file : $g"
  g=$(droits import trello_import_file)
  [ "$g" = "DELETE,SELECT" ] || rouge "droits d'import sur trello_import_file : $g"
fi
# Copie des fichiers Trello : droits par colonne d'attachment sur card (hors lecture du §4.4) et comment.
g=$(dbq "select coalesce(group_concat(concat(TABLE_NAME,'.',COLUMN_NAME,':',PRIVILEGE_TYPE) order by TABLE_NAME,COLUMN_NAME,PRIVILEGE_TYPE),'aucun') from information_schema.COLUMN_PRIVILEGES where GRANTEE=\"'attachment'@'%'\" and (TABLE_NAME='comment' or (TABLE_NAME='card' and COLUMN_NAME in ('description','cover_attachment_id','cover')))")
attendu=aucun
[ "$IMPORT" != avec-import ] || attendu=card.cover:UPDATE,card.cover_attachment_id:SELECT,card.cover_attachment_id:UPDATE,card.description:SELECT,card.description:UPDATE,comment.card_id:SELECT,comment.content:SELECT,comment.content:UPDATE,comment.id:SELECT
[ "$g" = "$attendu" ] || rouge "droits d'attachment sur card et comment (fichiers Trello) : $g"
chmod 777 "$D/verify-dc" 2> /dev/null
R=$(verify_check dc 2>&1)
case "$R" in *'exit=0'*) echo "verify de board : conforme" ;; *) echo "$R" | tail -5; rouge "verify de board" ;; esac
attente_outbox 180 > /dev/null || { outbox; rouge "outbox non vidée ou en échec"; }
echo "outbox : vide, 0 échec"
for s in board identity notification attachment import; do
  [ "$s" != import ] || [ "$IMPORT" = avec-import ] || continue
  l=$(docker logs "$(cont "$s")" 2>&1) || rouge "journal de $s illisible"
  n=$(grep -cE ' ERROR |java\.lang\.OutOfMemoryError' <<< "$l")
  [ "$n" = 0 ] || rouge "$s : $n lignes ERROR"
done
echo "journaux des services Java : 0 ERROR"
attendre_route /api/health 200 || rouge "santé publique"
corps_refuses || rouge "un corps annoncé sans jeton n'est plus refusé"
g=$(docker ps -aq --filter "name=^$(cont gateway)\$") || rouge "liste des conteneurs illisible"
[ -z "$g" ] || rouge "un conteneur gateway existe : DC ne la démarre pas"
etape controles

# ---------------------------------------------------------------- fin
FIN=$(date -u +%Y-%m-%dT%H:%M:%SZ)
(umask 077; echo "$FIN" > "$D/dc-fin.txt") || rouge "dc-fin.txt"
# La porte « 0 × 5xx » de T3 de notification part de cet instant.
mkdir -p "$HOME/taskora-backups/bascule-notification" && chmod 700 "$HOME/taskora-backups/bascule-notification" && cp "$D/dc-fin.txt" "$HOME/taskora-backups/bascule-notification/dc-fin.txt" || rouge "dc-fin.txt de notification"
etat_pose fini oui
VERT=1

echo
echo "DEPLOIEMENT COMMUN TERMINE à $FIN : images de $COURT, aucune route commutée."
# La liste des fichiers compose doit venir du .env pour que les prochaines commandes gardent les surcouches.
liste=$(etat_lit compose_apres)
liste=${liste//"$CHECKOUT"\//}
sans_env=$(env -u COMPOSE_FILE docker compose --profile attachment --profile import config --format json 2> /dev/null) || sans_env=""
persiste=oui
if [ "$STOCKAGE" = s3 ]; then
  [ "$(jq -r '.services.attachment.networks | has("storage_egress")' <<< "${sans_env:-{}}" 2> /dev/null)" = true ] || persiste=non
else
  [ "$(jq -r '[.services.attachment.volumes[]?.target] | index("/srv/uploads") != null' <<< "${sans_env:-{}}" 2> /dev/null)" = true ] || persiste=non
fi
if [ "$IMPORT" = avec-import ]; then
  [ "$(jq -r '.services.import.networks | has("import-egress")' <<< "${sans_env:-{}}" 2> /dev/null)" = true ] || persiste=non
fi
if [ "$persiste" = non ]; then
  echo "A FAIRE MAINTENANT (vous seul) : remplacer la ligne COMPOSE_FILE du .env racine par :"
  echo "  COMPOSE_FILE=$liste"
fi
echo "Interdit désormais : toute image d'api ou de web antérieure tant que board a les nouveaux secrets ;"
echo "« docker compose up » sans --no-deps ou sans nom de service (il recréerait la base et le reste)."
echo "Retour arrière, tant qu'aucune tranche n'est basculée : bash $OPS/dc-retour.sh"
