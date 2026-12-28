#!/bin/bash
# Bascule de T1 d'import-service (import d'un export Trello et vérification des identifiants), une seule clé :
# IMPORT_T1_UPSTREAM. Plan : docs/ops/plan-deploiement-import-T1.md §4. Après le déploiement commun (plan §2).
# A lancer par l'utilisateur : bash go-import-t1.sh
# DRY=1 : portes seulement (lecture ; ouvre et referme une connexion TCP vers api.trello.com:443, sans rien
# envoyer), sans sauvegarde, référence ni commutation.
# S'arrête avant toute commutation si une porte est rouge. Après la commutation, un contrôle rouge (ou une
# interruption du script) remet T1 sur api:80.
# SANS_REPETITION=1 : dispense explicite de la répétition de T1. Sans elle, un compte rendu doit porter sur le
# commit du checkout déployé (mêmes REP_CHEMINS, rien de non commité).
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
BOARD_D=$HOME/taskora-backups/bascule-board-2026-12
export D="${D_IMPORT:-$HOME/taskora-backups/bascule-import}"
stop() { echo "ARRET : $* (rien n'a été commuté)"; exit 1; }
# shellcheck source=session.sh
. "$OPS/session.sh" || stop "session.sh"
RETOUR_CMD="cd $CHECKOUT && docker compose exec -T web taskora-upstream set IMPORT_T1_UPSTREAM=api:80"
command -v jq > /dev/null || stop "outil absent : jq"

# Identifiants des conteneurs, import compris (ids de session.sh ne le connaît pas). Code 1 si l'un est illisible.
ids_import() {
  local l r=0
  ids || r=1
  l=$(docker inspect "$PROJET-import-1" --format '{{.Image}} {{.Created}} {{.State.StartedAt}}') || { l=illisible; r=1; }
  echo "import $l"
  return "$r"
}
# Valeur non secrète lue dans la configuration compose résolue ; la configuration entière n'est jamais affichée.
config_jq() { docker compose --profile import config --format json 2> /dev/null | jq -r "$1"; }
REP_CHEMINS="services/board-service services/import-service services/pom.xml frontend backend docker-compose.yml"
# Code 0 si ces chemins du checkout déployé sont ceux du commit $1. Commit inconnu ou git en échec : code 1.
meme_code() {
  local s
  # shellcheck disable=SC2086 # liste de chemins sans espace
  git -C "$CHECKOUT" diff --quiet "$1" -- $REP_CHEMINS 2> /dev/null || return 1
  # shellcheck disable=SC2086
  s=$(git -C "$CHECKOUT" status --porcelain --untracked-files=all -- $REP_CHEMINS 2> /dev/null) || return 1
  [ -z "$s" ]
}
# Limites de la pile entière (identity 768, board 1024, notification 512, attachment 1024, import 1536),
# 2048 pour database, api, web et converter (sans limite, estimation), et les deux « verify » (1536 + 1024).
BESOIN_MIO=9472

echo "== 0. Mémoire allouée à Docker"
m=$(docker info --format '{{.MemTotal}}' 2> /dev/null) || m=""
case "$m" in '' | *[!0-9]*) stop "mémoire allouée à Docker illisible" ;; esac
echo "Docker : $((m / 1048576)) Mio ; requis : $BESOIN_MIO Mio"
[ "$m" -ge $((BESOIN_MIO * 1048576)) ] ||
  stop "mémoire allouée à Docker insuffisante : allouer 10 Gio au moins (puis déclarer ce redémarrage voulu au go : REDEMARRAGE_VOULU=\"AAAA-MM-JJ HH:MM\", sans attente de 24 h)"

echo "== 1. Pré-contrôle (services, redémarrages, disque)"
SHOW=1 bash "$OPS/precontrole.sh" || stop "pré-contrôle rouge"
l=$(docker inspect "$PROJET-import-1" --format 'running={{.State.Running}} restarts={{.RestartCount}} health={{.State.Health.Status}}' 2> /dev/null) || l=absent
echo "import: $l"
[ "$l" = "running=true restarts=0 health=healthy" ] || stop "import-service absent ou non sain ($l) : déploiement commun (plan §2)"

echo "== 2. Amonts attendus"
A=$(amonts) && [ -n "$A" ] || stop "amonts illisibles"
for k in IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 \
  BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board \
  IMPORT_T1_UPSTREAM=api:80 IMPORT_T2_UPSTREAM=api:80; do
  grep -qx "$k" <<< "$A" || stop "amont attendu absent : $k"
done
echo "amonts conformes"

echo "== 3. Répétition"
reussie=0
couvre=""
for f in "$OPS"/../../reviews/*repetition-import-t1*.md; do
  [ -f "$f" ] && grep -qx 'REPETITION_IMPORT_T1=REUSSIE' "$f" || continue
  reussie=1
  for c in $(sed -n 's/^REPETITION_IMPORT_T1_COMMIT=\([0-9a-f]\{40\}\)$/\1/p' "$f"); do
    if meme_code "$c"; then couvre=$c; fi
  done
done
if [ -n "$couvre" ]; then echo "répétition : réussie sur $couvre, même code que le checkout déployé"
elif [ "${SANS_REPETITION:-0}" = 1 ]; then echo "répétition : DISPENSEE (SANS_REPETITION=1)"
elif [ "$reussie" = 1 ]; then stop "la répétition réussie ne porte pas sur le commit déployé ($REP_CHEMINS) : la rejouer sur ce commit (dispense explicite : SANS_REPETITION=1)"
else stop "aucun compte rendu de répétition d'import T1 réussie (dispense explicite : SANS_REPETITION=1)"; fi

echo "== 4. Ce que le déploiement commun doit avoir posé"
# board : limite de 1024 Mio ET image au tas de 60 % ensemble (I-ADR-11).
m=$(docker inspect "$PROJET-board-1" --format '{{.HostConfig.Memory}}') || stop "board illisible"
[ "$m" = 1073741824 ] || stop "limite mémoire de board : $m octets, attendu 1073741824 (1024 Mio)"
img=$(docker inspect "$PROJET-board-1" --format '{{.Image}}') || stop "board illisible"
e=$(docker image inspect "$img" --format '{{range .Config.Env}}{{println .}}{{end}}') || stop "image de board illisible"
grep -qE '^JAVA_TOOL_OPTIONS=.*-XX:MaxRAMPercentage=60( |$)' <<< "$e" || stop "l'image de board n'a pas le tas à 60 %"
m=$(docker inspect "$PROJET-import-1" --format '{{.HostConfig.Memory}}') || stop "import illisible"
[ "$m" = 1610612736 ] || stop "limite mémoire d'import : $m octets, attendu 1610612736 (1536 Mio)"
echo "board 1024 Mio et tas à 60 %, import 1536 Mio"
g=$(dbq "select group_concat(PRIVILEGE_TYPE order by PRIVILEGE_TYPE) from information_schema.TABLE_PRIVILEGES where GRANTEE=\"'board'@'%'\" and TABLE_NAME='trello_import_file'")
[ "$g" = "INSERT,SELECT" ] || stop "droits de board sur trello_import_file : « $g », attendu INSERT,SELECT"
g=$(dbq "select group_concat(PRIVILEGE_TYPE order by PRIVILEGE_TYPE) from information_schema.TABLE_PRIVILEGES where GRANTEE=\"'import'@'%'\" and TABLE_NAME='trello_import_file'")
[ "$g" = "DELETE,SELECT" ] || stop "droits d'import sur trello_import_file : « $g », attendu DELETE,SELECT"
g=$(dbq "select group_concat(COLUMN_NAME order by COLUMN_NAME) from information_schema.COLUMN_PRIVILEGES where GRANTEE=\"'import'@'%'\" and TABLE_NAME='trello_import_file' and PRIVILEGE_TYPE='UPDATE'")
[ "$g" = "attachment_id,error,status" ] || stop "droits UPDATE d'import sur trello_import_file : « $g »"
g=$(dbq "select count(*) from information_schema.TABLES where TABLE_SCHEMA='board' and TABLE_NAME='import_receipt'")
[ "$g" = 1 ] || stop "table board.import_receipt absente : board sans la migration d'import"
v=$(config_jq '.services["db-init"].environment.BOARD_GRANT_TRELLO_IMPORT')
[ "$v" = on ] || stop "BOARD_GRANT_TRELLO_IMPORT n'est pas « on » dans le .env racine : le prochain db-init retirerait le droit"
echo "droits en place et persistants"
c=$(docker compose exec -T web curl -s -m 5 -o /dev/null -w '%{http_code}' -X POST http://import:8080/api/import/trello)
[ "$c" = 401 ] || stop "import-service répond $c au lieu de 401 sans jeton"
c=$(docker compose exec -T web curl -s -m 5 -o /dev/null -w '%{http_code}' -X POST http://web:8088/internal/imports/trello)
[ "$c" = 401 ] || stop "relais 8088 vers board : $c au lieu de 401 sans secret (web sans l'emplacement, ou board arrêté)"
# Même secret des deux côtés : requête sans clé d'idempotence, refusée en 400 par board APRÈS le contrôle du
# secret, sans rien écrire. Le secret reste dans le conteneur d'import.
c=$(docker compose exec -T import bash -c 'exec 3<> /dev/tcp/web/8088 && printf "POST /internal/imports/trello HTTP/1.0\r\nHost: web\r\nX-Internal-Secret: %s\r\nContent-Type: application/json\r\nContent-Length: 2\r\n\r\n{}" "$INTERNAL_SECRET_IMPORT_TO_BOARD" >&3 && head -n 1 <&3' 2> /dev/null)
case "$c" in
  *" 400 "*) echo "secret d'import accepté par board" ;;
  *) stop "board refuse le secret d'import (ou relais en échec) : « ${c:-aucune réponse} »" ;;
esac

echo "== 5. Sortie réseau vers Trello (accord de l'utilisateur, plan §2)"
r=$(docker inspect "$PROJET-import-1" --format '{{range $k, $v := .NetworkSettings.Networks}}{{$k}} {{end}}') || stop "réseaux d'import illisibles"
[[ " $r" == *" ${PROJET}_import-egress "* ]] || stop "réseau de sortie non attaché à import : « Vérifier » (/check) répondrait 502"
r=$(config_jq '.services.import.networks | keys | join(",")')
[[ ",$r," == *",import-egress,"* ]] || stop "COMPOSE_FILE ne contient pas la surcouche import-egress : le prochain « up » retirerait la sortie"
# Ouverture TCP seule : aucune donnée, aucun identifiant.
hors docker compose exec -T import timeout 8 bash -c 'exec 3<> /dev/tcp/api.trello.com/443' > /dev/null 2>&1 || stop "aucune sortie vers api.trello.com:443"
echo "sortie ouverte"

echo "== 6. Etat présent des tranches en service (dernière heure au plus, jamais avant la dernière recréation)"
DEPUIS=$(date -u -v-1H +%Y-%m-%dT%H:%M:%SZ)
for s in web board import; do
  x=$(docker inspect "$PROJET-$s-1" --format '{{.State.StartedAt}}') || stop "$s illisible"
  # 180 s de démarrage (comme att_depuis) : les 502 d'une recréation annoncée ne sont pas des défauts.
  x=$(perl -MPOSIX=strftime -MTime::Local=timegm -e '@t = $ARGV[0] =~ /^(\d+)-(\d+)-(\d+)T(\d+):(\d+):(\d+)/ or die; print strftime("%Y-%m-%dT%H:%M:%SZ", gmtime(timegm($t[5], $t[4], $t[3], $t[2], $t[1] - 1, $t[0]) + $ARGV[1])), "\n"' "$x" "${IMPORT_MARGE:-180}") || stop "date de démarrage de $s illisible"
  if [[ "$x" > "$DEPUIS" ]]; then DEPUIS=$x; fi
done
[ "${IMPORT_MARGE:-180}" = 0 ] || [[ "$DEPUIS" < "$(date -u +%Y-%m-%dT%H:%M:%SZ)" ]] ||
  stop "un service vient d'être recréé : relancer après $DEPUIS"
echo "depuis $DEPUIS"
# Sans navigateur ouvert, le journal de web peut être vide sur la fenêtre : une requête de santé l'alimente.
curl -s -m 5 -o /dev/null "$BASE/api/health" || stop "santé publique injoignable"
sleep 2
# check-t2.sh retranche des 5xx les 503 « un autre import est en cours » : il doit en rester zéro. Ils sont
# comptés avant et après le relevé (un 503 arrivé entre les deux rend la porte rouge, jamais verte), et un
# import bloqué arrête ici, après l'attente d'un import en cours.
import_attendre "$DEPUIS"
occupes_web() {
  local l
  l=$(docker logs --since "$DEPUIS" "$PROJET-web-1" 2>&1) || { echo illisible; return; }
  import_occupe <<< "$l"
}
o1=$(occupes_web)
R=$(D="$BOARD_D" bash "$OPS/check-t2.sh" t5 "$DEPUIS")
echo "$R"
o2=$(occupes_web)
porte() { grep -qE -- "$1" <<< "$R" || stop "état non conforme depuis $DEPUIS : $2 (relevé ci-dessus) : transmettre cette sortie"; }
echo "503 d'import en cours (à part) : $o2"
[ "$o1" = "$o2" ] && [ "$o1" != illisible ] || stop "journal de web illisible, ou en mouvement : relancer"
l=$(docker logs --since "$DEPUIS" "$PROJET-web-1" 2>&1) || stop "journal de web illisible (docker logs)"
! import_bloque <<< "$l" || stop "$IMPORT_BLOQUE_DIT (depuis $DEPUIS) : transmettre cette sortie"
porte '^5xx hors EN1 des notifications: 0$' "réponses 5xx, ou journal de web illisible"
porte '^ERROR: board 0 identity 0 notification 0 api ' "lignes ERROR dans board, identity ou notification, ou journal illisible"
porte '^FAILED total=0$' "envois en échec (outbox FAILED), ou base illisible"
porte '^verify=check exit=0$' "vérification des données de board (verify=check) en échec"
porte 'verify.regressed=0' "compteurs de vérification de board en hausse, ou résultat absent"
l=$(docker logs --since "$DEPUIS" "$PROJET-import-1" 2>&1) || stop "journal d'import illisible"
# Nom complet : la ligne de démarrage « Picked up JAVA_TOOL_OPTIONS » contient « ExitOnOutOfMemoryError ».
[ "$(grep -cE ' ERROR |java\.lang\.OutOfMemoryError' <<< "$l")" = 0 ] || stop "erreurs dans le journal d'import depuis $DEPUIS"
[ "${DRY:-0}" = 1 ] && { echo "DRY : portes vertes, arrêt avant sauvegarde"; exit 0; }

echo "== 7. Sauvegarde, relevés, références"
S=$(dump "avant-i1-$(date -u +%Y%m%d-%H%M%S)")
echo "$S"
case "$S" in *'Dump completed=1') ;; *) stop "sauvegarde incomplète" ;; esac
ids_import > "$D/i1-ids-avant.txt" || stop "identifiants des conteneurs illisibles"
amonts > "$D/i1-amonts-avant.txt" || stop "amonts illisibles"
outbox
mkdir -p "$D/verify-i1" "$D/verify-board-i1" && chmod 700 "$D" || stop "dossiers des références"
chmod 777 "$D/verify-i1" "$D/verify-board-i1" # conteneurs en uid 10005 et 10001 ; parent en 0700
rm -f "$D/verify-i1/baseline.json" "$D/verify-board-i1/baseline.json"
B=$(docker compose --profile import run --rm --no-deps -T -v "$D/verify-i1:/verify" import \
  --import.verify=baseline --import.verify.baseline-file=/verify/baseline.json 2>&1)
rc=$?
grep -E '^(V-I|import\.verify)' <<< "$B"
[ "$rc" = 0 ] && [ -s "$D/verify-i1/baseline.json" ] || stop "référence d'import en échec (code $rc)"
for v in V-I3.statut_inconnu V-I4.url_hors_motif V-I7.prises_expirees; do
  grep -qx "$v=0" <<< "$B" || stop "invariant non nul : $v"
done
B=$(docker compose --profile board run --rm --no-deps -T -v "$D/verify-board-i1:/verify" board \
  --board.verify=baseline --board.verify.baseline-file=/verify/baseline.json 2>&1)
rc=$?
[ "$rc" = 0 ] && [ -s "$D/verify-board-i1/baseline.json" ] || stop "référence de board en échec (code $rc)"
echo "référence de board prise"

echo "== 8. Bascule T1 d'import"
sonde_start i1 /api/import/trello /api/boards /api/me /api/health
COMMUTE=0
# Le retour ne doit pas être interrompu : signaux ignorés, commandes hors du groupe du terminal, sortie
# relue dans une variable (le terminal peut être fermé).
revenir() {
  trap '' INT TERM HUP PIPE
  echo "== RETOUR ARRIERE"
  sonde_stop
  r=$(hors docker compose exec -T web taskora-upstream set IMPORT_T1_UPSTREAM=api:80 2>&1)
  echo "$r"
  if ! a=$(hors docker compose exec -T web taskora-upstream show 2> /dev/null) || [ -z "$a" ]; then
    echo "RETOUR NON CONFIRME (amont illisible). Lancer à la main : $RETOUR_CMD"
  elif grep -x 'IMPORT_T1_UPSTREAM=api:80' <<< "$a"; then echo "T1 d'import de nouveau servie par Symfony."
  else echo "RETOUR NON CONFIRME. Lancer à la main : $RETOUR_CMD"; fi
}
sortie() {
  trap '' INT TERM HUP PIPE
  sonde_stop
  [ "$COMMUTE" = 0 ] || revenir
}
trap sortie EXIT
trap 'trap "" INT TERM HUP; exit 130' INT TERM HUP
sleep 5
T0=$(date -u +%Y-%m-%dT%H:%M:%SZ)
echo "$T0" > "$D/i1-T0.txt"
echo "T0=$T0"
COMMUTE=1
docker compose exec -T web taskora-upstream set IMPORT_T1_UPSTREAM=import:8080
rc=$?
sleep 60
sonde_stop

echo "== 9. Contrôles à chaud"
ko=0
bad() { echo "ROUGE : $*"; ko=1; }
[ "$rc" = 0 ] || bad "commande de bascule, code $rc"
if amonts > "$D/i1-amonts-apres.txt"; then
  sed 's#^IMPORT_T1_UPSTREAM=import:8080$#IMPORT_T1_UPSTREAM=api:80#' "$D/i1-amonts-apres.txt" | diff "$D/i1-amonts-avant.txt" - || bad "un autre amont a changé"
else bad "amonts illisibles"; fi
if ids_import > "$D/i1-ids-apres.txt"; then diff "$D/i1-ids-avant.txt" "$D/i1-ids-apres.txt" || bad "un conteneur a changé"
else bad "identifiants des conteneurs illisibles"; fi
P=$(sonde_bilan i1)
echo "$P"
echo "$P" | awk '{split($2,t,"=");split($3,a,"=");split($4,b,"="); if (t[2]+0==0||a[2]>5||b[2]>0) x=1} END{if (NR==0) x=1; exit x}' || bad "sondes"
[ "$ko" = 0 ] || export IMPORT_ATTENTE_S=0 # rouge acquis : le retour arrière n\'attend pas la fin d\'un import
bash "$OPS/check-import-t1.sh" chaud "$T0" || bad "contrôle à chaud"
[ "$ko" = 0 ] || exit 1 # le retour arrière est fait par le trap
COMMUTE=0

echo
echo "T1 D'IMPORT BASCULEE, contrôles à chaud verts. T0=$T0."
echo "1. Aligner .env (vous seul) : IMPORT_T1_UPSTREAM=import:8080"
echo "2. Faire l'essai réel (plan §5). Page des tableaux, « Importer depuis Trello ». La case « Copier les"
echo "   pièces jointes dans Taskora » est cochée par défaut. Choisir le petit export, décocher la case,"
echo "   « Importer » ; ouvrir le tableau créé ; rouvrir la fenêtre, choisir un fichier .json contenant"
echo "   seulement {}, décocher à nouveau, « Importer » : refus. Puis, dans la même fenêtre, choisir l'export,"
echo "   cocher la case, clé = 32 fois 0, jeton = 64 fois 0, « Importer ». Attendu : « Trello a refusé la clé"
echo "   ou le jeton (expiré ou révoqué ?)… », rien d'importé, pas d'erreur 502."
echo "3. Puis le contrôle complet : bash $OPS/check-import-t1.sh essai"
echo "Sans essai puis contrôle CONFORME, la tranche n'est pas conforme."
echo "Retour arrière : $RETOUR_CMD"
echo "Après un retour arrière, remettre IMPORT_T1_UPSTREAM=api:80 dans le .env (vous seul)."
