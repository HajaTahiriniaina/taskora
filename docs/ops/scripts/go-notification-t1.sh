#!/bin/bash
# GO-N3 : bascule de T1 de notification (lecture et marquage), une seule clé : NOTIFICATION_T1_UPSTREAM.
# Plan : docs/ops/plan-deploiement-notification-T1.md §4. A lancer par l'utilisateur : bash go-notification-t1.sh
# DRY=1 : portes seulement (lecture), sans sauvegarde, référence ni commutation.
# S'arrête avant toute commutation si une porte est rouge. Après la commutation, un contrôle rouge (ou une
# interruption du script) remet T1 sur api:80.
# SANS_REPETITION=1 : dispense explicite de la répétition RB0-RB9 de T1 (critère de bascule, cadrage §7.1).
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
BOARD_D=$HOME/taskora-backups/bascule-board-2026-12
export D="${D_NOTIF:-$HOME/taskora-backups/bascule-notification}"
stop() { echo "ARRET : $* (rien n'a été commuté)"; exit 1; }
# shellcheck source=session.sh
. "$OPS/session.sh" || stop "session.sh"
RETOUR_CMD="cd $CHECKOUT && docker compose exec -T web taskora-upstream set NOTIFICATION_T1_UPSTREAM=api:80"

echo "== 1. Pré-contrôle (services, redémarrages, disque)"
SHOW=1 bash "$OPS/precontrole.sh" || stop "pré-contrôle rouge"

echo "== 2. Amonts attendus"
A=$(amonts) && [ -n "$A" ] || stop "amonts illisibles"
for k in IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 \
  BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board \
  NOTIFICATION_T1_UPSTREAM=api:80 NOTIFICATION_T2_UPSTREAM=api:80 NOTIFICATION_T3_UPSTREAM=api:80; do
  grep -qx "$k" <<< "$A" || stop "amont attendu absent : $k"
done
echo "amonts conformes"

echo "== 3. Mesures N1-N7 et répétition"
grep -qx 'VERDICT_T1=OK' "$D/mesures-n1-n7.txt" 2> /dev/null || stop "mesures N1-N7 absentes ou rouges : lancer mesures-notification-n1-n7.sh (GO-N1)"
echo "mesures N1-N7 : OK"
# Le compte rendu doit porter la ligne « REPETITION_T1=REUSSIE » : sa seule présence ne suffit pas.
if grep -qx 'REPETITION_T1=REUSSIE' "$OPS"/../../reviews/*repetition-notification-t1*.md 2> /dev/null; then echo "répétition T1 : réussie (compte rendu)"
elif [ "${SANS_REPETITION:-0}" = 1 ]; then echo "répétition T1 : DISPENSEE (SANS_REPETITION=1)"
else stop "aucun compte rendu de répétition RB0-RB9 de T1 réussie (dispense explicite : SANS_REPETITION=1)"; fi

echo "== 4. L'image déployée contient T1, droits du compte"
interne() { docker compose exec -T web curl -s -m 5 "$@"; }
c=$(interne -o /dev/null -w '%{http_code}' http://notification:8080/api/notifications)
[ "$c" = 401 ] || stop "notification-service répond $c au lieu de 401 : image sans T1 (GO-N2 : go-notification-n2.sh)"
# Jamais de tube vers « grep -q » (SIGPIPE et pipefail, check-tubes.sh) : la sortie passe par une variable.
r=$(interne http://notification:8080/api/notifications/sonde/amont) || stop "réponse de notification-service illisible"
grep -q 'Ressource introuvable\.' <<< "$r" || stop "image sans T1 (GO-N2)"
g=$(dbq "select count(*) from information_schema.COLUMN_PRIVILEGES where GRANTEE=\"'notification'@'%'\" and TABLE_NAME='notification' and COLUMN_NAME='is_read' and PRIVILEGE_TYPE='UPDATE'")
[ "$g" = 1 ] || stop "droit UPDATE(is_read) du compte notification absent"
echo "image T1 en service, droit UPDATE(is_read) présent"

echo "== 5. Etat de la tranche précédente (board, dernière heure) et verify"
DEPUIS=$(date -u -v-1H +%Y-%m-%dT%H:%M:%SZ)
R=$(D="$BOARD_D" bash "$OPS/check-t2.sh" t5 "$DEPUIS"); echo "$R"
# porte MOTIF MANQUE : arrêt, en nommant ce qui manque, si le relevé de board ne contient pas MOTIF.
porte() { grep -qE -- "$1" <<< "$R" || stop "état non conforme de board sur la dernière heure : $2 (relevé ci-dessus)"; }
porte '^5xx hors EN1 des notifications: 0$' "réponses 5xx (hors 500 connus EN1), ou journal de web illisible"
porte '^ERROR: board 0 identity 0 notification 0 api ' "lignes ERROR dans board, identity ou notification, ou journal illisible"
porte '^FAILED total=0$' "envois en échec (outbox FAILED), ou base illisible"
porte '^verify=check exit=0$' "vérification des données de board (verify=check) en échec"
porte 'verify.regressed=0' "compteurs de vérification de board en hausse, ou résultat absent"
[ "${DRY:-0}" = 1 ] && { echo "DRY : portes vertes, arrêt avant sauvegarde"; exit 0; }

echo "== 6. Sauvegarde, relevés, référence"
S=$(dump "avant-n1-$(date -u +%Y%m%d-%H%M%S)"); echo "$S"; case "$S" in *'Dump completed=1') ;; *) stop "sauvegarde incomplète" ;; esac
ids > "$D/n1-ids-avant.txt" || stop "identifiants des conteneurs illisibles"
amonts > "$D/n1-amonts-avant.txt" || stop "amonts illisibles"
outbox
mkdir -p -m 700 "$D/verify-n1"; chmod 777 "$D/verify-n1" # conteneur en uid 10004 ; parent en 0700
rm -f "$D/verify-n1/baseline.json"
B=$(docker compose --profile notification run --rm --no-deps -T -v "$D/verify-n1:/verify" notification \
  --notification.verify=baseline --notification.verify.baseline-file=/verify/baseline.json 2>&1); rc=$?
echo "$B" | grep -E '^(V-N|notification\.verify)'
[ "$rc" = 0 ] && [ -s "$D/verify-n1/baseline.json" ] || stop "référence notification en échec (code $rc)"
for v in V-N1.type_inconnu V-N2.carte_sans_tableau V-N2.carte_autre_tableau V-N3.hachage_faux V-N6.en_attente_en_retard V-N6.echecs; do
  grep -qx "$v=0" <<< "$B" || stop "invariant non nul : $v"
done

echo "== 7. Bascule T1"
sonde_start n1 /api/notifications /api/notifications/unread-count /api/boards /api/me /api/health
COMMUTE=0
# Le retour ne doit pas être interrompu : signaux ignorés, commandes hors du groupe du terminal, sortie
# relue dans une variable (le terminal peut être fermé).
revenir() {
  trap '' INT TERM HUP PIPE
  echo "== RETOUR ARRIERE"; sonde_stop
  r=$(hors docker compose exec -T web taskora-upstream set NOTIFICATION_T1_UPSTREAM=api:80 2>&1); echo "$r"
  if ! a=$(hors docker compose exec -T web taskora-upstream show 2> /dev/null) || [ -z "$a" ]; then
    echo "RETOUR NON CONFIRME (amont illisible). Lancer à la main : $RETOUR_CMD"
  elif grep -x 'NOTIFICATION_T1_UPSTREAM=api:80' <<< "$a"; then echo "T1 de nouveau servie par Symfony."
  else echo "RETOUR NON CONFIRME. Lancer à la main : $RETOUR_CMD"; fi
}
sortie() { trap '' INT TERM HUP PIPE; sonde_stop; [ "$COMMUTE" = 0 ] || revenir; }
trap sortie EXIT
trap 'trap "" INT TERM HUP; exit 130' INT TERM HUP
sleep 5
T0=$(date -u +%Y-%m-%dT%H:%M:%SZ); echo "$T0" > "$D/n1-T0.txt"; echo "T0=$T0"
COMMUTE=1
docker compose exec -T web taskora-upstream set NOTIFICATION_T1_UPSTREAM=notification:8080; rc=$?
sleep 60; sonde_stop

echo "== 8. Contrôles à chaud"
ko=0; bad() { echo "ROUGE : $*"; ko=1; }
[ "$rc" = 0 ] || bad "commande de bascule, code $rc"
if amonts > "$D/n1-amonts-apres.txt"; then
  sed 's#^NOTIFICATION_T1_UPSTREAM=notification:8080$#NOTIFICATION_T1_UPSTREAM=api:80#' "$D/n1-amonts-apres.txt" | diff "$D/n1-amonts-avant.txt" - || bad "un autre amont a changé"
else bad "amonts illisibles"; fi
if ids > "$D/n1-ids-apres.txt"; then diff "$D/n1-ids-avant.txt" "$D/n1-ids-apres.txt" || bad "un conteneur a changé"
else bad "identifiants des conteneurs illisibles"; fi
c=$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$BASE/api/notifications"); echo "sans jeton : $c"
[ "$c" = 401 ] || bad "401 attendu sans jeton"
P=$(sonde_bilan n1); echo "$P"
echo "$P" | awk '{split($2,t,"=");split($3,a,"=");split($4,b,"="); if (t[2]+0==0||a[2]>5||b[2]>0) x=1} END{if (NR==0) x=1; exit x}' || bad "sondes"
[ "$ko" = 0 ] || export IMPORT_ATTENTE_S=0 # rouge acquis : le retour arrière n\'attend pas la fin d\'un import
bash "$OPS/check-notification.sh" chaud "$T0" || bad "contrôle à chaud"
[ "$ko" = 0 ] || exit 1   # le retour arrière est fait par le trap
COMMUTE=0

echo
echo "T1 BASCULEE, contrôles à chaud verts. T0=$T0."
echo "1. Aligner .env (vous seul) : NOTIFICATION_T1_UPSTREAM=notification:8080"
echo "2. Faire l'essai réel dans l'application (plan §4, « Essai réel ») : marquer lue, tout lire, supprimer."
echo "3. Puis le contrôle complet : bash $OPS/check-notification.sh essai"
echo "Sans essai puis contrôle CONFORME, la tranche n'est pas conforme."
echo "Retour arrière : $RETOUR_CMD"
echo "Après un retour arrière, remettre NOTIFICATION_T1_UPSTREAM=api:80 dans le .env (vous seul)."
