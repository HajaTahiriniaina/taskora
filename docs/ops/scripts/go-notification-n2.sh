#!/bin/bash
# GO-N2 : déployer l'image T1 de notification, NON routée (plan-deploiement-notification-T1.md §3).
# A lancer par l'utilisateur : bash go-notification-n2.sh    ;  DRY=1 : portes seulement.
# Construit l'image depuis services/ du dépôt de ce script (égal à origin/main) : le checkout de
# production ne bouge pas. Seul « notification » est recréé ; contrôle rouge = retour à l'image d'avant.
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
SRC=$(cd "$OPS/../../.." && pwd)
export D="${D_NOTIF:-$HOME/taskora-backups/bascule-notification}"
stop() { echo "ARRET : $* (aucun conteneur touché)"; exit 1; }
# shellcheck source=session.sh
. "$OPS/session.sh" || stop "session.sh"

echo "== 1. Pré-contrôle"; SHOW=1 bash "$OPS/precontrole.sh" || stop "pré-contrôle rouge"
echo "== 2. Non routé, place, code à construire"
A=$(amonts) || stop "amonts illisibles"
for k in 1 2 3; do printf '%s\n' "$A" | grep -qx "NOTIFICATION_T${k}_UPSTREAM=api:80" || stop "NOTIFICATION_T${k}_UPSTREAM n'est pas api:80"; done
[ "$(df -g /System/Volumes/Data | awk 'NR==2{print $4}')" -ge 10 ] || stop "moins de 10 Gio libres"
git -C "$SRC" fetch -q origin main || stop "git fetch"
git -C "$SRC" diff --quiet origin/main -- services || stop "$SRC/services diffère d'origin/main"
[ -z "$(git -C "$SRC" status --porcelain -- services)" ] || stop "$SRC/services a des fichiers non suivis ou modifiés"
AV=$(docker inspect taskora-notification-1 --format '{{.Image}}'); [ -n "$AV" ] || stop "image en service illisible"
OLD=$(docker image inspect taskora-notification:avant-t1 --format '{{.Id}}' 2> /dev/null)
[ -z "$OLD" ] || [ "$OLD" = "$AV" ] || stop "l'étiquette taskora-notification:avant-t1 désigne une autre image que celle en service"
echo "code $(git -C "$SRC" rev-parse --short HEAD), image en service ${AV:7:12}"
[ "${DRY:-0}" = 1 ] && { echo "DRY : portes vertes, arrêt avant construction"; exit 0; }

echo "== 3. Etiquette de retour, construction (5 à 15 min, réseau requis)"
docker tag "$AV" taskora-notification:avant-t1 && [ "$(docker image inspect taskora-notification:avant-t1 --format '{{.Id}}')" = "$AV" ] || stop "étiquette de retour absente"
ids > "$D/n2-ids-avant.txt"; amonts > "$D/n2-amonts-avant.txt"
remet_tag() { docker tag taskora-notification:avant-t1 taskora-notification:latest; }
docker build -f "$SRC/services/notification-service/Dockerfile" -t taskora-notification:latest "$SRC/services" > "$D/n2-build.log" 2>&1 ||
  { tail -15 "$D/n2-build.log"; remet_tag; stop "construction en échec, journal : $D/n2-build.log"; }
DR=$(docker compose --profile notification --dry-run up -d --no-deps --no-build notification 2>&1)
N=$(echo "$DR" | grep -oE 'taskora-[a-z-]+-[0-9]+' | sort -u | tr '\n' ' ')
[ "$N" = "taskora-notification-1 " ] || { remet_tag; stop "la simulation touche : ${N:-rien}"; }

echo "== 4. Recréation de notification seul"
T0=$(date -u +%Y-%m-%dT%H:%M:%SZ)
sain() { n=0; until [ "$(docker inspect -f '{{.State.Health.Status}}' taskora-notification-1 2> /dev/null)" = healthy ]; do n=$((n + 2)); [ $n -gt 240 ] && return 1; sleep 2; done; echo "notification saine après ~${n}s"; }
ko=0; bad() { echo "ROUGE : $*"; ko=1; }
docker compose --profile notification up -d --no-deps --no-build notification || bad "recréation"
sain || bad "notification non saine en 240 s"

echo "== 5. Contrôles"
E=$(ids | diff "$D/n2-ids-avant.txt" - | grep '^[<>]' | awk '{print $2}' | sort -u | tr '\n' ' '); [ "$E" = "notification " ] || bad "conteneurs changés : ${E:-aucun}"
amonts | diff "$D/n2-amonts-avant.txt" - || bad "amonts changés"
c=$(docker compose exec -T web curl -s -m 5 -o /dev/null -w '%{http_code}' http://notification:8080/api/notifications)
[ "$c" = 401 ] || bad "401 attendu sans jeton, reçu $c"
e=$(docker logs --since "$T0" taskora-notification-1 2>&1 | grep -c ' ERROR '); echo "ERROR notification : $e"; [ "$e" = 0 ] || bad "erreurs au démarrage"
if [ "$ko" = 1 ]; then
  echo "== RETOUR A L'IMAGE D'AVANT"; remet_tag; docker compose --profile notification up -d --no-deps --no-build notification; sain; exit 1
fi
echo "IMAGE T1 DEPLOYEE, non routée (aucun effet visible). Suite : DRY=1 bash $OPS/go-notification-t1.sh"
echo "Retour arrière : cd /Users/macos/Sites/TrelloScoplan && docker tag taskora-notification:avant-t1 taskora-notification:latest && docker compose --profile notification up -d --no-deps --no-build notification"
