#!/bin/bash
# Bascule de la gateway (phase 7, G1) : tout /api/ passe par elle. Une seule clé : API_GATEWAY_UPSTREAM.
# Plan : docs/ops/plan-deploiement-gateway.md. Après le déploiement commun, notification T3, attachment T1 à
# T4 et import T1. A lancer par l'utilisateur, dans un terminal : bash go-gateway.sh
# COMMIT_ATTENDU=<40 hexa> (obligatoire) : commit du checkout de production, sources propres ; l'image de la
# gateway est étiquetée avec lui (SOURCE_REVISION) et l'étiquette est relue sur le conteneur.
# DRY=1     : portes seulement (lecture), sans construction, sauvegarde ni commutation.
# PREPARE=1 : portes, puis construction et démarrage de la gateway NON ROUTEE, sans commutation.
# Toute la sortie est aussi gardée dans $D/go-<date>.log.
# S'arrête avant toute commutation si une porte est rouge. Après la commutation, une gateway muette, un
# contrôle rouge ou une interruption du script (même un double Ctrl-C) remet API_GATEWAY_UPSTREAM=legacy.
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
export D="${D_GATEWAY:-$HOME/taskora-backups/bascule-gateway}"
stop() { echo "ARRET : $* (rien n'a été commuté)"; exit 1; }
# shellcheck source=session.sh
. "$OPS/session.sh" || stop "session.sh"
# shellcheck source=commun-gateway.sh
. "$OPS/commun-gateway.sh" || stop "commun-gateway.sh"
mkdir -p "$D" && chmod 700 "$D" || stop "dossier de travail"

# Journal sur disque. tee ignore les signaux et le tube fermé : la sortie du go, retour compris, y reste même
# si le terminal ou le tube de l'appelant disparaît.
JOURNAL="$D/go-$(date -u +%Y%m%d-%H%M%S)-$$.log"
TUBE="$D/.tube-$$"
(umask 077; : > "$JOURNAL") && mkfifo -m 600 "$TUBE" || stop "journal du go"
(
  trap '' INT TERM HUP QUIT PIPE
  exec tee -a "$JOURNAL" < "$TUBE"
) &
TEE=$!
exec 3>&1 4>&2 > "$TUBE" 2>&1
rm -f "$TUBE"
COMMUTE=0
SONDES=""
# Le retour ne doit pas être interrompu : signaux ignorés ici et dans retour-gateway.sh.
sortie() {
  local rc=$?
  trap - EXIT
  trap '' INT TERM HUP PIPE
  [ -z "$SONDES" ] || sonde_stop
  [ "$COMMUTE" = 0 ] || bash "$OPS/retour-gateway.sh"
  exec 1>&3 2>&4 3>&- 4>&-
  wait "$TEE" 2> /dev/null
  exit "$rc"
}
trap sortie EXIT
echo "journal de ce go : $JOURNAL"

echo "== 1. Pré-contrôle (services, redémarrages, disque)"
SHOW=1 bash "$OPS/precontrole.sh" || stop "pré-contrôle rouge"

echo "== 2. Amonts attendus (toutes les tranches basculées)"
A=$(amonts) && [ -n "$A" ] || stop "amonts illisibles"
grep -q '^API_GATEWAY_UPSTREAM=' <<< "$A" || stop "image de web sans la clé API_GATEWAY_UPSTREAM (antérieure à la gateway G1)"
for k in IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 \
  BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board \
  NOTIFICATION_T1_UPSTREAM=notification:8080 NOTIFICATION_T2_UPSTREAM=notification:8080 \
  NOTIFICATION_T3_UPSTREAM=notification:8080 ATTACHMENT_T1_UPSTREAM=attachment:8080 \
  ATTACHMENT_T2_UPSTREAM=attachment:8080 ATTACHMENT_T3_UPSTREAM=attachment:8080 \
  ATTACHMENT_T4_UPSTREAM=attachment:8080 IMPORT_T1_UPSTREAM=import:8080 \
  API_GATEWAY_UPSTREAM=legacy GATEWAY_LOGIN_LIMIT=off; do
  grep -qx "$k" <<< "$A" || stop "amont attendu absent : $k"
done
grep '^IMPORT_T2_UPSTREAM=' <<< "$A" || stop "amont d'import T2 illisible"
echo "amonts conformes"
conformite_tranches "$A" || stop "preuve de conformité manquante (plan §1)"

echo "== 3. Image attendue, redémarrage de la gateway et répétition"
sources_attendues
command -v jq > /dev/null || stop "outil absent : jq"
# COMPOSE_PROFILES n'est pas touchée : la gateway est démarrée par son profil, et c'est sa politique de
# redémarrage qui la fait revenir avec Docker. La configuration résolue contient des secrets : jamais affichée.
r=$(docker compose --profile gateway config --format json 2> /dev/null | jq -r '.services.gateway.restart') || stop "configuration compose illisible"
[ "$r" = unless-stopped ] || stop "la gateway n'a pas de redémarrage automatique (restart: $r, attendu unless-stopped)"
echo "gateway : redémarrage automatique avec Docker (unless-stopped)"
repetition
m=$(docker info --format '{{.MemTotal}}' 2> /dev/null) || m=""
case "$m" in '' | *[!0-9]*) stop "mémoire allouée à Docker illisible" ;; esac
echo "mémoire allouée à Docker : $((m / 1048576)) Mio (la gateway en ajoute 512 au plus)"

echo "== 4. Etat présent (services, journaux de la dernière heure, envois)"
etat_conteneurs web api board identity database converter notification attachment import || stop "un service n'est pas en marche, sain et sans redémarrage"
DEPUIS=$(depuis_porte_gw)
# Sans navigateur ouvert, le journal de web peut être vide sur la fenêtre : une requête de santé l'alimente.
curl -s -m 5 -o /dev/null "$BASE/api/health" || stop "santé publique injoignable"
sleep 2
w=$(docker logs --since "$DEPUIS" "$PROJET-web-1" 2>&1) || stop "journal de web illisible (docker logs)"
x=$(($(grep -cE '" 5[0-9]{2} ' <<< "$w") - $(grep -cE '"POST /api/import/trello HTTP/[^"]*" 503 ' <<< "$w")))
[ "$x" = 0 ] || stop "$x réponses 5xx depuis $DEPUIS"
for s in notification board identity attachment import api; do
  l=$(docker logs --since "$DEPUIS" "$PROJET-$s-1" 2>&1) || stop "journal de $s illisible (docker logs)"
  if [ "$s" = api ]; then
    l=$(sans_4xx <<< "$l") || stop "journal d'api illisible"
    n=$(grep -cE 'Uncaught|CRITICAL' <<< "$l")
  else n=$(grep -cE ' ERROR |java\.lang\.OutOfMemoryError' <<< "$l"); fi
  [ "$n" = 0 ] || stop "$n lignes d'erreur dans $s depuis $DEPUIS"
done
f=$(dbq 'select (select count(*) from board.outbox_message where status="FAILED")+(select count(*) from identity.outbox_message where status="FAILED")+(select count(*) from notification.push_delivery where status="FAILED")')
[ "$f" = 0 ] || stop "envois en échec ($f), ou base illisible"
echo "depuis $DEPUIS : 0 réponse 5xx, 0 ERROR, 0 envoi en échec"
[ "${DRY:-0}" = 1 ] && { echo "DRY : portes vertes, arrêt avant construction"; exit 0; }

echo "== 5. Gateway construite et démarrée, NON routée"
SOURCE_REVISION="$COMMIT_ATTENDU" docker compose --profile gateway build gateway || stop "construction de la gateway"
# Recréée pour qu'elle relise le fichier d'amonts et écrive ses amonts effectifs ; elle ne sert rien encore.
docker compose --profile gateway up -d --no-deps --no-build --force-recreate gateway || stop "démarrage de la gateway"
fin=$((SECONDS + 180))
until [ "$(docker inspect "$PROJET-gateway-1" --format '{{.State.Health.Status}}' 2> /dev/null)" = healthy ]; do
  [ "$SECONDS" -lt "$fin" ] || stop "gateway pas « healthy » après 3 min (docker compose logs gateway)"
  sleep 2
done
rev=$(revision_gw) || stop "étiquette de la gateway en service illisible"
[ "$rev" = "$COMMIT_ATTENDU" ] || stop "révision de la gateway en service : $rev, attendu $COMMIT_ATTENDU"
r=$(docker inspect "$PROJET-gateway-1" --format '{{.HostConfig.RestartPolicy.Name}}') || stop "gateway illisible"
[ "$r" = unless-stopped ] || stop "la gateway en service n'a pas de redémarrage automatique (restart: $r)"
echo "$rev" > "$D/gw-commit.txt" || stop "commit non enregistré"
echo "image en service : révision $rev"
sonde_gateway || stop "la gateway ne répond pas depuis web"
G=$(docker logs "$PROJET-gateway-1" 2>&1) || stop "journal de la gateway illisible"
ligne=$(grep 'Amonts effectifs : ' <<< "$G" | tail -1)
[ -n "$ligne" ] || stop "la gateway n'a pas écrit ses amonts effectifs"
A=$(amonts) && [ -n "$A" ] || stop "amonts illisibles"
n=0
for k in $(sed 's/^.*Amonts effectifs : //' <<< "$ligne" | tr ',' ' '); do
  grep -qx "$k" <<< "$A" || stop "la gateway ne lit pas les mêmes amonts que web : $k"
  n=$((n + 1))
done
[ "$n" = 15 ] || stop "amonts effectifs de la gateway : $n familles au lieu de 15"
echo "gateway saine ; ses 15 amonts sont ceux de web"
[ "${PREPARE:-0}" = 1 ] && { echo "PREPARE : gateway démarrée et non routée, arrêt avant sauvegarde"; exit 0; }

echo "== 6. Sauvegarde, relevés, références"
S=$(dump "avant-gw-$(date -u +%Y%m%d-%H%M%S)")
echo "$S"
case "$S" in *'Dump completed=1') ;; *) stop "sauvegarde incomplète" ;; esac
ids_gw > "$D/gw-ids-avant.txt" || stop "identifiants des conteneurs illisibles"
amonts > "$D/gw-amonts-avant.txt" || stop "amonts illisibles"
releve_401 > "$D/gw-401-avant.txt" || stop "réponses anonymes illisibles"
grep -qE ' (000|5[0-9]{2}) ' "$D/gw-401-avant.txt" && stop "réponses anonymes en erreur avant la bascule (voir $D/gw-401-avant.txt)"
outbox
for s in $VERIFS; do
  rm -f "$D/verify-gw-$s/baseline.json"
  verif baseline "$s" "$D/verify-gw-$s" "$D/verify-baseline-gw-$s.log"
  rc=$?
  [ "$rc" = 0 ] && [ -s "$D/verify-gw-$s/baseline.json" ] || stop "référence verify de $s en échec (code $rc, $D/verify-baseline-gw-$s.log)"
  invariants_nuls "$s" "$D/verify-baseline-gw-$s.log" || stop "invariant non nul : $s $INVARIANT"
  echo "référence verify de $s prise, invariants attendus à zéro"
done

echo "== 7. Bascule : API_GATEWAY_UPSTREAM=gateway:8080"
# shellcheck disable=SC2086 # liste de routes à découper
sonde_start gw $ROUTES_SONDE
# Tube fermé (sortie vers « head », terminal disparu) : ne tue pas le script entre commutation et contrôles.
trap '' PIPE
trap 'trap "" INT TERM HUP; exit 130' INT TERM HUP
sleep 5
T0=$(date -u +%Y-%m-%dT%H:%M:%SZ)
echo "$T0" > "$D/gw-T0.txt"
echo "T0=$T0"
COMMUTE=1
docker compose exec -T web taskora-upstream set API_GATEWAY_UPSTREAM=gateway:8080 || { echo "ROUGE : commande de bascule en échec"; exit 1; }
fin=$((SECONDS + ${FENETRE:-60}))
muette=0
while [ "$SECONDS" -lt "$fin" ]; do
  if sonde_gateway; then muette=0
  else
    muette=$((muette + 1))
    echo "sonde courte sans réponse ($muette)"
    [ "$muette" -lt 2 ] || { echo "ROUGE : gateway figée ou arrêtée"; exit 1; }
  fi
  sleep 3
done
sonde_stop

echo "== 8. Contrôles à chaud"
ko=0
bad() { echo "ROUGE : $*"; ko=1; }
if ids_gw > "$D/gw-ids-apres.txt"; then diff "$D/gw-ids-avant.txt" "$D/gw-ids-apres.txt" || bad "un conteneur a changé"
else bad "identifiants des conteneurs illisibles"; fi
P=$(sonde_bilan gw)
echo "$P"
echo "$P" | awk '{split($2,t,"=");split($3,a,"=");split($4,b,"="); if (t[2]+0==0||a[2]>5||b[2]>0) x=1} END{if (NR==0) x=1; exit x}' || bad "sondes"
RETOUR_AUTO=0 bash "$OPS/check-gateway.sh" chaud "$T0" || bad "contrôle à chaud"
[ "$ko" = 0 ] || exit 1 # le retour arrière est fait par le trap
COMMUTE=0

echo
echo "GATEWAY BASCULEE, contrôles à chaud verts. T0=$T0."
echo "1. Aligner .env (vous seul) : API_GATEWAY_UPSTREAM=gateway:8080"
echo "2. Faire l'essai écran par écran (plan §4)."
echo "3. Puis le contrôle complet : bash $OPS/check-gateway.sh essai (rouge = retour automatique)"
echo "Sans essai puis contrôle CONFORME, la gateway n'est pas conforme."
echo "En cas de doute (écrans qui tournent sans fin) : bash $OPS/check-gateway.sh sonde"
echo "Retour arrière : bash $OPS/retour-gateway.sh"
echo "à défaut : $RETOUR_CMD"
