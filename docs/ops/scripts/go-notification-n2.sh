#!/bin/bash
# GO-N2 : déployer l'image T1 de notification, NON routée (plan-deploiement-notification-T1.md §3).
# A lancer par l'utilisateur : bash go-notification-n2.sh    ;  DRY=1 : portes seulement.
# Construit l'image depuis services/ du dépôt de ce script (égal à origin/main) : le checkout de
# production ne bouge pas. Seul « notification » est recréé ; contrôle rouge ou interruption du script = retour
# à l'image d'avant.
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
SRC=$(cd "$OPS/../../.." && pwd)
export D="${D_NOTIF:-$HOME/taskora-backups/bascule-notification}"
stop() { echo "ARRET : $* (aucun conteneur touché)"; exit 1; }
# shellcheck source=session.sh
. "$OPS/session.sh" || stop "session.sh"
# Revenir à l'image d'avant alors que T1 est routée casserait les notifications : l'amont d'abord.
RETOUR_CMD="cd $CHECKOUT && docker compose exec -T web taskora-upstream set NOTIFICATION_T1_UPSTREAM=api:80 && docker tag $PROJET-notification:avant-t1 $PROJET-notification:latest && docker compose --profile notification up -d --no-deps --no-build notification"

echo "== 1. Pré-contrôle"; SHOW=1 bash "$OPS/precontrole.sh" || stop "pré-contrôle rouge"
echo "== 2. Non routé, place, code à construire"
A=$(amonts) && [ -n "$A" ] || stop "amonts illisibles"
for k in 1 2 3; do grep -qx "NOTIFICATION_T${k}_UPSTREAM=api:80" <<< "$A" || stop "NOTIFICATION_T${k}_UPSTREAM n'est pas api:80"; done
[ "$(df -g /System/Volumes/Data | awk 'NR==2{print $4}')" -ge 10 ] || stop "moins de 10 Gio libres"
git -C "$SRC" fetch -q origin main || stop "git fetch"
git -C "$SRC" diff --quiet origin/main -- services || stop "$SRC/services diffère d'origin/main ; mettre à jour le worktree puis relancer : git -C $SRC fetch origin main && git -C $SRC checkout --detach origin/main"
S=$(git -C "$SRC" status --porcelain -- services) || stop "git status illisible"
[ -z "$S" ] || stop "$SRC/services a des fichiers non suivis ou modifiés"
AV=$(docker inspect "$PROJET-notification-1" --format '{{.Image}}'); [ -n "$AV" ] || stop "image en service illisible"
OLD=$(docker image inspect $PROJET-notification:avant-t1 --format '{{.Id}}' 2> /dev/null)
[ -z "$OLD" ] || [ "$OLD" = "$AV" ] || stop "l'étiquette $PROJET-notification:avant-t1 désigne une autre image que celle en service"
echo "code $(git -C "$SRC" rev-parse --short HEAD), image en service ${AV:7:12}"
[ "${DRY:-0}" = 1 ] && { echo "DRY : portes vertes, arrêt avant construction"; exit 0; }

echo "== 3. Etiquette de retour, construction (5 à 15 min, réseau requis)"
docker tag "$AV" $PROJET-notification:avant-t1 && [ "$(docker image inspect $PROJET-notification:avant-t1 --format '{{.Id}}')" = "$AV" ] || stop "étiquette de retour absente"
ids > "$D/n2-ids-avant.txt" || stop "identifiants des conteneurs illisibles"
amonts > "$D/n2-amonts-avant.txt" || stop "amonts illisibles"
VERT=0
sain() {
  n=0
  until [ "$(hors docker inspect -f '{{.State.Health.Status}}' "$PROJET-notification-1" 2> /dev/null)" = healthy ]; do
    n=$((n + 2)); [ $n -gt 240 ] && return 1; sleep 2
  done
  echo "notification saine après ~${n}s"
}
# Retour à l'image d'avant : étiquette remise, puis « notification » recréée si elle n'est plus sur cette image
# et saine. Non interruptible : signaux ignorés, commandes hors du groupe du terminal (session.sh, hors).
en_place() { [ "$(hors docker inspect "$PROJET-notification-1" --format '{{.Image}} {{.State.Health.Status}}' 2> /dev/null)" = "$AV healthy" ]; }
retour() {
  trap '' INT TERM HUP PIPE
  echo "== RETOUR A L'IMAGE D'AVANT"
  r=$(hors docker tag $PROJET-notification:avant-t1 $PROJET-notification:latest 2>&1); t=$?
  [ -z "$r" ] || echo "$r"
  if [ "$t" = 0 ] && ! en_place; then
    r=$(hors docker compose --profile notification up -d --no-deps --no-build notification 2>&1); echo "$r"
    sain
  fi
  if [ "$t" = 0 ] && en_place; then echo "RETOUR CONFIRME : notification saine sur l'image d'avant (${AV:7:12})."
  else echo "RETOUR NON CONFIRME. Lancer à la main : $RETOUR_CMD"; fi
}
sortie() { trap '' INT TERM HUP PIPE; [ "$VERT" = 1 ] || retour; }
trap sortie EXIT
trap 'trap "" INT TERM HUP; exit 130' INT TERM HUP
docker build -f "$SRC/services/notification-service/Dockerfile" -t $PROJET-notification:latest "$SRC/services" > "$D/n2-build.log" 2>&1 || {
  tail -15 "$D/n2-build.log"; echo "ARRET : construction en échec, journal : $D/n2-build.log"; exit 1; }
DR=$(docker compose --profile notification --dry-run up -d --no-deps --no-build notification 2>&1)
N=$(echo "$DR" | grep -oE "$PROJET-[a-z-]+-[0-9]+" | sort -u | tr '\n' ' ')
[ "$N" = "$PROJET-notification-1 " ] || { echo "ARRET : la simulation touche : ${N:-rien}"; exit 1; }

echo "== 4. Recréation de notification seul"
T0=$(date -u +%Y-%m-%dT%H:%M:%SZ)
ko=0; bad() { echo "ROUGE : $*"; ko=1; }
docker compose --profile notification up -d --no-deps --no-build notification || bad "recréation"
sain || bad "notification non saine en 240 s"

echo "== 5. Contrôles"
ids > "$D/n2-ids-apres.txt" || bad "identifiants des conteneurs illisibles"
E=$(diff "$D/n2-ids-avant.txt" "$D/n2-ids-apres.txt" | grep '^[<>]' | awk '{print $2}' | sort -u | tr '\n' ' '); [ "$E" = "notification " ] || bad "conteneurs changés : ${E:-aucun}"
if amonts > "$D/n2-amonts-apres.txt"; then diff "$D/n2-amonts-avant.txt" "$D/n2-amonts-apres.txt" || bad "amonts changés"
else bad "amonts illisibles"; fi
c=$(docker compose exec -T web curl -s -m 5 -o /dev/null -w '%{http_code}' http://notification:8080/api/notifications)
[ "$c" = 401 ] || bad "401 attendu sans jeton, reçu $c"
if L=$(docker logs --since "$T0" "$PROJET-notification-1" 2>&1) && [ -n "$L" ]; then
  e=$(printf '%s\n' "$L" | grep -c ' ERROR '); echo "ERROR notification : $e"; [ "$e" = 0 ] || bad "erreurs au démarrage"
else bad "journal de notification illisible ou vide"; fi
[ "$ko" = 0 ] || exit 1   # le retour à l'image d'avant est fait par le trap
VERT=1
echo "IMAGE T1 DEPLOYEE, non routée (aucun effet visible). Suite : DRY=1 bash $OPS/go-notification-t1.sh"
echo "Retour arrière : $RETOUR_CMD"
