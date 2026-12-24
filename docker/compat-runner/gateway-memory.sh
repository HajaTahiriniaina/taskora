#!/usr/bin/env bash
# shellcheck disable=SC2086 # $COMPOSE volontairement découpé
# SC-GW-022 (NF-GW-2) : gros transferts et mémoire, sur une pile jetable créée et détruite ici
# (docs/ci/requests/gateway-g1.md GG1-7). Depuis la racine du dépôt, cgroup v2 (exécuteur Linux) :
#
#   docker/compat-runner/gateway-memory.sh [dossier de résultats]
#
# Tout à travers web, gateway en coupure : 10 envois et 10 téléchargements de 100 Mio en même temps,
# 10 fois, avec des lectures sur les quatre services ; puis un envoi lent de plus de 60 s et un aperçu dont
# la conversion dure 235 s (faux convertisseur, gateway-slow-converter.yml).
# Seuils : octets identiques, aucune lecture en 5xx, aucun redémarrage, arrêt OOM, code 137 ni
# OutOfMemoryError, pic du cgroup de la gateway <= 80 % de mem_limit.
# N'écrit que des nombres (et les noms de services). Sortie : 0 tenu, 2 non tenu, 1 mesure impossible.
# Variable requise : RUNNER_IMAGE (image de docker/compat-runner, déjà construite).
set -euo pipefail

ROUNDS="${ROUNDS:-10}"
PARALLEL=10
SIZE=104857600
OUT="${1:-gateway-memory-results}"
: "${RUNNER_IMAGE:?image de docker/compat-runner requise}"
export EXTRA_COMPOSE_FILES="-f docker/compat-runner/gateway-slow-converter.yml"
# Sans cette valeur, 4 envois à la fois au plus : les suivants recevraient 503.
export ATTACHMENT_UPLOAD_CONCURRENCY="$PARALLEL"
# shellcheck source=docker/compat-runner/gateway-stack.sh
. docker/compat-runner/gateway-stack.sh

stack_up
seed
upstream gateway:8080

services=(gateway web attachment identity board notification api database)
declare -A container started
for service in "${services[@]}"; do
  container[$service]="$($COMPOSE ps -q "$service")"
  started[$service]="$(docker inspect -f '{{.State.StartedAt}}' "${container[$service]}")"
done

head -c "$SIZE" /dev/urandom > "$work/gros.bin"
sum="$(sha256sum < "$work/gros.bin")"

send_file() { # résultat : identifiant de la pièce jointe, dans le fichier donné
  api --max-time 600 -F "file=@$work/gros.bin;type=application/octet-stream" \
    "$BASE/api/cards/$card_id/attachments" | jq -er .id > "$1"
}
same_bytes() { # identifiant
  [ "$(api --max-time 600 "$BASE/api/attachments/$1/content" | sha256sum)" = "$sum" ]
}
reads() {
  local url
  while [ ! -e "$work/stop" ]; do
    for url in /api/me /api/boards "/api/cards/$card_id/attachments" /api/notifications/unread-count; do
      curl -s -o /dev/null -w '%{http_code}\n' --max-time 60 -K "$work/auth" "$BASE$url" >> "$work/reads" || echo 000 >> "$work/reads"
    done
    sleep 0.5
  done
}

send_file "$work/reference"
reference="$(cat "$work/reference")"
reads &
reader=$!
failures=0
for ((round = 1; round <= ROUNDS; round++)); do
  pids=()
  for ((i = 0; i < PARALLEL; i++)); do
    send_file "$work/id-$i" &
    pids+=("$!")
    same_bytes "$reference" &
    pids+=("$!")
  done
  for pid in "${pids[@]}"; do wait "$pid" || failures=$((failures + 1)); done
  for ((i = 0; i < PARALLEL; i++)); do
    [ -s "$work/id-$i" ] || continue
    id="$(cat "$work/id-$i")"
    same_bytes "$id" || failures=$((failures + 1))
    api -o /dev/null -X DELETE "$BASE/api/attachments/$id" || failures=$((failures + 1))
    rm -f "$work/id-$i"
  done
done
touch "$work/stop"
wait "$reader"
read_total="$(wc -l < "$work/reads" | tr -d ' ')"
read_bad="$(grep -cE '^(000|5[0-9][0-9])$' "$work/reads" || true)"

# Envoi lent : 10 Mio à 150 Kio/s, plus de 60 s. nginx met le corps en tampon avant de relayer.
head -c $((10 * 1048576)) /dev/urandom > "$work/lent.bin"
slow="$(curl -s -o /dev/null -w '%{http_code} %{time_total}' --max-time 300 --limit-rate 150k -K "$work/auth" \
  -F "file=@$work/lent.bin;type=application/octet-stream" "$BASE/api/cards/$card_id/attachments" || echo '000 0')"
read -r slow_code slow_time <<< "$slow"

printf 'document' > "$work/apercu.docx"
document="$(api -F "file=@$work/apercu.docx" "$BASE/api/cards/$card_id/attachments" | jq -er .id)"
preview="$(curl -s -o /dev/null -w '%{http_code} %{time_total}' --max-time 290 -K "$work/auth" \
  "$BASE/api/attachments/$document/preview" || echo '000 0')"
read -r preview_code preview_time <<< "$preview"

mkdir -p "$OUT"
report="$OUT/gateway-memory.md"
{
  echo "SC-GW-022 — transferts et mémoire"
  echo
  echo "| mesure | valeur |"
  echo "|---|---|"
  echo "| tours x envois + téléchargements de 100 Mio | $ROUNDS x $PARALLEL |"
  echo "| transferts en échec ou octets différents | $failures |"
  echo "| lectures / lectures en 5xx ou sans réponse | $read_total / $read_bad |"
  echo "| envoi lent : statut / secondes | $slow_code / $slow_time |"
  echo "| aperçu lent : statut / secondes | $preview_code / $preview_time |"
  echo
  echo "| service | mem_limit (octets) | pic (octets) | redémarrages | OOM | code de sortie | démarré à nouveau |"
  echo "|---|---|---|---|---|---|---|"
} > "$report"

status=0
[ "$failures" -eq 0 ] && [ "$read_total" -gt 0 ] && [ "$read_bad" -eq 0 ] || status=2
awk -v c="$slow_code" -v t="$slow_time" 'BEGIN { exit !(c == 201 && t > 60) }' || status=2
awk -v c="$preview_code" -v t="$preview_time" 'BEGIN { exit !(c == 200 && t >= 230) }' || status=2

gateway_peak=0
gateway_limit=0
for service in "${services[@]}"; do
  id="${container[$service]}"
  read -r restarts oom code running <<< "$(docker inspect -f '{{.RestartCount}} {{.State.OOMKilled}} {{.State.ExitCode}} {{.State.Running}}' "$id")"
  limit="$(docker inspect -f '{{.HostConfig.Memory}}' "$id")"
  again=0
  [ "$(docker inspect -f '{{.State.StartedAt}}' "$id")" = "${started[$service]}" ] || again=1
  peak=0
  if [ "$running" = true ]; then
    peak="$(docker exec "$id" cat /sys/fs/cgroup/memory.peak)" || fail "$service : memory.peak illisible (cgroup v2 requis)"
  fi
  echo "| $service | $limit | $peak | $restarts | $oom | $code | $again |" >> "$report"
  [ "$restarts" -eq 0 ] && [ "$oom" = false ] && [ "$code" -ne 137 ] && [ "$again" -eq 0 ] && [ "$running" = true ] || status=2
  if [ "$service" = gateway ]; then
    gateway_peak="$peak"
    gateway_limit="$limit"
  fi
done
oome="$($COMPOSE logs --no-color 2> /dev/null | grep -c 'OutOfMemoryError:' || true)"
[ "$gateway_peak" -gt 0 ] && [ "$gateway_limit" -gt 0 ] || fail "pic ou limite de la gateway nuls"
[ "$oome" -eq 0 ] || status=2
[ $((gateway_peak * 100)) -le $((gateway_limit * 80)) ] || status=2
step=$((64 * 1048576))
advised=$((((gateway_peak * 13 / 10 + step - 1) / step) * 64))
{
  echo
  echo "OutOfMemoryError aux journaux : $oome"
  echo "Gateway : pic $((gateway_peak * 100 / gateway_limit)) % de mem_limit ; mem_limit conseillé (1,3 x pic, pas de 64 Mio) : ${advised} Mio"
  if [ "$status" -eq 0 ]; then echo "Seuils tenus."; else echo "Seuils NON tenus."; fi
} >> "$report"
cat "$report"
if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then cat "$report" >> "$GITHUB_STEP_SUMMARY"; fi
exit "$status"
