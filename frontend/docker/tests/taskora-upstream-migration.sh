#!/usr/bin/env bash
# Tests de taskora-upstream (phase 4, avis de Manuel §7.3 ; docs/ci/requests/backend.md AT3 point 6.1) :
#   (a) un fichier persistant d'une image antérieure (sans clés ATTACHMENT_*, BOARD_T1 sur board:8080)
#       est migré au démarrage : BOARD_T1 inchangé, ATTACHMENT_T1..T4 à api:80, même si l'environnement
#       de web dit autre chose ;
#   (b) un fichier où il manque une clé BOARD_* fait toujours échouer le démarrage, sans être modifié ;
#   (c) « set ATTACHMENT_T1_UPSTREAM=attachment:9999 » est refusé, sans rechargement ni écriture ;
#   (d) « set ATTACHMENT_T1_UPSTREAM=board:8080 » est refusé (liste fermée par famille), de même
#       que « set BOARD_T1_UPSTREAM=attachment:8080 » et une clé inconnue ;
#   (e) « set ATTACHMENT_T1_UPSTREAM=attachment:8080 » est accepté puis annulé (la clé fonctionne) ;
#   (f) (T5, D-T5-1 = b) un fichier à 11 clés (image antérieure à TRASH_PURGE_OWNER) est migré, la clé
#       étant DÉDUITE de BOARD_T5_UPSTREAM (api, puis board), jamais de l'environnement ;
#   (g) la route T5 seule, le propriétaire de la purge seul incohérent, et une valeur hors liste sont
#       refusés, sans écriture ni rechargement ;
#   (h) les deux clés ensemble sont acceptées (aller et retour) ; « none » est accepté dans les deux états ;
#   (i) volume neuf avec TRASH_PURGE_OWNER=board et BOARD_T5_UPSTREAM=api:80 dans l'environnement :
#       web ne démarre pas ;
#   (j) (phase 5) un fichier à 12 clés (image antérieure à NOTIFICATION_*) est migré : clés
#       NOTIFICATION_T1..T3 à api:80 (jamais depuis l'environnement), TRASH_PURGE_OWNER conservé ;
#   (k) les clés NOTIFICATION_* n'acceptent que api:80 ou notification:8080 (et inversement
#       « notification:8080 » est refusé aux autres familles) ; aller et retour accepté.
#   (l) (SC-GW-015) un fichier à 17 clés (image antérieure à G1) est migré : API_GATEWAY_UPSTREAM=legacy et
#       GATEWAY_LOGIN_LIMIT=off, jamais depuis l'environnement ; les valeurs commutées sont conservées ;
#   (m) (SC-GW-015) un fichier où il ne manque que GATEWAY_LOGIN_LIMIT est complété à « off » sans toucher
#       à API_GATEWAY_UPSTREAM=gateway:8080, gateway absente (le contrôle de santé ne vaut que pour « set ») ;
#   (n) (SC-GW-015) volume neuf avec une valeur hors liste dans l'environnement : web ne démarre pas,
#       aucun fichier écrit.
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
  docker rm -f "$PREFIX-a" "$PREFIX-b" "$PREFIX-f" "$PREFIX-i" "$PREFIX-j" "$PREFIX-l" "$PREFIX-m" "$PREFIX-n" > /dev/null 2>&1 || true
  docker volume rm -f "$PREFIX-va" "$PREFIX-vb" "$PREFIX-vf" "$PREFIX-vg" "$PREFIX-vi" "$PREFIX-vj" "$PREFIX-vl" "$PREFIX-vm" "$PREFIX-vn" > /dev/null 2>&1 || true
}
trap cleanup EXIT

HEADER='# Géré par taskora-upstream (frontend/docker/taskora-upstream). Ne pas modifier à la main :
# commuter par « docker compose exec web taskora-upstream set CLE=valeur ».'
# Fichier exactement tel que l'écrivait l'image antérieure (7 clés ; 11 clés avec « attachment »). Les « $ » sont des variables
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
  printf 'map "" $upstream_board_t5 { default "%s"; }\n' "${3:-api:80}"
}
# Fichier de l'image précédente (11 clés, sans TRASH_PURGE_OWNER) : $1 = amont de T5.
# shellcheck disable=SC2016
file_11_keys() {
  old_file api:80 avec-t3 "$1"
  for n in 1 2 3 4; do printf 'map "" $upstream_attachment_t%s { default "api:80"; }\n' "$n"; done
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
want="IDENTITY_UPSTREAM=api:80 IDENTITY_WRITE_FREEZE=off BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=api:80 BOARD_T3_UPSTREAM=api:80 BOARD_T4_UPSTREAM=api:80 BOARD_T5_UPSTREAM=api:80 ATTACHMENT_T1_UPSTREAM=api:80 ATTACHMENT_T2_UPSTREAM=api:80 ATTACHMENT_T3_UPSTREAM=api:80 ATTACHMENT_T4_UPSTREAM=api:80 TRASH_PURGE_OWNER=api NOTIFICATION_T1_UPSTREAM=api:80 NOTIFICATION_T2_UPSTREAM=api:80 NOTIFICATION_T3_UPSTREAM=api:80 IMPORT_T1_UPSTREAM=api:80 IMPORT_T2_UPSTREAM=api:80 API_GATEWAY_UPSTREAM=legacy GATEWAY_LOGIN_LIMIT=off "
[ "$shown" = "$want" ] || fail "(a) amonts après migration « $shown », attendu « $want »"
# Journaux lus d'abord (pas de « docker logs | grep -q » : SIGPIPE avec pipefail).
logs="$(docker logs "$PREFIX-a" 2>&1)"
grep -q "MIGRÉ" <<< "$logs" || fail "(a) WARN de migration absent des journaux"
grep -q "ATTACHMENT_T1_UPSTREAM=attachment:8080 (environnement) IGNORÉ" <<< "$logs" \
  || fail "(a) la valeur d'environnement d'ATTACHMENT_T1_UPSTREAM n'est pas signalée comme ignorée"
echo "(a) OK : fichier antérieur migré, BOARD_T1 conservé (board:8080), ATTACHMENT_T1..T4 = api:80, TRASH_PURGE_OWNER=api (environnement ignoré)."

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

# ---------------------------------------------------------------- (k) famille NOTIFICATION
refused "(k)" NOTIFICATION_T1_UPSTREAM=notification:9999
refused "(k)" NOTIFICATION_T1_UPSTREAM=attachment:8080
refused "(k)" NOTIFICATION_T3_UPSTREAM=board:8080
refused "(k)" BOARD_T1_UPSTREAM=notification:8080
refused "(k)" ATTACHMENT_T1_UPSTREAM=notification:8080
refused "(k)" NOTIFICATION_T4_UPSTREAM=api:80
for n in 1 2 3; do
  docker exec "$PREFIX-a" taskora-upstream set "NOTIFICATION_T${n}_UPSTREAM=notification:8080" > /dev/null \
    || fail "(k) set NOTIFICATION_T${n}_UPSTREAM=notification:8080 refusé"
  grep -qx "NOTIFICATION_T${n}_UPSTREAM=notification:8080" <<< "$(docker exec "$PREFIX-a" taskora-upstream show)" \
    || fail "(k) NOTIFICATION_T${n}_UPSTREAM non appliquée"
  docker exec "$PREFIX-a" taskora-upstream set "NOTIFICATION_T${n}_UPSTREAM=api:80" > /dev/null \
    || fail "(k) retour de NOTIFICATION_T${n}_UPSTREAM à api:80 refusé"
done
echo "(k) OK : liste fermée de la famille NOTIFICATION ; T1 à T3 commutées puis rendues à api:80."

# ---------------------------------------------------------------- (g), (h) interrupteur de la purge (T5)
# « $PREFIX-a » porte BOARD_T5_UPSTREAM=api:80 et TRASH_PURGE_OWNER=api.
shown_has() { grep -qx "$1" <<< "$(docker exec "$PREFIX-a" taskora-upstream show)"; }
refused "(g)" BOARD_T5_UPSTREAM=board:8080
refused "(g)" TRASH_PURGE_OWNER=board
refused "(g)" TRASH_PURGE_OWNER=maybe
refused "(g)" BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=api
refused "(g)" BOARD_T5_UPSTREAM=api:80 TRASH_PURGE_OWNER=board
logs="$(docker exec "$PREFIX-a" sh -c 'taskora-upstream set TRASH_PURGE_OWNER=board 2>&1 || true')"
grep -q "commuter BOARD_T5_UPSTREAM et TRASH_PURGE_OWNER ensemble" <<< "$logs" || fail "(g) message de cohérence attendu absent"
docker exec "$PREFIX-a" taskora-upstream set BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board > /dev/null \
  || fail "(h) set des deux clés refusé"
shown_has BOARD_T5_UPSTREAM=board:8080 || fail "(h) route T5 non appliquée"
shown_has TRASH_PURGE_OWNER=board || fail "(h) purge non appliquée"
refused "(g)" BOARD_T5_UPSTREAM=api:80
refused "(g)" TRASH_PURGE_OWNER=api
docker exec "$PREFIX-a" taskora-upstream set TRASH_PURGE_OWNER=none > /dev/null || fail "(h) none refusé avec T5 sur board"
shown_has TRASH_PURGE_OWNER=none || fail "(h) none non appliqué (T5 sur board)"
docker exec "$PREFIX-a" taskora-upstream set TRASH_PURGE_OWNER=board > /dev/null || fail "(h) retour à board refusé"
docker exec "$PREFIX-a" taskora-upstream set BOARD_T5_UPSTREAM=api:80 TRASH_PURGE_OWNER=api > /dev/null \
  || fail "(h) retour aux deux clés refusé"
shown_has BOARD_T5_UPSTREAM=api:80 || fail "(h) retour de la route T5 non appliqué"
shown_has TRASH_PURGE_OWNER=api || fail "(h) retour de la purge non appliqué"
docker exec "$PREFIX-a" taskora-upstream set TRASH_PURGE_OWNER=none > /dev/null || fail "(h) none refusé avec T5 sur api"
shown_has TRASH_PURGE_OWNER=none || fail "(h) none non appliqué (T5 sur api)"
docker exec "$PREFIX-a" taskora-upstream set TRASH_PURGE_OWNER=api > /dev/null || fail "(h) retour à api refusé"
shown_has TRASH_PURGE_OWNER=api || fail "(h) api non rétabli"
echo "(g) OK : route T5 seule, purge seule et valeur hors liste refusées sans effet."
echo "(h) OK : les deux clés commutées ensemble (aller et retour) ; none accepté dans les deux états."

# ---------------------------------------------------------------- (f) migration depuis 11 clés
migrated() { # suffixe, amont T5, valeur attendue de TRASH_PURGE_OWNER, variable d'environnement parasite
  file_11_keys "$2" | seed "$PREFIX-v$1"
  docker run -d --name "$PREFIX-$1" --network none --add-host api:127.0.0.1 \
    -e TRASH_PURGE_OWNER="$4" -e BOARD_T5_UPSTREAM=api:80 \
    -v "$PREFIX-v$1":/etc/nginx/taskora-upstreams "$IMAGE" > /dev/null
  sleep 3
  running "$PREFIX-$1" || {
    docker logs "$PREFIX-$1" >&2 || true
    fail "(f) web n'a pas démarré sur un fichier à 11 clés (T5 $2)"
  }
  got="$(docker exec "$PREFIX-$1" taskora-upstream show | grep -x -e "BOARD_T5_UPSTREAM=.*" -e "TRASH_PURGE_OWNER=.*" | tr '\n' ' ')"
  [ "$got" = "BOARD_T5_UPSTREAM=$2 TRASH_PURGE_OWNER=$3 " ] || fail "(f) « $got » après migration (T5 $2), attendu TRASH_PURGE_OWNER=$3"
  logs="$(docker logs "$PREFIX-$1" 2>&1)"
  grep -q "MIGRÉ" <<< "$logs" || fail "(f) WARN de migration absent (T5 $2)"
  echo "(f) OK : fichier à 11 clés migré, BOARD_T5_UPSTREAM=$2 → TRASH_PURGE_OWNER=$3 (environnement « $4 » ignoré)."
}
migrated f api:80 api board
docker rm -f "$PREFIX-f" > /dev/null
migrated f board:8080 board api

# ---------------------------------------------------------------- (j) migration depuis 12 clés
# shellcheck disable=SC2016
{
  file_11_keys board:8080
  printf 'map "" $trash_purge_owner { default "none"; }\n'
} | seed "$PREFIX-vj"
docker run -d --name "$PREFIX-j" --network none --add-host api:127.0.0.1 \
  -e NOTIFICATION_T1_UPSTREAM=notification:8080 -e TRASH_PURGE_OWNER=api \
  -v "$PREFIX-vj":/etc/nginx/taskora-upstreams "$IMAGE" > /dev/null
sleep 3
running "$PREFIX-j" || {
  docker logs "$PREFIX-j" >&2 || true
  fail "(j) web n'a pas démarré sur un fichier à 12 clés"
}
got="$(docker exec "$PREFIX-j" taskora-upstream show | grep -x -e "BOARD_T5_UPSTREAM=.*" -e "TRASH_PURGE_OWNER=.*" -e "NOTIFICATION_.*" | tr '\n' ' ')"
want="BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=none NOTIFICATION_T1_UPSTREAM=api:80 NOTIFICATION_T2_UPSTREAM=api:80 NOTIFICATION_T3_UPSTREAM=api:80 "
[ "$got" = "$want" ] || fail "(j) « $got » après migration, attendu « $want »"
logs="$(docker logs "$PREFIX-j" 2>&1)"
grep -q "MIGRÉ" <<< "$logs" || fail "(j) WARN de migration absent"
grep -q "NOTIFICATION_T1_UPSTREAM=notification:8080 (environnement) IGNORÉ" <<< "$logs" \
  || fail "(j) la valeur d'environnement de NOTIFICATION_T1_UPSTREAM n'est pas signalée comme ignorée"
echo "(j) OK : fichier à 12 clés migré, NOTIFICATION_T1..T3 = api:80, valeurs existantes conservées."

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


# ---------------------------------------------------------------- (i) volume neuf incohérent
docker volume create "$PREFIX-vi" > /dev/null
docker run -d --name "$PREFIX-i" --network none --add-host api:127.0.0.1 \
  -e TRASH_PURGE_OWNER=board -e BOARD_T5_UPSTREAM=api:80 \
  -v "$PREFIX-vi":/etc/nginx/taskora-upstreams "$IMAGE" > /dev/null
for _ in $(seq 1 50); do
  running "$PREFIX-i" || break
  sleep 0.2
done
if running "$PREFIX-i"; then
  fail "(i) web démarre avec TRASH_PURGE_OWNER=board et BOARD_T5_UPSTREAM=api:80"
fi
logs="$(docker logs "$PREFIX-i" 2>&1)"
grep -q "commuter BOARD_T5_UPSTREAM et TRASH_PURGE_OWNER ensemble" <<< "$logs" || fail "(i) message de cohérence attendu absent"
[ -z "$(docker run --rm --network none -v "$PREFIX-vi":/d:ro --entrypoint ls "$IMAGE" /d)" ] || fail "(i) fichier écrit malgré le refus"
echo "(i) OK : volume neuf incohérent, démarrage refusé, aucun fichier écrit."

# ---------------------------------------------------------------- (l) SC-GW-015 : fichier antérieur à G1
# shellcheck disable=SC2016
file_17_keys() {
  file_11_keys board:8080
  printf 'map "" $trash_purge_owner { default "board"; }\n'
  printf 'map "" $upstream_notification_t1 { default "notification:8080"; }\n'
  printf 'map "" $upstream_notification_t2 { default "api:80"; }\n'
  printf 'map "" $upstream_notification_t3 { default "api:80"; }\n'
  printf 'map "" $upstream_import_t1 { default "import:8080"; }\n'
  printf 'map "" $upstream_import_t2 { default "api:80"; }\n'
}
file_17_keys | seed "$PREFIX-vl"
docker run -d --name "$PREFIX-l" --network none --add-host api:127.0.0.1 \
  -e API_GATEWAY_UPSTREAM=gateway:8080 -e GATEWAY_LOGIN_LIMIT=on \
  -v "$PREFIX-vl":/etc/nginx/taskora-upstreams "$IMAGE" > /dev/null
sleep 3
running "$PREFIX-l" || {
  docker logs "$PREFIX-l" >&2 || true
  fail "SC-GW-015 (l) web n'a pas démarré sur un fichier à 17 clés"
}
got="$(docker exec "$PREFIX-l" taskora-upstream show | grep -x -e "BOARD_T5_UPSTREAM=.*" -e "TRASH_PURGE_OWNER=.*" \
  -e "NOTIFICATION_T1_UPSTREAM=.*" -e "IMPORT_T1_UPSTREAM=.*" -e "API_GATEWAY_UPSTREAM=.*" -e "GATEWAY_LOGIN_LIMIT=.*" | tr '\n' ' ')"
want="BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board NOTIFICATION_T1_UPSTREAM=notification:8080 IMPORT_T1_UPSTREAM=import:8080 API_GATEWAY_UPSTREAM=legacy GATEWAY_LOGIN_LIMIT=off "
[ "$got" = "$want" ] || fail "SC-GW-015 (l) « $got » après migration, attendu « $want »"
migrated_file="$(file_of "$PREFIX-vl")"
# shellcheck disable=SC2016
grep -qxF 'map "" $upstream_api_gateway { default "legacy"; }' <<< "$migrated_file" || fail "SC-GW-015 (l) ligne \$upstream_api_gateway absente du fichier"
# shellcheck disable=SC2016
grep -qxF 'map "" $gateway_login_limit { default "off"; }' <<< "$migrated_file" || fail "SC-GW-015 (l) ligne \$gateway_login_limit absente du fichier"
logs="$(docker logs "$PREFIX-l" 2>&1)"
grep -q "MIGRÉ" <<< "$logs" || fail "SC-GW-015 (l) WARN de migration absent"
grep -q "API_GATEWAY_UPSTREAM=gateway:8080 (environnement) IGNORÉ" <<< "$logs" \
  || fail "SC-GW-015 (l) valeur d'environnement d'API_GATEWAY_UPSTREAM non signalée comme ignorée"
grep -q "GATEWAY_LOGIN_LIMIT=on (environnement) IGNORÉ" <<< "$logs" \
  || fail "SC-GW-015 (l) valeur d'environnement de GATEWAY_LOGIN_LIMIT non signalée comme ignorée"
docker restart "$PREFIX-l" > /dev/null
sleep 2
running "$PREFIX-l" || fail "SC-GW-015 (l) web ne redémarre pas sur le fichier migré"
logs="$(docker logs "$PREFIX-l" 2>&1)"
[ "$(grep -c "MIGRÉ" <<< "$logs")" = 1 ] || fail "SC-GW-015 (l) seconde migration au redémarrage"
[ "$(file_of "$PREFIX-vl")" = "$migrated_file" ] || fail "SC-GW-015 (l) fichier changé au redémarrage"
echo "SC-GW-015 (l) OK : fichier à 17 clés migré, API_GATEWAY_UPSTREAM=legacy et GATEWAY_LOGIN_LIMIT=off (environnement ignoré)."

# ---------------------------------------------------------------- (m) SC-GW-015 : seule GATEWAY_LOGIN_LIMIT manque
# shellcheck disable=SC2016
{
  file_17_keys
  printf 'map "" $upstream_api_gateway { default "gateway:8080"; }\n'
} | seed "$PREFIX-vm"
docker run -d --name "$PREFIX-m" --network none --add-host api:127.0.0.1 -e GATEWAY_LOGIN_LIMIT=on \
  -v "$PREFIX-vm":/etc/nginx/taskora-upstreams "$IMAGE" > /dev/null
sleep 3
running "$PREFIX-m" || {
  docker logs "$PREFIX-m" >&2 || true
  fail "SC-GW-015 (m) web n'a pas démarré (gateway:8080 au fichier, gateway absente)"
}
got="$(docker exec "$PREFIX-m" taskora-upstream show | grep -x -e "API_GATEWAY_UPSTREAM=.*" -e "GATEWAY_LOGIN_LIMIT=.*" | tr '\n' ' ')"
[ "$got" = "API_GATEWAY_UPSTREAM=gateway:8080 GATEWAY_LOGIN_LIMIT=off " ] || fail "SC-GW-015 (m) « $got » après migration"
echo "SC-GW-015 (m) OK : GATEWAY_LOGIN_LIMIT ajoutée à off, API_GATEWAY_UPSTREAM=gateway:8080 conservée."

# ---------------------------------------------------------------- (n) SC-GW-015 : volume neuf, valeur hors liste
for bad in API_GATEWAY_UPSTREAM=api:80 GATEWAY_LOGIN_LIMIT=true; do
  docker rm -f "$PREFIX-n" > /dev/null 2>&1 || true
  docker volume rm -f "$PREFIX-vn" > /dev/null 2>&1 || true
  docker volume create "$PREFIX-vn" > /dev/null
  docker run -d --name "$PREFIX-n" --network none --add-host api:127.0.0.1 -e "$bad" \
    -v "$PREFIX-vn":/etc/nginx/taskora-upstreams "$IMAGE" > /dev/null
  for _ in $(seq 1 50); do
    running "$PREFIX-n" || break
    sleep 0.2
  done
  if running "$PREFIX-n"; then
    fail "SC-GW-015 (n) web démarre avec $bad"
  fi
  [ -z "$(docker run --rm --network none -v "$PREFIX-vn":/d:ro --entrypoint ls "$IMAGE" /d)" ] || fail "SC-GW-015 (n) fichier écrit malgré $bad"
done
echo "SC-GW-015 (n) OK : valeurs initiales hors liste refusées, aucun fichier écrit."

echo "taskora-upstream : tests (a) à (n) réussis."
