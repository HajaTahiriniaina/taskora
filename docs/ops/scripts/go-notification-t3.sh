#!/bin/bash
# Bascule de T3 de notification (création interne et envoi push), une seule clé : NOTIFICATION_T3_UPSTREAM.
# Plan : docs/ops/plan-deploiement-notification-T3.md. Suppose le déploiement commun (DC) et T2 faits : ce
# script ne construit rien, ne recrée aucun conteneur et ne pose aucune variable.
# A lancer par l'utilisateur, dans un terminal (la porte T2 peut demander « OUI ») : bash go-notification-t3.sh
# DRY=1 : portes seulement (aucune écriture), sans sauvegarde, référence ni commutation.
# S'arrête avant toute commutation si une porte est rouge. Après la commutation, un contrôle rouge (ou une
# interruption du script) remet T3 sur api:80. L'outbox de board rejoue un message en attente (PENDING) avec
# le même eventId, que Symfony et notification-service notent dans la même table de reçus : rien n'est créé
# deux fois. Exception : un appel refusé en 400, 401 ou 409 laisse le message FAILED, que le retour ne rejoue
# pas (procédure de rejeu : plan §5).
# SANS_REPETITION=1 : dispense explicite de la répétition de T3.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
BOARD_D=$HOME/taskora-backups/bascule-board-2026-12
export D="${D_NOTIF:-$HOME/taskora-backups/bascule-notification}"
stop() { echo "ARRET : $* (rien n'a été commuté)"; exit 1; }
# shellcheck source=session.sh
. "$OPS/session.sh" || stop "session.sh"
# Fonctions de T2 reprises telles quelles (confirme, empreinte, vapid_identique, sortie réseau).
# shellcheck source=commun-notification-t2.sh
. "$OPS/commun-notification-t2.sh" || stop "commun-notification-t2.sh"
# Seule ligne d'erreur admise, dans le journal d'api uniquement : une sonde {} refusée en 400 par
# InternalNotificationController écrit « Uncaught PHP Exception ».
SONDE_API='Uncaught PHP Exception [^ ]*BadRequestHttpException: \\"Le champ \\"eventId\\" est obligatoire\.\\" at InternalNotificationController\.php line '
RETOUR_CMD="cd $CHECKOUT && docker compose exec -T web taskora-upstream set NOTIFICATION_T3_UPSTREAM=api:80"
ADRESSE=http://web:8088

# Instant de fin du déploiement commun : $D/dc-fin.txt s'il existe, sinon le dernier démarrage de web, api,
# board ou notification plus 90 s. Les 502 des recréations sont attendus, la porte juge la suite.
apres_dc() {
  local x s l=""
  x=$(cat "$D/dc-fin.txt" 2> /dev/null) && [ -n "$x" ] && { echo "$x"; return; }
  for s in web api board notification; do
    x=$(docker inspect "$PROJET-$s-1" --format '{{.State.StartedAt}}') || return 1
    if [[ "${x:0:19}" > "$l" ]]; then l=${x:0:19}; fi
  done
  perl -MPOSIX=strftime -MTime::Local=timegm -e '@t = $ARGV[0] =~ /^(\d+)-(\d+)-(\d+)T(\d+):(\d+):(\d+)/ or die; print strftime("%Y-%m-%dT%H:%M:%SZ", gmtime(timegm($t[5], $t[4], $t[3], $t[2], $t[1] - 1, $t[0]) + 90)), "\n"' "$l"
}
# Fenêtre jugée : au plus une heure, jamais avant la fin du déploiement commun.
depuis_porte() {
  local h x
  h=$(date -u -v-1H +%Y-%m-%dT%H:%M:%SZ)
  x=$(apres_dc) || x=""
  if [[ "$x" > "$h" ]]; then h=$x; fi
  echo "$h"
}
# 0 × 5xx dans le journal de web et 0 ERROR (notification, board, identity ; Uncaught ou CRITICAL pour api,
# hors sondes) sur la fenêtre de depuis_porte.
heure_propre() {
  local d w q x s l occ e=""
  d=$(depuis_porte)
  # Sans navigateur ouvert, le journal de web peut être vide sur la fenêtre : une requête de santé l'alimente.
  curl -s -m 5 -o /dev/null "$BASE/api/health" || stop "santé publique injoignable"
  sleep 2
  import_attendre "$d"
  w=$(docker logs --since "$d" "$PROJET-web-1" 2>&1) || stop "journal de web illisible (docker logs)"
  q=$(grep -cE '" [0-9]{3} ' <<< "$w")
  [ "$q" -ge 1 ] || stop "aucune requête dans le journal de web depuis $d : rien n'est contrôlé"
  occ=$(import_occupe <<< "$w") || stop "journal de web illisible (503 d'import)"
  x=$(($(grep -cE '" 5[0-9]{2} ' <<< "$w") - occ))
  for s in notification board identity api; do
    l=$(docker logs --since "$d" "$PROJET-$s-1" 2>&1) || stop "journal de $s illisible (docker logs)"
    if [ "$s" = api ]; then
      l=$(sans_4xx <<< "$l") || stop "journal d'api illisible"
      l=$(grep -vE "$SONDE_API" <<< "$l"); e="$e $s $(grep -cE 'Uncaught|CRITICAL' <<< "$l")"
    else e="$e $s $(grep -c ' ERROR ' <<< "$l")"; fi
  done
  echo "depuis $d : $q requêtes web, 5xx : $x ; ERROR :$e"
  echo "503 « import en cours » (à part) : $occ"
  ! import_bloque <<< "$w" || stop "$IMPORT_BLOQUE_DIT (depuis $d) : transmettre cette sortie"
  [ "$x" = 0 ] || stop "$x réponses 5xx depuis $d : transmettre cette sortie"
  [ "$e" = " notification 0 board 0 identity 0 api 0" ] || stop "lignes d'erreur depuis $d ($e ) : transmettre cette sortie"
}
# sonde URL_DE_BASE : POST {} depuis api avec le secret du conteneur. Refusé avant toute écriture (400 attendu).
sonde_interne() {
  # Le secret passe par l'entrée standard de curl (-H @-), jamais en argument.
  docker compose exec -T api sh -c 'printf "X-Internal-Secret: %s\n" "$INTERNAL_SECRET_BOARD_TO_NOTIFICATION" | curl -s -m 10 -w " %{http_code}" -H "Content-Type: application/json" -H @- -d "{}" "$1/internal/notifications"' sh "$1"
}
# journal_interne DEPUIS PORT STATUT : appels de l'écoute 8088 servis par l'amont de ce port avec ce statut.
journal_interne() {
  local w
  w=$(docker logs --since "$1" "$PROJET-web-1" 2>&1) || { echo illisible; return; }
  grep -cE "\"POST /internal/notifications HTTP/1\.1\" $3 [0-9]+ upstream=[0-9.]+:$2/$3" <<< "$w"
}
essai_t2() {
  local t w a b c e avant
  t=$(cat "$D/nt2-T0.txt" 2> /dev/null) && [ -n "$t" ] || stop "aucune bascule de T2 enregistrée dans $D (nt2-T0.txt)"
  w=$(docker logs --since "$t" "$PROJET-web-1" 2>&1) || stop "journal de web illisible (docker logs)"
  a=$(grep -cE '"POST /api/push/subscriptions HTTP/[^"]*" 201 ' <<< "$w")
  b=$(grep -cE '"POST /api/push/test HTTP/[^"]*" 200 ' <<< "$w")
  c=$(grep -cE '"DELETE /api/push/subscriptions HTTP/[^"]*" 204 ' <<< "$w")
  e=$(grep -cE '"DELETE /api/push/devices/[0-9]+ HTTP/[^"]*" 204 ' <<< "$w")
  echo "essai de T2 (réussites depuis $t) : activer $a ; test $b ; désactiver $c ; retirer un appareil $e"
  [ "$a" -ge 1 ] && [ "$b" -ge 1 ] && [ "$c" -ge 1 ] && [ "$e" -ge 1 ] && return 0
  avant=$(docker logs --until "$t" "$PROJET-web-1" 2>&1) || stop "journal de web illisible (docker logs)"
  [ -z "$avant" ] || stop "essai de T2 non constaté depuis sa bascule (plan T2 §5)"
  # Cas normal après le déploiement commun, qui recrée web.
  confirme "Le journal de web ne remonte plus jusqu'à la bascule de T2 (web recréé). Avez-vous vu vous-même « CONTROLE essai : CONFORME » pour T2 ?" \
    "essai de T2 non confirmé"
}

echo "== 1. Pré-contrôle (services, redémarrages, disque)"
SHOW=1 bash "$OPS/precontrole.sh" || stop "pré-contrôle rouge"

echo "== 2. Amonts attendus"
A=$(amonts) && [ -n "$A" ] || stop "amonts illisibles"
for k in IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 \
  BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board \
  NOTIFICATION_T1_UPSTREAM=notification:8080 NOTIFICATION_T2_UPSTREAM=notification:8080 NOTIFICATION_T3_UPSTREAM=api:80; do
  grep -qx "$k" <<< "$A" || stop "amont attendu absent : $k"
done
echo "amonts conformes"

echo "== 3. T2 basculée et essayée ; répétition de T3"
r=$(curl -s -m 5 "$BASE/api/push/sonde/amont") || stop "T2 : répondant illisible"
grep -q 'Ressource introuvable\.' <<< "$r" || stop "T2 n'est pas servie par notification"
essai_t2
if grep -qx 'REPETITION_T3=REUSSIE' "$OPS"/../../reviews/*repetition-notification-t3*.md 2> /dev/null; then echo "répétition T3 : réussie (compte rendu)"
elif [ "${SANS_REPETITION:-0}" = 1 ]; then echo "répétition T3 : DISPENSEE (SANS_REPETITION=1)"
else stop "aucun compte rendu de répétition de T3 réussie (dispense explicite : SANS_REPETITION=1)"; fi

echo "== 4. Déploiement commun en place"
g=$(dbq "select group_concat(PRIVILEGE_TYPE order by PRIVILEGE_TYPE) from information_schema.TABLE_PRIVILEGES where GRANTEE=\"'notification'@'%'\" and TABLE_NAME='internal_event_receipt'")
[ "$g" = "INSERT,SELECT" ] || stop "droits du compte notification sur internal_event_receipt : « $g », attendu INSERT,SELECT"
g=$(dbq "select group_concat(PRIVILEGE_TYPE order by PRIVILEGE_TYPE) from information_schema.TABLE_PRIVILEGES where GRANTEE=\"'notification'@'%'\" and TABLE_NAME='notification'")
[ "$g" = "DELETE,INSERT,SELECT" ] || stop "droits du compte notification sur notification : « $g », attendu DELETE,INSERT,SELECT"
es=$(empreinte api INTERNAL_SECRET_BOARD_TO_NOTIFICATION) || stop "environnement d'api illisible"
[ "$es" != "$VIDE" ] || stop "api n'a pas INTERNAL_SECRET_BOARD_TO_NOTIFICATION (déploiement commun incomplet)"
ex=$(printf %s change_me_board_to_notification | openssl dgst -sha256 | awk '{print $NF}')
[ "$es" != "$ex" ] || stop "INTERNAL_SECRET_BOARD_TO_NOTIFICATION est la valeur d'exemple : la remplacer (plan, « Besoins du déploiement commun »)"
for s in board notification; do
  e=$(empreinte "$s" INTERNAL_SECRET_BOARD_TO_NOTIFICATION) || stop "environnement de $s illisible"
  [ "$e" = "$es" ] || stop "INTERNAL_SECRET_BOARD_TO_NOTIFICATION diffère entre api et $s : $s à recréer"
done
echo "secret board -> notification : présent et identique dans api, board et notification"
u=$(docker compose exec -T board printenv NOTIFICATION_INTERNAL_URL) || u=""
[ "$u" = "$ADRESSE" ] || stop "board n'a pas NOTIFICATION_INTERNAL_URL=$ADRESSE : il appellerait Symfony directement, la bascule n'aurait aucun effet"
relais=$(docker compose exec -T notification printenv NOTIFICATION_PUSH_RELAY_ENABLED) || relais=""
[ "$relais" != false ] || stop "relais des bannières coupé (NOTIFICATION_PUSH_RELAY_ENABLED=false)"
for base in http://api:80 http://notification:8080 "$ADRESSE"; do
  r=$(sonde_interne "$base") || stop "sonde $base impossible"
  case "$r" in *eventId*obligatoire*" 400") echo "sonde $base : 400" ;;
    *) stop "sonde $base : statut ${r##* } au lieu de 400 (401 : secret ; 404 : image ou emplacement 8088)" ;; esac
done

echo "== 5. Sortie réseau et clés VAPID"
sortie_attachee || stop "réseau de sortie non attaché à notification (COMPOSE_FILE, plan T2 §6)"
sortie_ouverte || stop "aucune sortie vers fcm.googleapis.com:443"
pub=$(empreinte notification VAPID_PUBLIC_KEY) || stop "environnement de notification illisible"
suj=$(empreinte notification VAPID_SUBJECT) || stop "environnement de notification illisible"
vapid_identique "$pub" "$suj"

echo "== 6. board appelle déjà l'adresse fixe ; état des tranches précédentes"
DEPUIS=$(depuis_porte)
echo "depuis $DEPUIS"
n=$(journal_interne "$DEPUIS" 80 200)
echo "appels de board servis par Symfony via web:8088 : $n"
[[ "$n" =~ ^[0-9]+$ ]] && [ "$n" -ge 1 ] || stop "aucun appel de board par $ADRESSE depuis $DEPUIS : faire une action de recette (commenter une carte assignée à un autre compte), vérifier qu'il est notifié, puis relancer"
p=$(dbq 'select concat((select count(*) from board.outbox_message where status="PENDING" and timestampdiff(second,available_at,utc_timestamp())>60),"/",(select count(*) from board.outbox_message where status="FAILED"))')
[ "$p" = "0/0" ] || stop "outbox de board (en retard/en échec) : $p, attendu 0/0"
heure_propre
# check-t2 retranche des 5xx les 503 « un autre import est en cours » : il doit en rester zéro. Ils sont comptés
# avant et après son relevé (un 503 arrivé entre les deux lectures rend la porte rouge).
occupes_web() {
  local l
  l=$(docker logs --since "$DEPUIS" "$PROJET-web-1" 2>&1) || { echo illisible; return; }
  import_occupe <<< "$l"
}
o1=$(occupes_web)
R=$(D="$BOARD_D" bash "$OPS/check-t2.sh" t5 "$DEPUIS")
echo "$R"
o2=$(occupes_web)
[ "$o1" = "$o2" ] && [ "$o1" != illisible ] || stop "journal de web illisible, ou en mouvement : relancer"
porte() { grep -qE -- "$1" <<< "$R" || stop "état non conforme depuis $DEPUIS : $2 (relevé ci-dessus) : transmettre cette sortie"; }
porte '^5xx hors EN1 des notifications: 0$' "réponses 5xx, ou journal de web illisible"
porte '^ERROR: board 0 identity 0 notification 0 api ' "lignes ERROR dans board, identity ou notification, ou journal illisible"
porte '^FAILED total=0$' "envois en échec (outbox FAILED), ou base illisible"
porte '^verify=check exit=0$' "vérification des données de board (verify=check) en échec"
porte 'verify.regressed=0' "compteurs de vérification de board en hausse, ou résultat absent"
[ "${DRY:-0}" = 1 ] && { echo "DRY : portes vertes, arrêt avant sauvegarde"; exit 0; }

echo "== 7. Sauvegarde, relevés, référence"
S=$(dump "avant-nt3-$(date -u +%Y%m%d-%H%M%S)")
echo "$S"
case "$S" in *'Dump completed=1') ;; *) stop "sauvegarde incomplète" ;; esac
ids > "$D/nt3-ids-avant.txt" || stop "identifiants des conteneurs illisibles"
amonts > "$D/nt3-amonts-avant.txt" || stop "amonts illisibles"
outbox
mkdir -p "$D/verify-nt3" && chmod 700 "$D" || stop "dossier de la référence"
chmod 777 "$D/verify-nt3" # conteneur en uid 10004 ; parent en 0700
rm -f "$D/verify-nt3/baseline.json"
B=$(docker compose --profile notification run --rm --no-deps -T -v "$D/verify-nt3:/verify" notification \
  --notification.verify=baseline --notification.verify.baseline-file=/verify/baseline.json 2>&1)
rc=$?
grep -E '^(V-N|notification\.verify)' <<< "$B"
[ "$rc" = 0 ] && [ -s "$D/verify-nt3/baseline.json" ] || stop "référence notification en échec (code $rc)"
for v in V-N1.type_inconnu V-N2.carte_sans_tableau V-N2.carte_autre_tableau V-N3.hachage_faux \
  V-N4.endpoint_hors_liste V-N4.cles_hors_motif V-N6.en_attente_en_retard V-N6.echecs; do
  grep -qx "$v=0" <<< "$B" || stop "invariant non nul : $v"
done

echo "== 8. Bascule T3"
sonde_start nt3 /api/boards /api/notifications /api/me /api/health
COMMUTE=0
# Le retour ne doit pas être interrompu : signaux ignorés, commandes hors du groupe du terminal, sortie
# relue dans une variable (le terminal peut être fermé). Aucun conteneur n'est recréé : le relais de
# notification continue de vider sa file.
revenir() {
  trap '' INT TERM HUP PIPE
  echo "== RETOUR ARRIERE"
  sonde_stop
  r=$(hors docker compose exec -T web taskora-upstream set NOTIFICATION_T3_UPSTREAM=api:80 2>&1)
  echo "$r"
  if ! a=$(hors docker compose exec -T web taskora-upstream show 2> /dev/null) || [ -z "$a" ]; then
    echo "RETOUR NON CONFIRME (amont illisible). Lancer à la main : $RETOUR_CMD"
  elif grep -x 'NOTIFICATION_T3_UPSTREAM=api:80' <<< "$a"; then
    echo "T3 de nouveau servie par Symfony. Les messages en attente (PENDING) dans l'outbox de board partiront seuls (5 min au plus)."
    echo "Un message FAILED (appel refusé en 400, 401 ou 409) n'est pas rejoué par le retour : corriger la cause, puis le rejouer (plan §5)."
    q=$(hors docker compose exec -T database sh -c 'exec mariadb -uroot -p"$MARIADB_ROOT_PASSWORD" -N -e "$0"' \
      'select concat("outbox board PENDING=",sum(status="PENDING")," FAILED=",sum(status="FAILED")) from board.outbox_message' 2> /dev/null) && echo "$q"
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
echo "$T0" > "$D/nt3-T0.txt"
echo "T0=$T0"
COMMUTE=1
docker compose exec -T web taskora-upstream set NOTIFICATION_T3_UPSTREAM=notification:8080
rc=$?
sleep 60
sonde_stop

echo "== 9. Contrôles à chaud"
ko=0
bad() { echo "ROUGE : $*"; ko=1; }
[ "$rc" = 0 ] || bad "commande de bascule, code $rc"
if amonts > "$D/nt3-amonts-apres.txt"; then
  sed 's#^NOTIFICATION_T3_UPSTREAM=notification:8080$#NOTIFICATION_T3_UPSTREAM=api:80#' "$D/nt3-amonts-apres.txt" | diff "$D/nt3-amonts-avant.txt" - || bad "un autre amont a changé"
else bad "amonts illisibles"; fi
if ids > "$D/nt3-ids-apres.txt"; then diff "$D/nt3-ids-avant.txt" "$D/nt3-ids-apres.txt" || bad "un conteneur a changé"
else bad "identifiants des conteneurs illisibles"; fi
# Sonde sans écriture par l'adresse fixe : elle doit être servie par notification (port 8080 au journal).
r=$(sonde_interne "$ADRESSE") || r=""
case "$r" in *eventId*obligatoire*" 400") echo "sonde $ADRESSE : 400" ;; *) bad "sonde $ADRESSE : statut ${r##* }" ;; esac
sleep 2
n=$(journal_interne "$T0" 8080 400)
[[ "$n" =~ ^[0-9]+$ ]] && [ "$n" -ge 1 ] || bad "la sonde n'a pas été servie par notification-service"
P=$(sonde_bilan nt3)
echo "$P"
echo "$P" | awk '{split($2,t,"=");split($3,a,"=");split($4,b,"="); if (t[2]+0==0||a[2]>5||b[2]>0) x=1} END{if (NR==0) x=1; exit x}' || bad "sondes"
[ "$ko" = 0 ] || export IMPORT_ATTENTE_S=0 # rouge acquis : le retour arrière n\'attend pas la fin d\'un import
bash "$OPS/check-notification-t3.sh" chaud "$T0" || bad "contrôle à chaud"
[ "$ko" = 0 ] || exit 1 # le retour arrière est fait par le trap
COMMUTE=0

echo
echo "T3 BASCULEE, contrôles à chaud verts. T0=$T0."
echo "1. Aligner .env (vous seul) : NOTIFICATION_T3_UPSTREAM=notification:8080"
echo "2. Essai, avec deux comptes A et B (B a activé les notifications de son navigateur), sur un tableau de recette :"
echo "   A assigne B à une carte où il ne l'est pas encore, commente cette carte, puis la déplace dans une autre liste."
echo "   B voit les trois notifications et reçoit les bannières."
echo "3. Puis le contrôle complet : bash $OPS/check-notification-t3.sh essai"
echo "Sans essai puis contrôle CONFORME, la tranche n'est pas conforme."
echo "Tant que T3 est basculée : ne pas revenir sur T2 ou T1 sans revenir d'abord sur T3 ; ne remettre aucune image"
echo "d'api ou de web antérieure au déploiement commun ; ne pas retirer NOTIFICATION_INTERNAL_URL."
echo "Retour arrière : $RETOUR_CMD"
echo "Après un retour arrière, remettre NOTIFICATION_T3_UPSTREAM=api:80 dans le .env (vous seul)."
