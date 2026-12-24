#!/bin/bash
# Surveillance des bascules board T2-T5 (copie adaptée de check-n2.sh ; runbook-bascule-board-T2-T5.md §2.3).
# Fait partie d'un go : il lit la pile de production (docker exec, base, journaux). Nombres seulement.
# Usage : check-t2.sh ETIQUETTE(pc|t2|t3|t4|t5) T0_UTC(2026-12-16T09:00:00Z) [DOSSIER_BASELINE]
# Installation : cp docs/ops/scripts/check-t2.sh "$D/check-t2.sh" && chmod 700 "$D/check-t2.sh"  (le dépôt reste intact)
set -u -o pipefail
PROJET="${TASKORA_PROJECT:-taskora}"
if [ "$PROJET" = taskora ]; then
  CHECKOUT=/Users/macos/Sites/TrelloScoplan
  BASE=http://127.0.0.1:8080
else
  CHECKOUT="${TASKORA_CHECKOUT:?}"
  BASE="${TASKORA_URL:?}"
  export COMPOSE_PROJECT_NAME="$PROJET"
fi
cd "$CHECKOUT" || exit 1
LABEL="${1:?etiquette pc|t2|t3|t4|t5}"; SINCE="${2:?T0 UTC, ex. 2026-12-16T09:00:00Z}"
D="${D:-$HOME/taskora-backups/bascule-board-2026-12}"
if [ "$LABEL" = pc ]; then BASEDIR="${3:-$HOME/taskora-backups/identity-cutover-2026-12-04/verify-t1}"; else BASEDIR="${3:-$D/verify-$LABEL}"; fi
[ -f "$BASEDIR/baseline.json" ] || { echo "baseline absente dans $BASEDIR"; exit 1; }
db() { docker exec "$PROJET-database-1" sh -c 'exec mariadb -uroot -p"$MARIADB_ROOT_PASSWORD" -N -e "$0"' "$1"; }
echo "controle $LABEL a $(date -u +%H:%M:%S) UTC, depuis $SINCE"
docker ps --filter label=com.docker.compose.project=$PROJET --format '{{.Names}} {{.Status}}'
echo "sante: $(curl -s -m 5 -o /dev/null -w '%{http_code}' "$BASE/api/health")"
echo "amonts: $(docker exec "$PROJET-web-1" taskora-upstream show 2>&1 | tr '\n' ' ')"
for s in web api board identity database converter notification; do
  echo "$s: img=$(docker inspect "$PROJET-$s-1" --format '{{.Image}}' | cut -c8-19) $(docker inspect "$PROJET-$s-1" --format 'StartedAt={{.State.StartedAt}} restarts={{.RestartCount}} health={{if .State.Health}}{{.State.Health.Status}}{{else}}-{{end}}')"
done
WEBLOG=$(docker logs --since "$SINCE" "$PROJET-web-1" 2>&1)
echo "requetes web: $(printf '%s\n' "$WEBLOG" | grep -cE '" [0-9]{3} ') ; 5xx: $(printf '%s\n' "$WEBLOG" | grep -cE '" 5[0-9]{2} ')"
printf '%s\n' "$WEBLOG" | grep -E '" 5[0-9]{2} ' | sed -E 's/^.*"([A-Z]+ [^ ?]+)[^"]*" (5[0-9]{2}).*/\1 \2/' | sort | uniq -c | head
# Symfony répond 500 en marquant ou supprimant une notification sans carte (EN1), défaut que la bascule T1
# de notification corrige : compté à part, pour que sa porte ne soit pas bloquée par ce seul défaut.
EN1='"(POST /api/notifications/[0-9]+/read|DELETE /api/notifications/[0-9]+) HTTP/[^"]*" 500 '
echo "5xx hors EN1 des notifications: $(printf '%s\n' "$WEBLOG" | grep -E '" 5[0-9]{2} ' | grep -cvE "$EN1")"
echo "404: $(printf '%s\n' "$WEBLOG" | grep -cE '" 404 ') ; 403: $(printf '%s\n' "$WEBLOG" | grep -cE '" 403 ')"
echo "ERROR: board $(docker logs --since "$SINCE" "$PROJET-board-1" 2>&1 | grep -c ' ERROR ') identity $(docker logs --since "$SINCE" "$PROJET-identity-1" 2>&1 | grep -c ' ERROR ') notification $(docker logs --since "$SINCE" "$PROJET-notification-1" 2>&1 | grep -c ' ERROR ') api $(docker logs --since "$SINCE" "$PROJET-api-1" 2>&1 | grep -ciE 'error|critical|exception')"
echo "transactions abandonnees (WARN board): $(docker logs --since "$SINCE" "$PROJET-board-1" 2>&1 | grep -c 'Transaction abandonnée')"
db 'select concat("outbox board ",destination," ",status,"=",count(*)," plus_ancien_s=",coalesce(max(timestampdiff(second,available_at,utc_timestamp())),0)) from board.outbox_message where status in ("PENDING","FAILED") group by destination,status'
db 'select concat("outbox board HELD (normal)=",count(*)) from board.outbox_message where status="HELD"'
db 'select concat("outbox identity ",destination," ",status,"=",count(*)," plus_ancien_s=",coalesce(max(timestampdiff(second,available_at,utc_timestamp())),0)) from identity.outbox_message where status in ("PENDING","FAILED") group by destination,status'
db 'select concat("FAILED total=",(select count(*) from board.outbox_message where status="FAILED")+(select count(*) from identity.outbox_message where status="FAILED"))'
if [ "$LABEL" = t5 ]; then
  echo "purge (journaux, nombres): board executed=$(docker logs --since "$SINCE" "$PROJET-board-1" 2>&1 | grep -c 'trash-purge pass side=board outcome=executed') api executed=$(docker logs --since "$SINCE" "$PROJET-api-1" 2>&1 | grep -c 'trash-purge pass side=api outcome=executed')"
fi
mkdir -p "$D"
OUT="$D/verify-check-$LABEL-$(date -u +%m%d-%H%M).log"
docker compose --profile board run --rm --no-deps -T -v "$BASEDIR:/verify" board --board.verify=check --board.verify.baseline-file=/verify/baseline.json > "$OUT" 2>&1
echo "verify=check exit=$?"
grep -hE 'V[0-9]\.|verify\.regressed' "$OUT" | tail -13 | sed -E 's/^.*: //' | tr '\n' ' '; echo
