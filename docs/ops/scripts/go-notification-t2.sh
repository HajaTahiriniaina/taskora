#!/bin/bash
# Bascule de T2 de notification (appareils Web Push), une seule clé : NOTIFICATION_T2_UPSTREAM.
# Plan : docs/ops/plan-deploiement-notification-T2.md §4. Après prep-notification-t2.sh.
# A lancer par l'utilisateur, dans un terminal (la porte T1 peut demander « OUI ») : bash go-notification-t2.sh
# DRY=1 : portes seulement (lecture), sans sauvegarde, référence ni commutation.
# S'arrête avant toute commutation si une porte est rouge. Après la commutation, un contrôle rouge (ou une
# interruption du script) remet T2 sur api:80.
# SANS_REPETITION=1 : dispense explicite de la répétition de T2.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
BOARD_D=$HOME/taskora-backups/bascule-board-2026-12
export D="${D_NOTIF:-$HOME/taskora-backups/bascule-notification}"
stop() { echo "ARRET : $* (rien n'a été commuté)"; exit 1; }
# shellcheck source=session.sh
. "$OPS/session.sh" || stop "session.sh"
# shellcheck source=commun-notification-t2.sh
. "$OPS/commun-notification-t2.sh" || stop "commun-notification-t2.sh"
RETOUR_CMD="cd $CHECKOUT && docker compose exec -T web taskora-upstream set NOTIFICATION_T2_UPSTREAM=api:80"

echo "== 1. Pré-contrôle (services, redémarrages, disque)"
SHOW=1 bash "$OPS/precontrole.sh" || stop "pré-contrôle rouge"

echo "== 2. Amonts attendus"
A=$(amonts) && [ -n "$A" ] || stop "amonts illisibles"
for k in IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 \
  BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board \
  NOTIFICATION_T1_UPSTREAM=notification:8080 NOTIFICATION_T2_UPSTREAM=api:80 NOTIFICATION_T3_UPSTREAM=api:80; do
  grep -qx "$k" <<< "$A" || stop "amont attendu absent : $k"
done
echo "amonts conformes"

echo "== 3. T1 basculée et conforme ; répétition de T2"
porte_t1
if grep -qx 'REPETITION_T2=REUSSIE' "$OPS"/../../reviews/*repetition-notification-t2*.md 2> /dev/null; then echo "répétition T2 : réussie (compte rendu)"
elif [ "${SANS_REPETITION:-0}" = 1 ]; then echo "répétition T2 : DISPENSEE (SANS_REPETITION=1)"
else stop "aucun compte rendu de répétition de T2 réussie (dispense explicite : SANS_REPETITION=1)"; fi

echo "== 4. Image avec T2, droits du compte"
interne() { docker compose exec -T web curl -s -m 5 "$@"; }
c=$(interne -o /dev/null -w '%{http_code}' http://notification:8080/api/push)
[ "$c" = 401 ] || stop "notification-service répond $c au lieu de 401 sur /api/push : image sans T2"
r=$(interne http://notification:8080/api/push/sonde/amont) || stop "réponse de notification-service illisible"
grep -q 'Ressource introuvable\.' <<< "$r" || stop "image sans T2"
g=$(dbq "select group_concat(PRIVILEGE_TYPE order by PRIVILEGE_TYPE) from information_schema.TABLE_PRIVILEGES where GRANTEE=\"'notification'@'%'\" and TABLE_NAME='push_subscription'")
[ "$g" = "DELETE,INSERT,SELECT" ] || stop "droits du compte notification sur push_subscription : « $g », attendu DELETE,INSERT,SELECT (plan §1)"
g=$(dbq "select group_concat(COLUMN_NAME order by COLUMN_NAME) from information_schema.COLUMN_PRIVILEGES where GRANTEE=\"'notification'@'%'\" and TABLE_NAME='push_subscription' and PRIVILEGE_TYPE='UPDATE'")
[ "$g" = "auth,device,last_success_at,p256dh,user_id" ] || stop "droits UPDATE sur push_subscription : « $g » (plan §1)"
echo "image T2 en service, droits sur push_subscription exacts"

echo "== 5. Sortie réseau et clés VAPID du conteneur en service"
sortie_attachee || stop "réseau de sortie non attaché : lancer prep-notification-t2.sh"
sortie_ouverte || stop "aucune sortie vers fcm.googleapis.com:443"
pub=$(empreinte notification VAPID_PUBLIC_KEY) || stop "environnement de notification illisible"
suj=$(empreinte notification VAPID_SUBJECT) || stop "environnement de notification illisible"
vapid_identique "$pub" "$suj"
echo "sortie ouverte"

echo "== 6. Etat des tranches précédentes (board, T1) et verify"
DEPUIS=$(depuis_porte)
echo "depuis $DEPUIS"
R=$(D="$BOARD_D" bash "$OPS/check-t2.sh" t5 "$DEPUIS")
echo "$R"
porte() { grep -qE -- "$1" <<< "$R" || stop "état non conforme depuis $DEPUIS : $2 (relevé ci-dessus) : transmettre cette sortie"; }
porte '^5xx hors EN1 des notifications: 0$' "réponses 5xx, ou journal de web illisible"
porte '^ERROR: board 0 identity 0 notification 0 api ' "lignes ERROR dans board, identity ou notification, ou journal illisible"
porte '^FAILED total=0$' "envois en échec (outbox FAILED), ou base illisible"
porte '^verify=check exit=0$' "vérification des données de board (verify=check) en échec"
porte 'verify.regressed=0' "compteurs de vérification de board en hausse, ou résultat absent"
[ "${DRY:-0}" = 1 ] && { echo "DRY : portes vertes, arrêt avant sauvegarde"; exit 0; }

echo "== 7. Sauvegarde, relevés, référence"
S=$(dump "avant-nt2-$(date -u +%Y%m%d-%H%M%S)")
echo "$S"
case "$S" in *'Dump completed=1') ;; *) stop "sauvegarde incomplète" ;; esac
ids > "$D/nt2-ids-avant.txt" || stop "identifiants des conteneurs illisibles"
amonts > "$D/nt2-amonts-avant.txt" || stop "amonts illisibles"
outbox
mkdir -p "$D/verify-nt2" && chmod 700 "$D" || stop "dossier de la référence"
chmod 777 "$D/verify-nt2" # conteneur en uid 10004 ; parent en 0700
rm -f "$D/verify-nt2/baseline.json"
B=$(docker compose --profile notification run --rm --no-deps -T -v "$D/verify-nt2:/verify" notification \
  --notification.verify=baseline --notification.verify.baseline-file=/verify/baseline.json 2>&1)
rc=$?
grep -E '^(V-N|notification\.verify)' <<< "$B"
[ "$rc" = 0 ] && [ -s "$D/verify-nt2/baseline.json" ] || stop "référence notification en échec (code $rc)"
for v in V-N1.type_inconnu V-N2.carte_sans_tableau V-N2.carte_autre_tableau V-N3.hachage_faux \
  V-N4.endpoint_hors_liste V-N4.cles_hors_motif V-N6.en_attente_en_retard V-N6.echecs; do
  grep -qx "$v=0" <<< "$B" || stop "invariant non nul : $v"
done

echo "== 8. Bascule T2"
sonde_start nt2 /api/push /api/notifications /api/boards /api/me /api/health
COMMUTE=0
# Le retour ne doit pas être interrompu : signaux ignorés, commandes hors du groupe du terminal, sortie
# relue dans une variable (le terminal peut être fermé).
revenir() {
  trap '' INT TERM HUP PIPE
  echo "== RETOUR ARRIERE"
  sonde_stop
  r=$(hors docker compose exec -T web taskora-upstream set NOTIFICATION_T2_UPSTREAM=api:80 2>&1)
  echo "$r"
  if ! a=$(hors docker compose exec -T web taskora-upstream show 2> /dev/null) || [ -z "$a" ]; then
    echo "RETOUR NON CONFIRME (amont illisible). Lancer à la main : $RETOUR_CMD"
  elif grep -x 'NOTIFICATION_T2_UPSTREAM=api:80' <<< "$a"; then echo "T2 de nouveau servie par Symfony."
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
echo "$T0" > "$D/nt2-T0.txt"
echo "T0=$T0"
COMMUTE=1
docker compose exec -T web taskora-upstream set NOTIFICATION_T2_UPSTREAM=notification:8080
rc=$?
sleep 60
sonde_stop

echo "== 9. Contrôles à chaud"
ko=0
bad() { echo "ROUGE : $*"; ko=1; }
[ "$rc" = 0 ] || bad "commande de bascule, code $rc"
if amonts > "$D/nt2-amonts-apres.txt"; then
  sed 's#^NOTIFICATION_T2_UPSTREAM=notification:8080$#NOTIFICATION_T2_UPSTREAM=api:80#' "$D/nt2-amonts-apres.txt" | diff "$D/nt2-amonts-avant.txt" - || bad "un autre amont a changé"
else bad "amonts illisibles"; fi
if ids > "$D/nt2-ids-apres.txt"; then diff "$D/nt2-ids-avant.txt" "$D/nt2-ids-apres.txt" || bad "un conteneur a changé"
else bad "identifiants des conteneurs illisibles"; fi
c=$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$BASE/api/push")
echo "sans jeton : $c"
[ "$c" = 401 ] || bad "401 attendu sans jeton"
P=$(sonde_bilan nt2)
echo "$P"
echo "$P" | awk '{split($2,t,"=");split($3,a,"=");split($4,b,"="); if (t[2]+0==0||a[2]>5||b[2]>0) x=1} END{if (NR==0) x=1; exit x}' || bad "sondes"
[ "$ko" = 0 ] || export IMPORT_ATTENTE_S=0 # rouge acquis : le retour arrière n\'attend pas la fin d\'un import
bash "$OPS/check-notification-t2.sh" chaud "$T0" || bad "contrôle à chaud"
[ "$ko" = 0 ] || exit 1 # le retour arrière est fait par le trap
COMMUTE=0

echo
echo "T2 BASCULEE, contrôles à chaud verts. T0=$T0."
echo "1. Aligner .env (vous seul) : NOTIFICATION_T2_UPSTREAM=notification:8080"
echo "2. Faire l'essai réel dans l'application (plan §5) : activer, envoyer un test, désactiver, retirer un appareil."
echo "   Notez au compte rendu que vous avez vu la bannière de test : aucun journal ne le montre."
echo "3. Puis le contrôle complet : bash $OPS/check-notification-t2.sh essai"
echo "Sans essai puis contrôle CONFORME, la tranche n'est pas conforme."
echo "Tant que T2 est basculée, ne pas revenir en arrière sur T1 sans revenir d'abord sur T2."
echo "Retour arrière : $RETOUR_CMD"
echo "Après un retour arrière, remettre NOTIFICATION_T2_UPSTREAM=api:80 dans le .env (vous seul)."
