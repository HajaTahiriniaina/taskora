#!/usr/bin/env bash
# SC-GW-023 (NF-GW-1) : latence ajoutée par la gateway, sur une pile jetable créée et détruite ici
# (docs/ci/requests/gateway-g1.md GG1-7). Depuis la racine du dépôt :
#
#   docker/compat-runner/gateway-latency.sh [dossier de résultats]
#
# Une route de lecture par service (identity, board, attachment, notification) ; 500 requêtes de chauffe
# par route dans chaque état ; deux tours de quatre séries alternées sans, avec, avec, sans gateway ;
# 1 000 requêtes par série et par route, l'une après l'autre. Valeurs lues dans rt= du journal de web.
# Seuils, pour chaque route de chaque tour : p95(avec) - p95(sans) <= 5 ms et p99 <= 15 ms.
# N'écrit que des nombres (et les noms de routes). Sortie : 0 tenu, 2 non tenu, 1 mesure impossible.
set -euo pipefail

REQUESTS="${REQUESTS:-1000}"
WARMUP="${WARMUP:-500}"
OUT="${1:-gateway-latency-results}"
export EXTRA_COMPOSE_FILES="-f docker/compat-runner/gateway-latency-adresses.yml"
# shellcheck source=docker/compat-runner/gateway-stack.sh
. docker/compat-runner/gateway-stack.sh

stack_up
seed
routes=(identity board attachment notification)
declare -A path=(
  [identity]=/api/me
  [board]=/api/boards
  [attachment]="/api/cards/$card_id/attachments"
  [notification]=/api/notifications/unread-count
)

# Une adresse de client par série : nginx admet 1000 requêtes d'affilée par adresse, puis 50 par seconde (429).
for n in "$REQUESTS" "$WARMUP"; do
  [ "$n" -le 1000 ] || fail "1000 requêtes au plus par série (débit borné par adresse)"
done
address=0
load() { # étiquette, route, nombre
  local config="$work/load.cfg" i
  address=$((address + 1))
  : > "$config"
  for ((i = 0; i < $3; i++)); do
    printf 'url = "%s%s"\noutput = "/dev/null"\n' "$BASE" "${path[$2]}" >> "$config"
  done
  curl -sS --max-time 900 -K "$work/auth" -H "X-Forwarded-For: 198.18.0.$address" -A "$1" -K "$config"
}

for state in legacy gateway:8080; do
  upstream "$state"
  for route in "${routes[@]}"; do load chauffe "$route" "$WARMUP"; done
done

for round in 1 2; do
  series=0
  for state in legacy gateway:8080 gateway:8080 legacy; do
    series=$((series + 1))
    upstream "$state"
    for route in "${routes[@]}"; do load "gwlat-r$round-s$series-$route" "$route" "$REQUESTS"; done
  done
done

$COMPOSE logs --no-color --no-log-prefix web > "$work/web.log"
# Preuve du passage : la gateway a journalisé au moins les requêtes de ses séries.
seen="$($COMPOSE logs --no-color --no-log-prefix gateway | grep -cE ' GET /api/[^ ]* 200 ' || true)"
[ "$seen" -ge $((REQUESTS * 2 * 2 * ${#routes[@]})) ] || fail "journal de la gateway : $seen requêtes, séries non passées par elle"

mkdir -p "$OUT"
report="$OUT/gateway-latency.md"
{
  echo "SC-GW-023 — latence en ms (rt= de nginx), sans / avec gateway"
  echo
  echo "| tour | route | n sans | n avec | p50 sans | p50 avec | p95 sans | p95 avec | p99 sans | p99 avec | écart p95 | écart p99 |"
  echo "|---|---|---|---|---|---|---|---|---|---|---|---|"
} > "$report"

percentiles() { # tour, route, séries (ex. 14) → « n p50 p95 p99 »
  local lines bad
  lines="$(grep -E "\"gwlat-r$1-s[$3]-$2\" rt=" "$work/web.log" || true)"
  [ -n "$lines" ] || fail "tour $1, $2 : aucune requête dans le journal de web"
  bad="$(grep -vc '" 200 ' <<< "$lines" || true)"
  [ "$bad" -eq 0 ] || fail "tour $1, $2 : $bad réponse(s) différente(s) de 200"
  sed -n 's/.* rt=\([0-9.]*\)$/\1/p' <<< "$lines" | sort -g | awk -v want=$((REQUESTS * 2)) '
    { v[NR] = $1 * 1000 }
    function rank(q,   i) { i = int(NR * q); if (i < NR * q) i++; return v[i] }
    END { if (NR != want) exit 1; printf "%d %.0f %.0f %.0f\n", NR, rank(0.50), rank(0.95), rank(0.99) }'
}

status=0
for round in 1 2; do
  for route in "${routes[@]}"; do
    without="$(percentiles "$round" "$route" 14)" || fail "tour $round, $route : nombre de requêtes inattendu"
    with="$(percentiles "$round" "$route" 23)" || fail "tour $round, $route : nombre de requêtes inattendu"
    read -r n0 a50 a95 a99 <<< "$without"
    read -r n1 b50 b95 b99 <<< "$with"
    d95=$((b95 - a95))
    d99=$((b99 - a99))
    echo "| $round | $route | $n0 | $n1 | $a50 | $b50 | $a95 | $b95 | $a99 | $b99 | $d95 | $d99 |" >> "$report"
    if [ "$d95" -gt 5 ] || [ "$d99" -gt 15 ]; then status=2; fi
  done
done
{
  echo
  if [ "$status" -eq 0 ]; then echo "Seuils tenus (5 ms en p95, 15 ms en p99)."; else echo "Seuils NON tenus (5 ms en p95, 15 ms en p99)."; fi
} >> "$report"
cat "$report"
if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then cat "$report" >> "$GITHUB_STEP_SUMMARY"; fi
exit "$status"
