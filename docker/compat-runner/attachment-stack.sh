#!/usr/bin/env bash
# Manipulations de la pile jetable d'attachment-compat (docs/ci/requests/backend.md AT9).
#
#   attachment-stack.sh snapshot               relève identity, board, web et les amonts de web
#   attachment-stack.sh unchanged <passe>      identity, board et web ni recréés ni redémarrés
#   attachment-stack.sh set-t1 <amont>         commute ATTACHMENT_T1_UPSTREAM par rechargement de nginx
#   attachment-stack.sh set-t1-t2 <T1> <T2>    commute T1 et T2 ensemble (une seule commande, un rechargement)
#   attachment-stack.sh set-t1-t2-t3 <T1> <T2> <T3>  commute T1, T2 et T3 ensemble (un rechargement)
#   attachment-stack.sh set-t4 <amont>         commute ATTACHMENT_T4_UPSTREAM (port de stockage de board)
#   attachment-stack.sh snapshot-t4            relève api, attachment, board, identity, web avant la passe A4
#   attachment-stack.sh unchanged-t4 <passe>   aucun de ces conteneurs recréé ni redémarré
#   attachment-stack.sh board-t4-calls <date>  board a bien appelé les trois chemins par web:8088, servis
#                                              en 200 par attachment (journal de l'écoute 8088 depuis <date>)
#   attachment-stack.sh outbox-t4              outbox « symfony-storage » de board : PENDING = 0, FAILED = 0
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
  set-t1-t2-t3)
    t1="$2"
    t2="$3"
    t3="$4"
    $COMPOSE exec -T web taskora-upstream set "ATTACHMENT_T1_UPSTREAM=$t1" "ATTACHMENT_T2_UPSTREAM=$t2" \
      "ATTACHMENT_T3_UPSTREAM=$t3" > /dev/null || fail "taskora-upstream set T1=$t1 T2=$t2 T3=$t3 refusé"
    expected="$(sed -e "s/^ATTACHMENT_T1_UPSTREAM=.*/ATTACHMENT_T1_UPSTREAM=$t1/" \
      -e "s/^ATTACHMENT_T2_UPSTREAM=.*/ATTACHMENT_T2_UPSTREAM=$t2/" \
      -e "s/^ATTACHMENT_T3_UPSTREAM=.*/ATTACHMENT_T3_UPSTREAM=$t3/" "$RUNNER_TEMP/upstreams.ref")"
    shown="$(upstreams)"
    [ "$shown" = "$expected" ] || fail "amonts inattendus après set T1=$t1 T2=$t2 T3=$t3 : $(tr '\n' ' ' <<< "$shown")"
    echo "ATTACHMENT_T1_UPSTREAM=$t1, ATTACHMENT_T2_UPSTREAM=$t2, ATTACHMENT_T3_UPSTREAM=$t3 ; autres amonts inchangés."
    unchanged "set T1=$t1 T2=$t2 T3=$t3"
    ;;
  set-t4)
    value="$2"
    $COMPOSE exec -T web taskora-upstream set "ATTACHMENT_T4_UPSTREAM=$value" > /dev/null \
      || fail "taskora-upstream set ATTACHMENT_T4_UPSTREAM=$value refusé"
    expected="$(sed "s/^ATTACHMENT_T4_UPSTREAM=.*/ATTACHMENT_T4_UPSTREAM=$value/" "$RUNNER_TEMP/upstreams.ref")"
    shown="$(upstreams)"
    [ "$shown" = "$expected" ] || fail "amonts inattendus après set $value : $(tr '\n' ' ' <<< "$shown")"
    echo "ATTACHMENT_T4_UPSTREAM=$value ; autres amonts inchangés."
    ;;
  snapshot-t4)
    for svc in api attachment board identity web; do
      state "$svc" > "$RUNNER_TEMP/$svc-state-t4.ref"
    done
    ;;
  unchanged-t4)
    for svc in api attachment board identity web; do
      [ "$(state "$svc")" = "$(cat "$RUNNER_TEMP/$svc-state-t4.ref")" ] \
        || fail "$svc recréé ou redémarré pendant la passe $2"
    done
    echo "api, attachment, board, identity et web inchangés après la passe $2."
    ;;
  board-t4-calls)
    since="$2"
    ips() { docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{"\n"}}{{end}}' "$($COMPOSE ps -q "$1")" | grep .; }
    board_ips="$(ips board)"
    attachment_ips="$(ips attachment)"
    logs="$(docker logs --since "$since" "$($COMPOSE ps -q web)" 2> /dev/null)"
    for path in '/internal/storage/inspect' '/internal/attachments/[0-9]+/thumbnail' '/internal/storage/release'; do
      found=
      for b in $board_ips; do
        for a in $attachment_ips; do
          line="^${b//./\\.} \[[^]]*\] \"POST $path HTTP/1\.[01]\" 200 [0-9]+ upstream=${a//./\\.}:8080/200 "
          if grep -qE -- "$line" <<< "$logs"; then found=1; fi
        done
      done
      [ -n "$found" ] || fail "aucun appel de board à $path par web:8088 servi en 200 par attachment (parcours de board absent ou en échec)"
      echo "board → web:8088 → attachment : $path en 200."
    done
    ;;
  outbox-t4)
    query="SELECT CONCAT(COALESCE(SUM(status='PENDING'),0),' ',COALESCE(SUM(status='FAILED'),0)) FROM board.outbox_message WHERE destination='symfony-storage'"
    deadline=$((SECONDS + 300))
    while :; do
      counts="$($COMPOSE exec -T database sh -c 'mariadb -uroot -p"$MARIADB_ROOT_PASSWORD" --batch --skip-column-names -e "$0"' "$query")"
      [ "$counts" != "0 0" ] || break
      [ "${counts#* }" = 0 ] || fail "outbox symfony-storage : « $counts » (PENDING FAILED), FAILED attendu à 0"
      [ "$SECONDS" -lt "$deadline" ] || fail "outbox symfony-storage : « $counts » (PENDING FAILED) après 5 min"
      sleep 5
    done
    echo "Outbox symfony-storage : PENDING = 0, FAILED = 0."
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
    fail "usage : attachment-stack.sh snapshot|unchanged|set-t1|set-t1-t2|set-t1-t2-t3|set-t4|snapshot-t4|unchanged-t4|board-t4-calls|outbox-t4|wait-healthy|wait-web|capture"
    ;;
esac
