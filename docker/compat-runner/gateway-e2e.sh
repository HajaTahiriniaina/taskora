#!/usr/bin/env bash
# SC-GW-012 : rejouer les suites Playwright existantes à travers la gateway, sans modifier un seul test
# (docs/ci/requests/gateway-g1.md GG1-6). Sur une pile jetable déjà démarrée avec « --profile gateway » :
#
#   gateway-e2e.sh on                        commute /api/ vers la gateway et note l'instant
#   gateway-e2e.sh settle                    après tout autre « taskora-upstream set » : la gateway relit
#                                            le fichier en 5 s au plus (SC-GW-028)
#   gateway-e2e.sh proof <libellé> FAMILLE…  preuve du passage : le journal de la gateway a des requêtes
#                                            pour chaque famille, aucune en 502, 503 ou 504
#
# Variables : PROJECT (« taskora » refusé) ; facultatives : RUNNER_TEMP, GATEWAY_E2E_OUT,
# GITHUB_STEP_SUMMARY. « proof » n'écrit que des nombres et des noms de familles.
set -euo pipefail

fail() {
  echo "::error::$*" >&2
  exit 1
}
[ "${PROJECT:?}" != taskora ] || fail "PROJECT=taskora refusé : pile jetable exigée"
since_file="${RUNNER_TEMP:-/tmp}/gateway-e2e-since-$PROJECT"

container() {
  local id
  id="$(docker ps -q --filter "label=com.docker.compose.project=$PROJECT" --filter "label=com.docker.compose.service=$1")"
  [ -n "$id" ] || fail "service $1 non démarré dans $PROJECT"
  echo "$id"
}

effective() { # « show » lu en entier d'abord : un tube vers « grep -q » le coupe (SIGPIPE, pipefail)
  local id seen
  id="$(container web)" || exit 1
  seen="$(docker exec "$id" taskora-upstream show)" || fail "lecture des amonts de web impossible"
  grep -qx 'API_GATEWAY_UPSTREAM=gateway:8080' <<< "$seen"
}

case "${1:-}" in
  on)
    deadline=$((SECONDS + 180))
    until [ "$(docker inspect -f '{{.State.Health.Status}}' "$(container gateway)")" = healthy ]; do
      [ "$SECONDS" -lt "$deadline" ] || fail "gateway non saine"
      sleep 2
    done
    date -u +%Y-%m-%dT%H:%M:%SZ > "$since_file"
    docker exec "$(container web)" taskora-upstream set API_GATEWAY_UPSTREAM=gateway:8080 > /dev/null
    effective || fail "API_GATEWAY_UPSTREAM non effectif"
    sleep 5
    ;;
  settle)
    sleep 5
    ;;
  proof)
    [ "$#" -ge 3 ] || fail "usage : proof <libellé> FAMILLE…"
    label="$2"
    shift 2
    [ -s "$since_file" ] || fail "« on » n'a pas été joué"
    effective || fail "API_GATEWAY_UPSTREAM n'est plus gateway:8080 à la fin des tests"
    out="${GATEWAY_E2E_OUT:-gateway-e2e-results}"
    mkdir -p "$out"
    report="$out/gateway-e2e-$label.md"
    log="$(docker logs --since "$(cat "$since_file")" "$(container gateway)" 2>&1)"
    status=0
    {
      echo "SC-GW-012 — $label : requêtes passées par la gateway"
      echo
      echo "| famille | requêtes | 502, 503, 504 |"
      echo "|---|---|---|"
    } > "$report"
    for family in "$@"; do
      total="$(grep -cE " /api/[^ ]* [0-9]{3} $family [0-9]+ms" <<< "$log" || true)"
      errors="$(grep -cE " /api/[^ ]* 50[234] $family [0-9]+ms" <<< "$log" || true)"
      echo "| $family | $total | $errors |" >> "$report"
      if [ "$total" -eq 0 ] || [ "$errors" -ne 0 ]; then status=1; fi
    done
    cat "$report"
    if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then cat "$report" >> "$GITHUB_STEP_SUMMARY"; fi
    [ "$status" -eq 0 ] || fail "famille sans requête ou avec une erreur de la gateway"
    ;;
  *) fail "usage : gateway-e2e.sh on | settle | proof <libellé> FAMILLE…" ;;
esac
