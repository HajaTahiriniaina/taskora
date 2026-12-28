#!/bin/bash
# Surveillance des bascules board T2-T5 (copie adaptée de check-n2.sh ; runbook-bascule-board-T2-T5.md §2.3).
# Fait partie d'un go : il lit la pile de production (docker exec, base, journaux). Nombres seulement.
# Usage : check-t2.sh ETIQUETTE(pc|t2|t3|t4|t5) T0_UTC(2026-12-16T09:00:00Z) [DOSSIER_BASELINE]
# Installation : cp docs/ops/scripts/check-t2.sh "$D/check-t2.sh" && chmod 700 "$D/check-t2.sh"  (le dépôt reste intact)
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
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
# Fonctions des 503 d'import en cours (session.sh) ; copie installée dans $D : celle du checkout.
S="$OPS/session.sh"; [ -f "$S" ] || S="$CHECKOUT/docs/ops/scripts/session.sh"
# shellcheck source=session.sh
. "$S" || exit 1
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
# Un docker logs en échec ne doit pas passer pour « 0 erreur » : « illisible » ne satisfait aucune porte.
compte() { # compte SERVICE OPTIONS_GREP MOTIF
  l=$(docker logs --since "$SINCE" "$PROJET-$1-1" 2>&1) || { echo illisible; return; }
  printf '%s\n' "$l" | grep "$2" -- "$3"
}
# Chemins affichés : segment numérique = N, segment inconnu = X (jeton d'invitation, clé de fichier).
masque() {
  awk 'BEGIN { split("api auth register login me boards lists cards labels comments checklist custom-fields members invitations attachments content preview uploads notifications unread-count read read-all push subscriptions devices test sonde amont health trash import trello check trello-files transfer retry archive archived archived-lists restore favorite move assignees activity reorder", w, " "); for (i in w) ok[w[i]] = 1 }
    { m = split($2, s, "/"); p = ""
      for (i = 2; i <= m; i++) { x = s[i]; if (x ~ /^[0-9]+$/) x = "N"; else if (x != "" && !(x in ok)) x = "X"; p = p "/" x }
      print $1, p, $3 }'
}
import_attendre "$SINCE"
WEBLU=1
WEBLOG=$(docker logs --since "$SINCE" "$PROJET-web-1" 2>&1) || WEBLU=0
cinq=$(printf '%s\n' "$WEBLOG" | grep -E '" 5[0-9]{2} ')
echo "requetes web: $(printf '%s\n' "$WEBLOG" | grep -cE '" [0-9]{3} ') ; 5xx: $(printf '%s\n' "$WEBLOG" | grep -cE '" 5[0-9]{2} ')"
printf '%s\n' "$cinq" | sed -nE 's/^.*"([A-Z]+) ([^ ?]+)[^"]*" (5[0-9]{2}).*/\1 \2 \3/p' | masque | sort | uniq -c | head
# Symfony répond 500 en marquant ou supprimant une notification sans carte (EN1), défaut que la bascule T1
# de notification corrige. Ces deux routes et méthodes exactes, statut 500, sont exclues SEULEMENT tant que
# Symfony sert T1 (amont api:80 lu à l'instant) : jamais après la bascule, ni si l'amont est illisible.
EN1='\] "(POST /api/notifications/[0-9]+/read|DELETE /api/notifications/[0-9]+) HTTP/[0-9.]+" 500 '
exclus=0; t1="pas api:80, aucune exclusion"
# Pas de tube vers « grep -q » : il ferme le tube au premier résultat, l'émetteur meurt de SIGPIPE et pipefail
# rend la condition fausse alors que la ligne est là (check-tubes.sh).
amont_t1=""
if A=$(docker exec "$PROJET-web-1" taskora-upstream show 2> /dev/null); then
  amont_t1=$(printf '%s\n' "$A" | sed -n 's/^NOTIFICATION_T1_UPSTREAM=//p')
fi
case "$amont_t1" in
  api:80) t1="Symfony sert T1"; exclus=$(printf '%s\n' "$cinq" | grep -cE "$EN1") ;;
  '') t1="amont T1 illisible, aucune exclusion" ;;
esac
total=$(printf '%s\n' "$WEBLOG" | grep -cE '" 5[0-9]{2} ')
# Les 503 « un autre import est en cours » sont retranchés, sauf import bloqué : ils restent alors des 5xx.
occupes=$(import_occupe <<< "$WEBLOG") || occupes=0
if import_bloque <<< "$WEBLOG"; then echo "$IMPORT_BLOQUE_DIT (non retranché)"; occupes=0; fi
echo "503 d'import en cours retranchés des 5xx: $occupes"
if [ "$WEBLU" = 1 ] && [ -n "$WEBLOG" ]; then hors=$((total - exclus - occupes)); else hors="illisible (journal de web en échec ou vide)"; fi
echo "5xx EN1 exclus: $exclus ($t1)"
echo "5xx hors EN1 des notifications: $hors"
echo "404: $(printf '%s\n' "$WEBLOG" | grep -cE '" 404 ') ; 403: $(printf '%s\n' "$WEBLOG" | grep -cE '" 403 ')"
echo "ERROR: board $(compte board -c ' ERROR ') identity $(compte identity -c ' ERROR ') notification $(compte notification -c ' ERROR ') api $(compte api -ciE 'error|critical|exception')"
echo "transactions abandonnees (WARN board): $(compte board -c 'Transaction abandonnée')"
db 'select concat("outbox board ",destination," ",status,"=",count(*)," plus_ancien_s=",coalesce(max(timestampdiff(second,available_at,utc_timestamp())),0)) from board.outbox_message where status in ("PENDING","FAILED") group by destination,status'
db 'select concat("outbox board HELD (normal)=",count(*)) from board.outbox_message where status="HELD"'
db 'select concat("outbox identity ",destination," ",status,"=",count(*)," plus_ancien_s=",coalesce(max(timestampdiff(second,available_at,utc_timestamp())),0)) from identity.outbox_message where status in ("PENDING","FAILED") group by destination,status'
db 'select concat("FAILED total=",(select count(*) from board.outbox_message where status="FAILED")+(select count(*) from identity.outbox_message where status="FAILED"))'
if [ "$LABEL" = t5 ]; then
  echo "purge (journaux, nombres): board executed=$(compte board -c 'trash-purge pass side=board outcome=executed') api executed=$(compte api -c 'trash-purge pass side=api outcome=executed')"
fi
mkdir -p "$D"
OUT="$D/verify-check-$LABEL-$(date -u +%m%d-%H%M).log"
docker compose --profile board run --rm --no-deps -T -v "$BASEDIR:/verify" board --board.verify=check --board.verify.baseline-file=/verify/baseline.json > "$OUT" 2>&1
echo "verify=check exit=$?"
grep -hE 'V[0-9]\.|verify\.regressed' "$OUT" | tail -13 | sed -E 's/^.*: //' | tr '\n' ' '; echo
