#!/usr/bin/env bash
# Tests de taskora-upstream (phase 4, avis de Manuel §7.3 ; docs/ci/requests/backend.md AT3 point 6.1) :
#   (a) un fichier persistant d'une image antérieure (sans clés ATTACHMENT_*, BOARD_T1 sur board:8080)
#       est migré au démarrage : BOARD_T1 inchangé, ATTACHMENT_T1..T4 à api:80, même si l'environnement
#       de web dit autre chose ;
#   (b) un fichier où il manque une clé BOARD_* fait toujours échouer le démarrage, sans être modifié ;
#   (c) « set ATTACHMENT_T1_UPSTREAM=attachment:9999 » est refusé, sans rechargement ni écriture ;
#   (d) « set ATTACHMENT_T1_UPSTREAM=board:8080 » est refusé (liste fermée par famille), de même
#       que « set BOARD_T1_UPSTREAM=attachment:8080 » et une clé inconnue ;
#   (e) « set ATTACHMENT_T1_UPSTREAM=attachment:8080 » est accepté puis annulé (la clé fonctionne).
# Usage : taskora-upstream-migration.sh <image web> [préfixe des ressources jetables]
# Conteneurs et volumes jetables (préfixe), supprimés à la fin ; aucune pile compose, aucun réseau.
# « api » est résolu vers 127.0.0.1 pour « nginx -t » (proxy_pass statique de /api/).
set -euo pipefail

IMAGE="${1:?usage : $0 <image web> [préfixe]}"
PREFIX="${2:-taskora-upstream-test}-$$"
fail() {
  echo "ÉCHEC : $*" >&2
  exit 1
}
cleanup() {
  docker rm -f "$PREFIX-a" "$PREFIX-b" > /dev/null 2>&1 || true
  docker volume rm -f "$PREFIX-va" "$PREFIX-vb" > /dev/null 2>&1 || true
}
trap cleanup EXIT

HEADER='# Géré par taskora-upstream (frontend/docker/taskora-upstream). Ne pas modifier à la main :
# commuter par « docker compose exec web taskora-upstream set CLE=valeur ».'
# Fichier exactement tel que l'écrivait l'image antérieure (7 clés). Les « $ » sont des variables
# nginx, littérales ici.
# shellcheck disable=SC2016
old_file() {
  printf '%s\n' "$HEADER"
  printf 'map "" $upstream_identity { default "api:80"; }\n'
  printf 'map "" $identity_write_freeze { default "off"; }\n'
  printf 'map "" $upstream_board_t1 { default "%s"; }\n' "$1"
  printf 'map "" $upstream_board_t2 { default "api:80"; }\n'
  [ "${2:-}" = sans-t3 ] || printf 'map "" $upstream_board_t3 { default "api:80"; }\n'
  printf 'map "" $upstream_board_t4 { default "api:80"; }\n'
  printf 'map "" $upstream_board_t5 { default "api:80"; }\n'
}
seed() { # volume, contenu sur l'entrée standard
  docker volume create "$1" > /dev/null
  docker run --rm -i --network none -v "$1":/d --entrypoint sh "$IMAGE" -c 'cat > /d/upstreams.conf'
}
file_of() { docker run --rm --network none -v "$1":/d:ro --entrypoint cat "$IMAGE" /d/upstreams.conf; }
start() { # nom, volume
  docker run -d --name "$1" --network none --add-host api:127.0.0.1 \
    -e ATTACHMENT_T1_UPSTREAM=attachment:8080 -e BOARD_T1_UPSTREAM=api:80 \
    -v "$2":/etc/nginx/taskora-upstreams "$IMAGE" > /dev/null
}
running() { [ "$(docker inspect -f '{{.State.Running}}' "$1" 2> /dev/null)" = true ]; }
workers() { docker exec "$1" sh -c 'for p in /proc/[0-9]*; do [ "$(tr "\0" " " < $p/cmdline 2>/dev/null)" = "nginx: worker process " ] && echo ${p#/proc/}; done | sort | tr "\n" " "'; }

# ---------------------------------------------------------------- (a) migration
old_file board:8080 | seed "$PREFIX-va"
start "$PREFIX-a" "$PREFIX-va"
for _ in $(seq 1 50); do
  running "$PREFIX-a" && docker exec "$PREFIX-a" sh -c 'test -n "$(ls /proc/*/cmdline 2>/dev/null)"' && break
  sleep 0.2
done
sleep 2
running "$PREFIX-a" || {
  docker logs "$PREFIX-a" >&2 || true
  fail "(a) web n'a pas démarré sur un fichier d'image antérieure"
}
shown="$(docker exec "$PREFIX-a" taskora-upstream show | tr '\n' ' ')"
want="IDENTITY_UPSTREAM=api:80 IDENTITY_WRITE_FREEZE=off BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=api:80 BOARD_T3_UPSTREAM=api:80 BOARD_T4_UPSTREAM=api:80 BOARD_T5_UPSTREAM=api:80 ATTACHMENT_T1_UPSTREAM=api:80 ATTACHMENT_T2_UPSTREAM=api:80 ATTACHMENT_T3_UPSTREAM=api:80 ATTACHMENT_T4_UPSTREAM=api:80 "
[ "$shown" = "$want" ] || fail "(a) amonts après migration « $shown », attendu « $want »"
# Journaux lus d'abord (pas de « docker logs | grep -q » : SIGPIPE avec pipefail).
logs="$(docker logs "$PREFIX-a" 2>&1)"
grep -q "MIGRÉ" <<< "$logs" || fail "(a) WARN de migration absent des journaux"
grep -q "ATTACHMENT_T1_UPSTREAM=attachment:8080 (environnement) IGNORÉ" <<< "$logs" \
  || fail "(a) la valeur d'environnement d'ATTACHMENT_T1_UPSTREAM n'est pas signalée comme ignorée"
echo "(a) OK : fichier antérieur migré, BOARD_T1 conservé (board:8080), ATTACHMENT_T1..T4 = api:80 (environnement ignoré)."

# Redémarrage : le fichier migré est accepté tel quel (pas de seconde migration).
docker restart "$PREFIX-a" > /dev/null
sleep 2
running "$PREFIX-a" || fail "(a) web ne redémarre pas sur le fichier migré"
[ "$(docker exec "$PREFIX-a" taskora-upstream show | tr '\n' ' ')" = "$want" ] || fail "(a) amonts changés après redémarrage"
logs="$(docker logs "$PREFIX-a" 2>&1)"
[ "$(grep -c "MIGRÉ" <<< "$logs")" = 1 ] || fail "(a) seconde migration au redémarrage"
echo "(a) OK : redémarrage sans nouvelle migration."

# ---------------------------------------------------------------- (c), (d), (e) commutation
refused() { # libellé, arguments de set
  label="$1"
  shift
  before_file="$(docker exec "$PREFIX-a" cat /etc/nginx/taskora-upstreams/upstreams.conf)"
  before_workers="$(workers "$PREFIX-a")"
  if docker exec "$PREFIX-a" taskora-upstream set "$@" > /dev/null 2>&1; then
    fail "$label : « set $* » accepté"
  fi
  [ "$(docker exec "$PREFIX-a" cat /etc/nginx/taskora-upstreams/upstreams.conf)" = "$before_file" ] || fail "$label : fichier modifié"
  sleep 0.5
  [ "$(workers "$PREFIX-a")" = "$before_workers" ] || fail "$label : nginx rechargé"
  echo "$label OK : « set $* » refusé, sans écriture ni rechargement."
}
refused "(c)" ATTACHMENT_T1_UPSTREAM=attachment:9999
refused "(d)" ATTACHMENT_T1_UPSTREAM=board:8080
refused "(d)" ATTACHMENT_T4_UPSTREAM=identity:8080
refused "(d)" BOARD_T1_UPSTREAM=attachment:8080
refused "(d)" ATTACHMENT_T5_UPSTREAM=api:80
docker exec "$PREFIX-a" taskora-upstream set ATTACHMENT_T1_UPSTREAM=attachment:8080 > /dev/null \
  || fail "(e) set ATTACHMENT_T1_UPSTREAM=attachment:8080 refusé"
grep -qx 'ATTACHMENT_T1_UPSTREAM=attachment:8080' <<< "$(docker exec "$PREFIX-a" taskora-upstream show)" || fail "(e) valeur non appliquée"
docker exec "$PREFIX-a" taskora-upstream set ATTACHMENT_T1_UPSTREAM=api:80 > /dev/null || fail "(e) retour à api:80 refusé"
echo "(e) OK : ATTACHMENT_T1_UPSTREAM commuté vers attachment:8080 puis rendu à api:80."

# ---------------------------------------------------------------- (b) clé BOARD manquante
old_file api:80 sans-t3 | seed "$PREFIX-vb"
before="$(file_of "$PREFIX-vb")"
start "$PREFIX-b" "$PREFIX-vb"
for _ in $(seq 1 50); do
  running "$PREFIX-b" || break
  sleep 0.2
done
if running "$PREFIX-b"; then
  fail "(b) web démarre alors qu'une clé BOARD manque"
fi
logs="$(docker logs "$PREFIX-b" 2>&1)"
grep -q "BOARD_T3_UPSTREAM absente ou invalide" <<< "$logs" || fail "(b) message d'erreur attendu absent"
[ "$(file_of "$PREFIX-vb")" = "$before" ] || fail "(b) fichier modifié malgré le refus"
echo "(b) OK : clé BOARD manquante, démarrage refusé, fichier intact."

echo "taskora-upstream : tests (a) à (e) réussis."
