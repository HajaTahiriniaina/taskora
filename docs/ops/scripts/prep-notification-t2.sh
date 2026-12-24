#!/bin/bash
# Préparation de T2 de notification (plan-deploiement-notification-T2.md §3) : recrée le SEUL service
# « notification » avec les clés VAPID du .env racine et la surcouche de sortie réseau. Aucune clé d'amont
# n'est changée, aucune image construite, aucun droit en base modifié.
# A lancer par l'utilisateur : bash prep-notification-t2.sh   ;  DRY=1 : portes seulement.
# Contrôle rouge ou interruption du script après la recréation = retour à la configuration d'avant (sans
# sortie, et sans clés si le conteneur n'en avait pas). Pendant la recréation (environ 1 min), les routes de
# notification servies par notification-service (T1) répondent 502.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
export D="${D_NOTIF:-$HOME/taskora-backups/bascule-notification}"
stop() { echo "ARRET : $* (aucun conteneur touché)"; exit 1; }
# shellcheck source=session.sh
. "$OPS/session.sh" || stop "session.sh"
# shellcheck source=commun-notification-t2.sh
. "$OPS/commun-notification-t2.sh" || stop "commun-notification-t2.sh"

# Fichiers compose : ceux de l'appel (ou le fichier de base), la surcouche juste après le premier.
BASE_FILES="${COMPOSE_FILE:-docker-compose.yml}"
premier=${BASE_FILES%%:*}
EGRESS_FILES="$premier:docker-compose.notification-egress.yml${BASE_FILES#"$premier"}"
RETOUR_CMD="cd $CHECKOUT && COMPOSE_FILE=$BASE_FILES docker compose --profile notification up -d --no-deps --no-build notification"

echo "== 1. Pré-contrôle"
SHOW=1 bash "$OPS/precontrole.sh" || stop "pré-contrôle rouge"

echo "== 2. Amonts attendus"
A=$(amonts) && [ -n "$A" ] || stop "amonts illisibles"
for k in NOTIFICATION_T1_UPSTREAM=notification:8080 NOTIFICATION_T2_UPSTREAM=api:80 NOTIFICATION_T3_UPSTREAM=api:80; do
  grep -qx "$k" <<< "$A" || stop "amont attendu absent : $k"
done
echo "amonts conformes"

echo "== 3. T1 basculée et conforme"
porte_essai_t1

echo "== 4. Clés VAPID du .env racine (conteneur jetable, sans base ni port)"
[ -f docker-compose.notification-egress.yml ] || stop "surcouche docker-compose.notification-egress.yml absente de $CHECKOUT"
F=$(docker compose --profile notification run --rm --no-deps -T notification --notification.vapid-fingerprint 2>&1) || {
  grep -vE 'Picked up JAVA_TOOL_OPTIONS' <<< "$F" | tail -5
  stop "notification-service refuse la configuration VAPID du .env (paire incohérente ou sujet invalide), ou image sans T2"
}
grep -qx 'vapid.configured=true' <<< "$F" || stop "VAPID non configuré : poser NOTIFICATION_VAPID_PUBLIC_KEY, _PRIVATE_KEY et _SUBJECT dans le .env racine (plan §2)"
pub=$(sed -n 's/^vapid\.publicKey\.sha256=//p' <<< "$F")
[ "${#pub}" = 64 ] || stop "empreinte de clé publique illisible"
suj=$(docker compose --profile notification run --rm --no-deps -T --entrypoint sh notification -c 'printf %s "$VAPID_SUBJECT" | sha256sum' 2> /dev/null) || stop "sujet VAPID illisible"
vapid_identique "$pub" "${suj%% *}"

AV=$(docker inspect "$PROJET-notification-1" --format '{{.Image}}') && [ -n "$AV" ] || stop "image en service illisible"
LAT=$(docker image inspect "$PROJET-notification:latest" --format '{{.Id}}') || stop "image $PROJET-notification:latest illisible"
[ "$AV" = "$LAT" ] || stop "$PROJET-notification:latest n'est pas l'image en service : la recréation changerait l'image"
avant=$(empreinte notification VAPID_PUBLIC_KEY) || stop "environnement de notification illisible"
DR=$(COMPOSE_FILE="$EGRESS_FILES" docker compose --profile notification --dry-run up -d --no-deps --no-build notification 2>&1) || stop "simulation en échec"
N=$(grep -oE "$PROJET-[a-z-]+-[0-9]+" <<< "$DR" | sort -u | tr '\n' ' ')
[ "$N" = "$PROJET-notification-1 " ] || stop "la simulation touche : ${N:-rien}"
[ "${DRY:-0}" = 1 ] && { echo "DRY : portes vertes, arrêt avant recréation"; exit 0; }

ids > "$D/n2t2-ids-avant.txt" || stop "identifiants des conteneurs illisibles"
amonts > "$D/n2t2-amonts-avant.txt" || stop "amonts illisibles"

VERT=0
sain() {
  n=0
  until [ "$(hors docker inspect -f '{{.State.Health.Status}}' "$PROJET-notification-1" 2> /dev/null)" = healthy ]; do
    n=$((n + 2))
    [ $n -gt 240 ] && return 1
    sleep 2
  done
  echo "notification saine après ~${n}s"
}
# Instant à partir duquel les portes rejugent les journaux (nginx relit l'adresse en 10 s).
noter_depuis() {
  sleep 15
  printf 'T0_T1=%s\nDEPUIS=%s\n' "$(cat "$D/n1-T0.txt")" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > "$TRACE_T1"
}
# Retour à la configuration d'avant : signaux ignorés, commandes hors du groupe du terminal. Si la
# notification n'est pas saine ensuite, T1 revient sur Symfony.
revenir() {
  trap '' INT TERM HUP PIPE
  echo "== RETOUR A LA CONFIGURATION D'AVANT"
  if [ "$avant" = "$VIDE" ]; then
    export NOTIFICATION_VAPID_PUBLIC_KEY="" NOTIFICATION_VAPID_PRIVATE_KEY="" NOTIFICATION_VAPID_SUBJECT=""
  fi
  export COMPOSE_FILE="$BASE_FILES"
  r=$(hors docker compose --profile notification up -d --no-deps --no-build --force-recreate notification 2>&1)
  echo "$r"
  if sain && ! sortie_attachee && [ "$(hors docker inspect "$PROJET-notification-1" --format '{{.Image}}')" = "$AV" ]; then
    echo "RETOUR CONFIRME : notification saine, sans sortie réseau. T1 reste servie par notification."
  else
    r=$(hors docker compose exec -T web taskora-upstream set NOTIFICATION_T1_UPSTREAM=api:80 2>&1)
    echo "$r"
    echo "RETOUR NON CONFIRME. T1 : retour sur Symfony demandé (vérifier : taskora-upstream show). Puis : $RETOUR_CMD"
  fi
  noter_depuis
}
sortie() {
  trap '' INT TERM HUP PIPE
  [ "$VERT" = 1 ] || revenir
}
trap sortie EXIT
trap 'trap "" INT TERM HUP; exit 130' INT TERM HUP

echo "== 5. Recréation de notification seul (VAPID et sortie réseau)"
T0=$(date -u +%Y-%m-%dT%H:%M:%SZ)
ko=0
bad() { echo "ROUGE : $*"; ko=1; }
COMPOSE_FILE="$EGRESS_FILES" docker compose --profile notification up -d --no-deps --no-build notification || bad "recréation"
sain || bad "notification non saine en 240 s"
sleep 15

echo "== 6. Contrôles"
if ids > "$D/n2t2-ids-apres.txt"; then
  E=$(diff "$D/n2t2-ids-avant.txt" "$D/n2t2-ids-apres.txt" | grep '^[<>]' | awk '{print $2}' | sort -u | tr '\n' ' ')
  [ "$E" = "notification " ] || bad "conteneurs changés : ${E:-aucun}"
else bad "identifiants des conteneurs illisibles"; fi
[ "$(docker inspect "$PROJET-notification-1" --format '{{.Image}}')" = "$AV" ] || bad "l'image a changé"
if amonts > "$D/n2t2-amonts-apres.txt"; then diff "$D/n2t2-amonts-avant.txt" "$D/n2t2-amonts-apres.txt" || bad "amonts changés"
else bad "amonts illisibles"; fi
if sortie_attachee; then echo "réseaux : $(reseaux_notification)"; else bad "réseau de sortie ${PROJET}_push_egress non attaché"; fi
if sortie_ouverte; then echo "sortie vers le service push : ouverte"; else bad "aucune sortie vers fcm.googleapis.com:443"; fi
h=$(empreinte notification VAPID_PUBLIC_KEY) || h=illisible
[ "$h" = "$pub" ] || bad "clé publique du conteneur différente de celle contrôlée"
c=$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$BASE/api/notifications")
echo "T1 sans jeton, par web : $c"
[ "$c" = 401 ] || bad "401 attendu sur /api/notifications"
if ! r=$(curl -s -m 5 "$BASE/api/notifications/sonde/amont"); then bad "répondant de T1 illisible"
else grep -q 'Ressource introuvable\.' <<< "$r" || bad "T1 n'est plus servie par notification"; fi
if L=$(docker logs --since "$T0" "$PROJET-notification-1" 2>&1) && [ -n "$L" ]; then
  e=$(grep -c ' ERROR ' <<< "$L")
  echo "ERROR notification : $e"
  [ "$e" = 0 ] || bad "erreurs au démarrage"
else bad "journal de notification illisible ou vide"; fi
[ "$ko" = 0 ] || exit 1 # le retour est fait par le trap
noter_depuis
VERT=1
echo
echo "PREPARATION T2 FAITE : VAPID et sortie réseau en place, T2 toujours servie par Symfony."
echo "Pour garder la sortie à toute recréation, ajouter au .env racine (vous seul) :"
echo "  COMPOSE_FILE=docker-compose.yml:docker-compose.notification-egress.yml"
echo "Suite : DRY=1 bash $OPS/go-notification-t2.sh"
echo "Retour arrière : $RETOUR_CMD"
echo "Après un retour arrière, retirer NOTIFICATION_VAPID_* et la surcouche de COMPOSE_FILE du .env (vous seul)."
