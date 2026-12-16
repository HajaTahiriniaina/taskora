#!/usr/bin/env bash
# Manipulations de la pile jetable d'attachment-compat (docs/ci/requests/backend.md AT9).
#
#   attachment-stack.sh snapshot               relève identity, board, web et les amonts de web
#   attachment-stack.sh unchanged <passe>      identity, board et web ni recréés ni redémarrés
#   attachment-stack.sh set-t1 <amont>         commute ATTACHMENT_T1_UPSTREAM par rechargement de nginx
#   attachment-stack.sh set-t1-t2 <T1> <T2>    commute T1 et T2 ensemble (une seule commande, un rechargement)
#   attachment-stack.sh wait-healthy <svc…>    attend « healthy » (300 s)
#   attachment-stack.sh wait-web               attend que web joigne son amont (résolveur nginx, 60 s)
#   attachment-stack.sh capture <phase>        journaux compose (avant qu'un conteneur soit recréé)
#
# Variables : COMPOSE (commande compose complète du projet jetable), RUNNER_TEMP.
# Seul snapshot, unchanged et les lectures touchent identity et board ; rien ne les recrée.
# shellcheck disable=SC2086 # $COMPOSE : commande et options volontairement découpées
set -euo pipefail

fail() {
  echo "::error::$1"
  exit 1
}

state() { docker inspect -f '{{.Id}} {{.State.StartedAt}} {{.RestartCount}}' "$($COMPOSE ps -q "$1")"; }
health() { docker inspect -f '{{.State.Health.Status}}' "$($COMPOSE ps -q "$1")" 2> /dev/null || true; }
upstreams() { $COMPOSE exec -T web taskora-upstream show; }

unchanged() {
  local svc
  for svc in identity board web; do
    [ "$(state "$svc")" = "$(cat "$RUNNER_TEMP/$svc-state.ref")" ] \
      || fail "$svc recréé ou redémarré pendant la passe $1"
  done
  echo "identity, board et web inchangés après la passe $1."
}

case "${1:-}" in
  snapshot)
    for svc in identity board web; do
      state "$svc" > "$RUNNER_TEMP/$svc-state.ref"
      echo "$svc $(cat "$RUNNER_TEMP/$svc-state.ref")"
    done
    upstreams > "$RUNNER_TEMP/upstreams.ref"
    cat "$RUNNER_TEMP/upstreams.ref"
    ;;
  unchanged)
    unchanged "$2"
    ;;
  set-t1)
    value="$2"
    $COMPOSE exec -T web taskora-upstream set "ATTACHMENT_T1_UPSTREAM=$value" > /dev/null \
      || fail "taskora-upstream set ATTACHMENT_T1_UPSTREAM=$value refusé"
    # Seule la clé de T1 change ; T2 à T4, BOARD_*, IDENTITY_* et la purge restent au relevé initial.
    expected="$(sed "s/^ATTACHMENT_T1_UPSTREAM=.*/ATTACHMENT_T1_UPSTREAM=$value/" "$RUNNER_TEMP/upstreams.ref")"
    shown="$(upstreams)"
    [ "$shown" = "$expected" ] || fail "amonts inattendus après set $value : $(tr '\n' ' ' <<< "$shown")"
    echo "ATTACHMENT_T1_UPSTREAM=$value ; autres amonts inchangés."
    unchanged "set $value"
    ;;
  set-t1-t2)
    t1="$2"
    t2="$3"
    $COMPOSE exec -T web taskora-upstream set "ATTACHMENT_T1_UPSTREAM=$t1" "ATTACHMENT_T2_UPSTREAM=$t2" > /dev/null \
      || fail "taskora-upstream set T1=$t1 T2=$t2 refusé"
    expected="$(sed -e "s/^ATTACHMENT_T1_UPSTREAM=.*/ATTACHMENT_T1_UPSTREAM=$t1/" \
      -e "s/^ATTACHMENT_T2_UPSTREAM=.*/ATTACHMENT_T2_UPSTREAM=$t2/" "$RUNNER_TEMP/upstreams.ref")"
    shown="$(upstreams)"
    [ "$shown" = "$expected" ] || fail "amonts inattendus après set T1=$t1 T2=$t2 : $(tr '\n' ' ' <<< "$shown")"
    echo "ATTACHMENT_T1_UPSTREAM=$t1, ATTACHMENT_T2_UPSTREAM=$t2 ; autres amonts inchangés."
    unchanged "set T1=$t1 T2=$t2"
    ;;
  wait-healthy)
    shift
    deadline=$((SECONDS + 300))
    for svc in "$@"; do
      until [ "$(health "$svc")" = healthy ]; do
        if [ "$SECONDS" -ge "$deadline" ]; then
          $COMPOSE ps
          fail "$svc non prêt après 300 s"
        fi
        sleep 5
      done
    done
    ;;
  wait-web)
    # resolver nginx valid=10s : après recréation d'api, web peut viser l'ancienne adresse.
    deadline=$((SECONDS + 60))
    # Clé HORS motif : 404 de Symfony dans les trois modes (une clé valide absente est redirigée,
    # 302 ou 301, sans contrôle d'existence par le pilote S3).
    url=http://127.0.0.1:8080/uploads/absent.pdf
    until [ "$(curl -s -o /dev/null -w '%{http_code}' -H 'Host: taskora.exemple.test' "$url")" = 404 ]; do
      [ "$SECONDS" -lt "$deadline" ] || fail "web ne rend pas 404 sur une clé hors motif après 60 s"
      sleep 2
    done
    ;;
  capture)
    phase="$2"
    mkdir -p "$RUNNER_TEMP/compose-logs"
    # La surcouche locale est ajoutée pour voir aussi uploads-acl.
    $COMPOSE -f docker-compose.attachment-local.yml logs --no-color > "$RUNNER_TEMP/compose-logs/compose-$phase.log" 2>&1
    $COMPOSE logs --no-color --no-log-prefix attachment > "$RUNNER_TEMP/compose-logs/attachment-$phase.log" 2>&1
    echo "Journaux de la phase $phase capturés."
    ;;
  *)
    fail "usage : attachment-stack.sh snapshot|unchanged|set-t1|set-t1-t2|wait-healthy|wait-web|capture"
    ;;
esac
