#!/usr/bin/env bash
# Tests de taskora-upstream après le retrait de Symfony (phase 8, lot R3, D2 ; SC-RETRAIT-011). Les clés,
# leur ordre et le format du fichier ne changent pas ; seuls le service Java de chaque famille, board | none
# (purge) et legacy | gateway:8080 sont admis. « api:80 » et « api » sont refusés.
#   statique  aucun « api:80 » dans nginx.conf ni dans le Dockerfile ; ENV égal aux défauts ;
#   neuf      volume neuf : services Java, gateway:8080, purge board ;
#   neufenv   volume neuf : api:80 (chaque clé) et api refusés, message avec la correction, rien d'écrit ;
#   fromenv   « init --from-env » : même refus, fichier intact ;
#   set       « set » : même refus, sans écriture ni rechargement ;
#   listes    (c, d, k) listes fermées par famille ; (e, h) valeurs admises, purge board et none ;
#   anciens   fichier qui porte api:80 ou api : refus de démarrer, fichier intact, toutes les clés nommées
#             et la commande de réparation ; « show » et « set » refusent aussi ;
#   reparer   « init --replace-api » : migration explicite, rejouable, environnement jamais lu ;
#   refus     « init --replace-api » refusé (fichier absent ou invalide pour une autre raison) ;
#   option    « init » avec une option inconnue (faute de frappe) : refus, rien d'écrit ;
#   verrou    « init --replace-api » n'écrit rien tant que le verrou est pris ;
#   migration (a, f, j, l, m) fichier d'une image antérieure aux valeurs admises : clés ajoutées à leur
#             nouveau défaut ; (b) clé d'origine manquante : refus ;
#             le WARN qui ajoute API_GATEWAY_UPSTREAM (ici et « --replace-api ») nomme le secours « legacy » ;
#   prod      fichier de la production : repris sans réécriture (octets, inode, mtime), GATEWAY_LOGIN_LIMIT
#             off puis on, relu par le script de l'image précédente (831a1c3, retour du geste 3).
# Les cas vont tous au bout : la CI montre tous les échecs ensemble.
# Usage : taskora-upstream-migration.sh <image web> [préfixe des ressources jetables]
# Conteneurs et volumes jetables (préfixe), supprimés à la fin ; aucune pile compose, aucun réseau.
set -euo pipefail

IMAGE="${1:?usage : $0 <image web> [préfixe]}"
PREFIX="${2:-taskora-upstream-test}-$$"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
FRONTEND="$(cd "$HERE/../.." && pwd)"
fail() {
  echo "ÉCHEC : $*" >&2
  exit 1
}
RED=0
run_case() { # fonction et ses arguments, dans un sous-shell : un échec n'arrête pas les cas suivants
  local rc
  set +e
  (
    set -e
    "$@"
  )
  rc=$?
  set -e
  [ "$rc" = 0 ] || RED=$((RED + 1))
}

CONTAINERS="neuf neufenv set listes ancien reparer verrou migration prod"
VOLUMES="neuf neufenv fromenv set listes ancien reparer refus verrou option migration prod"
WORK=
cleanup() {
  local n
  for n in $CONTAINERS; do docker rm -f "$PREFIX-$n" > /dev/null 2>&1 || true; done
  for n in $VOLUMES; do docker volume rm -f "$PREFIX-v$n" > /dev/null 2>&1 || true; done
  if [ -n "$WORK" ]; then
    rm -f "$WORK/nginx-T"
    rmdir "$WORK" || true
  fi
}
trap cleanup EXIT
WORK="$(mktemp -d)"

# ---------------------------------------------------------------- valeurs et fichiers attendus
# Les 19 clés, dans l'ordre, à leur défaut : c'est aussi le contenu d'un volume neuf.
JAVA=(IDENTITY_UPSTREAM=identity:8080 IDENTITY_WRITE_FREEZE=off
  BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 BOARD_T3_UPSTREAM=board:8080
  BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080
  ATTACHMENT_T1_UPSTREAM=attachment:8080 ATTACHMENT_T2_UPSTREAM=attachment:8080
  ATTACHMENT_T3_UPSTREAM=attachment:8080 ATTACHMENT_T4_UPSTREAM=attachment:8080
  TRASH_PURGE_OWNER=board
  NOTIFICATION_T1_UPSTREAM=notification:8080 NOTIFICATION_T2_UPSTREAM=notification:8080
  NOTIFICATION_T3_UPSTREAM=notification:8080
  IMPORT_T1_UPSTREAM=import:8080 IMPORT_T2_UPSTREAM=import:8080
  API_GATEWAY_UPSTREAM=gateway:8080 GATEWAY_LOGIN_LIMIT=off)
UPSTREAM_KEYS="IDENTITY_UPSTREAM BOARD_T1_UPSTREAM BOARD_T2_UPSTREAM BOARD_T3_UPSTREAM BOARD_T4_UPSTREAM BOARD_T5_UPSTREAM ATTACHMENT_T1_UPSTREAM ATTACHMENT_T2_UPSTREAM ATTACHMENT_T3_UPSTREAM ATTACHMENT_T4_UPSTREAM NOTIFICATION_T1_UPSTREAM NOTIFICATION_T2_UPSTREAM NOTIFICATION_T3_UPSTREAM IMPORT_T1_UPSTREAM IMPORT_T2_UPSTREAM"

# Les 19 paires « CLE=valeur », les défauts remplacés par les paires données (la dernière l'emporte).
with() {
  local pair over out
  for pair in "${JAVA[@]}"; do
    out="$pair"
    for over in "$@"; do
      [ "${over%%=*}" != "${pair%%=*}" ] || out="$over"
    done
    echo "$out"
  done
}
# Fichier d'une ancienne installation Symfony : api:80 partout, purge api, legacy.
symfony() { # paires qui remplacent ces valeurs
  local key pairs
  pairs="TRASH_PURGE_OWNER=api API_GATEWAY_UPSTREAM=legacy"
  for key in $UPSTREAM_KEYS; do pairs="$pairs $key=api:80"; done
  # shellcheck disable=SC2086 # paires sans espace
  with $pairs "$@"
}
line() { with "$@" | tr '\n' ' '; } # sortie attendue de « show », sur une ligne
var_of() {
  case "$1" in
    IDENTITY_WRITE_FREEZE) echo identity_write_freeze ;;
    TRASH_PURGE_OWNER) echo trash_purge_owner ;;
    GATEWAY_LOGIN_LIMIT) echo gateway_login_limit ;;
    # IDENTITY_UPSTREAM → upstream_identity ; BOARD_T1_UPSTREAM → upstream_board_t1.
    *) echo "upstream_$(echo "${1%_UPSTREAM}" | tr '[:upper:]' '[:lower:]')" ;;
  esac
}
# Fichier exactement tel que l'écrit taskora-upstream, pour les paires données (dans cet ordre).
gen() {
  local pair
  printf '%s\n' '# Géré par taskora-upstream (frontend/docker/taskora-upstream). Ne pas modifier à la main :'
  printf '%s\n' '# commuter par « docker compose exec web taskora-upstream set CLE=valeur ».'
  for pair in "$@"; do
    printf 'map "" $%s { default "%s"; }\n' "$(var_of "${pair%%=*}")" "${pair#*=}"
  done
}
# gen des seules clés nommées (fichier d'une image antérieure), valeurs tirées des paires.
gen_only() { # "CLE1 CLE2 …" paires…
  local keys="$1" key pair picked=""
  shift
  for key in $keys; do
    for pair in "$@"; do
      [ "${pair%%=*}" != "$key" ] || picked="$picked $pair"
    done
  done
  # shellcheck disable=SC2086
  gen $picked
}
KEYS_7="IDENTITY_UPSTREAM IDENTITY_WRITE_FREEZE BOARD_T1_UPSTREAM BOARD_T2_UPSTREAM BOARD_T3_UPSTREAM BOARD_T4_UPSTREAM BOARD_T5_UPSTREAM"
KEYS_11="$KEYS_7 ATTACHMENT_T1_UPSTREAM ATTACHMENT_T2_UPSTREAM ATTACHMENT_T3_UPSTREAM ATTACHMENT_T4_UPSTREAM"
KEYS_12="$KEYS_11 TRASH_PURGE_OWNER"
KEYS_17="$KEYS_12 NOTIFICATION_T1_UPSTREAM NOTIFICATION_T2_UPSTREAM NOTIFICATION_T3_UPSTREAM IMPORT_T1_UPSTREAM IMPORT_T2_UPSTREAM"
KEYS_18="$KEYS_17 API_GATEWAY_UPSTREAM"

# Environnement d'un compose d'avant R4 : tout vise encore Symfony.
HOSTILE=(-e TRASH_PURGE_OWNER=api -e API_GATEWAY_UPSTREAM=legacy -e IDENTITY_WRITE_FREEZE=on -e GATEWAY_LOGIN_LIMIT=on)
for key in $UPSTREAM_KEYS; do HOSTILE+=(-e "$key=api:80"); done

# ---------------------------------------------------------------- docker
# Volume vide. Docker refuse de supprimer un volume qu'un conteneur référence encore, même arrêté : ces
# conteneurs sont supprimés d'abord, sinon l'ancien fichier resterait et « create » ne ferait rien.
new_volume() {
  local id held
  held="$(docker ps -aq --filter "volume=$1")" || fail "conteneurs du volume $1 non listés"
  for id in $held; do
    docker rm -f "$id" > /dev/null || fail "conteneur $id du volume $1 non supprimé"
  done
  docker volume rm -f "$1" > /dev/null || fail "volume $1 non supprimé"
  docker volume create "$1" > /dev/null
}
# Fichier posé sur un volume neuf, daté du 01/01/2020 : toute réécriture change sa date.
seed() { # volume, contenu sur l'entrée standard
  new_volume "$1"
  docker run --rm -i --network none -v "$1":/d --entrypoint sh "$IMAGE" \
    -c 'cat > /d/upstreams.conf && touch -t 202001010000.00 /d/upstreams.conf'
}
file_of() { docker run --rm --network none -v "$1":/d:ro --entrypoint cat "$IMAGE" /d/upstreams.conf; }
# inode, mtime, taille et empreinte.
stamp() {
  docker run --rm --network none -v "$1":/d:ro --entrypoint sh "$IMAGE" \
    -c 'stat -c "%i %Y %s" /d/upstreams.conf && sha256sum < /d/upstreams.conf'
}
empty_volume() {
  [ -z "$(docker run --rm --network none -v "$1":/d:ro --entrypoint ls "$IMAGE" /d)" ]
}
# Commande ponctuelle sur le volume, comme « docker compose run --rm --entrypoint taskora-upstream web … ».
# volume, puis options « -e » de docker, puis « -- », puis les arguments. Sortie : OUT ; code : RC.
one_off() {
  local volume="$1" env=()
  shift
  while [ "$1" != -- ]; do
    env+=("$1")
    shift
  done
  shift
  RC=0
  OUT="$(docker run --rm --network none ${env[@]+"${env[@]}"} -v "$volume":/etc/nginx/taskora-upstreams \
    --entrypoint taskora-upstream "$IMAGE" "$@" 2>&1)" || RC=$?
}
running() { [ "$(docker inspect -f '{{.State.Running}}' "$1" 2> /dev/null)" = true ]; }
up() { # nom, volume, options « -e »
  local name="$1" volume="$2"
  shift 2
  docker rm -f "$name" > /dev/null 2>&1 || true
  docker run -d --name "$name" --network none "$@" -v "$volume":/etc/nginx/taskora-upstreams "$IMAGE" > /dev/null
}
serves() { # attend que nginx réponde
  local n
  for n in $(seq 1 50); do
    running "$1" || break
    docker exec "$1" wget -q -O /dev/null http://127.0.0.1/ 2> /dev/null && return 0
    sleep 0.2
  done
  docker logs "$1" >&2 || true
  return 1
}
exits() { # attend l'arrêt
  local n
  for n in $(seq 1 50); do
    running "$1" || return 0
    sleep 0.2
  done
  return 1
}
shown() { docker exec "$1" taskora-upstream show | tr '\n' ' '; }
workers() { docker exec "$1" sh -c 'for p in /proc/[0-9]*; do [ "$(tr "\0" " " < $p/cmdline 2>/dev/null)" = "nginx: worker process " ] && echo ${p#/proc/}; done | sort | tr "\n" " "'; }
loaded_by_nginx() { # conteneur : « nginx -T » contient le fichier du volume, ligne pour ligne
  docker exec "$1" nginx -T > "$WORK/nginx-T" 2> /dev/null || return 1
  [ "$(awk '/^# configuration file / { on = ($4 == "/etc/nginx/taskora-upstreams/upstreams.conf:"); next } on' "$WORK/nginx-T")" \
    = "$(docker exec "$1" cat /etc/nginx/taskora-upstreams/upstreams.conf)" ]
}
has() { # texte, extrait attendu, libellé
  case "$1" in
    *"$2"*) ;;
    *) fail "$3 : « $2 » absent de : $1" ;;
  esac
}
# Refus d'une ancienne valeur : la clé fautive, sa correction, et la raison.
names_correction() { # sortie, clé, libellé
  local bad good="" pair
  if [ "$2" = TRASH_PURGE_OWNER ]; then bad=api; else bad=api:80; fi
  for pair in "${JAVA[@]}"; do
    [ "${pair%%=*}" != "$2" ] || good="${pair#*=}"
  done
  has "$1" "$2=$bad" "$3"
  has "$1" "$2=$good" "$3"
  has "$1" Symfony "$3"
}

# Un WARN qui ajoute API_GATEWAY_UPSTREAM=gateway:8080 donne la commande du secours.
FALLBACK="taskora-upstream set API_GATEWAY_UPSTREAM=legacy"
names_fallback() { # sortie, libellé
  grep -q "WARN.*$FALLBACK" <<< "$1" || fail "$2 : aucun WARN ne nomme « $FALLBACK » : $1"
}
lacks_gateway_key() { # volume
  local content
  content="$(file_of "$1")" || fail "fichier d'amonts illisible sur $1"
  case "$content" in
    *upstream_api_gateway*) return 1 ;;
  esac
}

# ---------------------------------------------------------------- scripts d'images antérieures
# Copies exactes de « git show <commit>:frontend/docker/taskora-upstream ». Le checkout de CI est
# superficiel : l'empreinte remplace « git ». 831a1c3 : image « web » précédente (19 clés, retour du
# geste 3). a2b018a : image à 15 clés, seulement pour ÉCRIRE de vrais fichiers anciens.
OLD_831="$HERE/fixtures/taskora-upstream-831a1c3"
OLD_A2B="$HERE/fixtures/taskora-upstream-a2b018a"
fixture() { # fichier, empreinte
  local sum
  if command -v sha256sum > /dev/null 2>&1; then
    sum="$(sha256sum "$1")" || fail "fixture $1 illisible"
  else
    sum="$(shasum -a 256 "$1")" || fail "fixture $1 illisible"
  fi
  [ "${sum%% *}" = "$2" ] || fail "fixture $1 modifiée (sha256 ${sum%% *})"
}
fixture "$OLD_831" 0238f6ebb9ef925e4ea005a77990e3653b01307dc03c3c7c46c426d515415317
fixture "$OLD_A2B" 5521e08de7c3610dbdc8d5868caa53e7a6500850fe1b547a86686e041ff3e360
OLD_ENV=()
old_script() { # script, volume, commande ; options « -e » dans OLD_ENV
  docker run --rm --network none ${OLD_ENV[@]+"${OLD_ENV[@]}"} -v "$2":/etc/nginx/taskora-upstreams \
    -v "$1":/ancien:ro --entrypoint sh "$IMAGE" /ancien "$3"
}
# Fichier à 15 clés écrit par a2b018a : volume, paires (les 19 ; les quatre inconnues sont ignorées).
written_by_a2b018a() {
  local volume="$1" pair out
  shift
  OLD_ENV=()
  for pair in "$@"; do OLD_ENV+=(-e "$pair"); done
  new_volume "$volume"
  out="$(old_script "$OLD_A2B" "$volume" init 2>&1)" || fail "a2b018a n'écrit pas le fichier : $out"
  docker run --rm --network none -v "$volume":/d --entrypoint touch "$IMAGE" -t 202001010000.00 /d/upstreams.conf
}
read_by_831a1c3() { # volume, attendu sur une ligne, libellé
  local before got
  before="$(stamp "$1")"
  OLD_ENV=("${HOSTILE[@]}")
  old_script "$OLD_831" "$1" init > /dev/null 2>&1 || fail "$3 : l'image précédente (831a1c3) refuse le fichier"
  got="$(old_script "$OLD_831" "$1" show | tr '\n' ' ')"
  [ "$got" = "$2" ] || fail "$3 : 831a1c3 lit « $got », attendu « $2 »"
  [ "$(stamp "$1")" = "$before" ] || fail "$3 : 831a1c3 a réécrit le fichier"
}

# ---------------------------------------------------------------- statique
case_static() {
  local pair env expected n=0
  if grep -n 'api:80' "$FRONTEND/nginx.conf" >&2; then
    fail "SC-RETRAIT-011 : « api:80 » reste dans nginx.conf"
  fi
  if grep -n 'api:80' "$FRONTEND/Dockerfile" >&2; then
    fail "SC-RETRAIT-011 : « api:80 » reste dans le Dockerfile"
  fi
  # Instruction ENV du Dockerfile, continuations comprises : une paire par ligne.
  env="$(awk '/^ENV /{ on = 1 } on { print; if ($0 !~ /\\$/) on = 0 }' "$FRONTEND/Dockerfile" \
    | sed -e 's/^ENV //' -e 's/\\$//' | tr -s ' ' '\n')"
  expected="$(with)"
  while read -r pair; do
    [ -n "$pair" ] || continue
    n=$((n + 1))
    grep -qxF -- "$pair" <<< "$expected" || fail "SC-RETRAIT-011 : ENV du Dockerfile « $pair » différent du défaut"
  done <<< "$env"
  [ "$n" -ge 1 ] || fail "statique : instruction ENV introuvable ou vide"
  echo "statique OK : aucun « api:80 » dans nginx.conf ni dans le Dockerfile ; ENV aux défauts."
}

# ---------------------------------------------------------------- volume neuf
case_fresh() {
  local name="$PREFIX-neuf" volume="$PREFIX-vneuf" logs
  new_volume "$volume"
  up "$name" "$volume"
  serves "$name" || fail "SC-RETRAIT-011 volume neuf : web ne démarre pas"
  [ "$(shown "$name")" = "$(line)" ] || fail "SC-RETRAIT-011 volume neuf : « $(shown "$name")», attendu « $(line)»"
  # shellcheck disable=SC2046 # paires sans espace
  [ "$(file_of "$volume")" = "$(gen $(with))" ] || fail "SC-RETRAIT-011 volume neuf : fichier différent de l'attendu"
  loaded_by_nginx "$name" || fail "volume neuf : nginx ne charge pas le fichier"
  logs="$(docker logs "$name" 2>&1)"
  has "$logs" "créé depuis l'ENVIRONNEMENT" "volume neuf"
  echo "neuf OK : services Java, gateway:8080, purge board."
}

case_fresh_env() {
  local volume="$PREFIX-vneufenv" name="$PREFIX-neufenv" key bad logs
  for key in $UPSTREAM_KEYS TRASH_PURGE_OWNER; do
    if [ "$key" = TRASH_PURGE_OWNER ]; then bad=api; else bad=api:80; fi
    new_volume "$volume"
    one_off "$volume" -e "$key=$bad" -- init
    [ "$RC" != 0 ] || fail "SC-RETRAIT-011 volume neuf : $key=$bad (environnement) accepté"
    names_correction "$OUT" "$key" "SC-RETRAIT-011 volume neuf"
    empty_volume "$volume" || fail "SC-RETRAIT-011 volume neuf : fichier écrit malgré $key=$bad"
  done
  for bad in API_GATEWAY_UPSTREAM=api:80 GATEWAY_LOGIN_LIMIT=true IDENTITY_UPSTREAM=board:8080; do
    new_volume "$volume"
    one_off "$volume" -e "$bad" -- init
    [ "$RC" != 0 ] || fail "SC-GW-015 (n) volume neuf : $bad accepté"
    empty_volume "$volume" || fail "SC-GW-015 (n) volume neuf : fichier écrit malgré $bad"
  done
  new_volume "$volume"
  up "$name" "$volume" -e BOARD_T1_UPSTREAM=api:80
  exits "$name" || fail "SC-RETRAIT-011 : web démarre avec BOARD_T1_UPSTREAM=api:80 sur un volume neuf"
  logs="$(docker logs "$name" 2>&1)"
  names_correction "$logs" BOARD_T1_UPSTREAM "SC-RETRAIT-011 démarrage"
  empty_volume "$volume" || fail "SC-RETRAIT-011 démarrage : fichier écrit"
  # Valeurs admises autres que les défauts.
  new_volume "$volume"
  one_off "$volume" -e API_GATEWAY_UPSTREAM=legacy -e TRASH_PURGE_OWNER=none -e IDENTITY_WRITE_FREEZE=on \
    -e GATEWAY_LOGIN_LIMIT=on -- init
  [ "$RC" = 0 ] || fail "volume neuf : legacy, none, on refusés : $OUT"
  # shellcheck disable=SC2046
  [ "$(file_of "$volume")" = "$(gen $(with API_GATEWAY_UPSTREAM=legacy TRASH_PURGE_OWNER=none IDENTITY_WRITE_FREEZE=on \
    GATEWAY_LOGIN_LIMIT=on))" ] || fail "volume neuf : valeurs de l'environnement non écrites"
  echo "neufenv OK : api:80 et api refusés clé par clé, rien d'écrit ; legacy, none et on admis."
}

case_from_env() {
  local volume="$PREFIX-vfromenv" before
  # shellcheck disable=SC2046
  gen $(with) | seed "$volume"
  before="$(stamp "$volume")"
  one_off "$volume" -e BOARD_T2_UPSTREAM=api:80 -- init --from-env
  [ "$RC" != 0 ] || fail "SC-RETRAIT-011 : « init --from-env » accepte BOARD_T2_UPSTREAM=api:80"
  names_correction "$OUT" BOARD_T2_UPSTREAM "SC-RETRAIT-011 init --from-env"
  [ "$(stamp "$volume")" = "$before" ] || fail "SC-RETRAIT-011 init --from-env : fichier modifié"
  one_off "$volume" -e TRASH_PURGE_OWNER=api -- init --from-env
  [ "$RC" != 0 ] || fail "SC-RETRAIT-011 : « init --from-env » accepte TRASH_PURGE_OWNER=api"
  names_correction "$OUT" TRASH_PURGE_OWNER "SC-RETRAIT-011 init --from-env"
  one_off "$volume" -e API_GATEWAY_UPSTREAM=legacy -- init --from-env
  [ "$RC" = 0 ] || fail "init --from-env : legacy refusé : $OUT"
  # shellcheck disable=SC2046
  [ "$(file_of "$volume")" = "$(gen $(with API_GATEWAY_UPSTREAM=legacy))" ] || fail "init --from-env : fichier inattendu"
  echo "fromenv OK."
}

# ---------------------------------------------------------------- « set »
refused_set() { # libellé, arguments de set ; sortie dans OUT ; conteneur $name
  local label="$1" before_file before_workers rc=0
  shift
  before_file="$(docker exec "$name" cat /etc/nginx/taskora-upstreams/upstreams.conf)"
  before_workers="$(workers "$name")"
  OUT="$(docker exec "$name" taskora-upstream set "$@" 2>&1)" || rc=$?
  [ "$rc" != 0 ] || fail "$label : « set $* » accepté"
  [ "$(docker exec "$name" cat /etc/nginx/taskora-upstreams/upstreams.conf)" = "$before_file" ] \
    || fail "$label : « set $* » refusé mais fichier modifié"
  sleep 0.3
  [ "$(workers "$name")" = "$before_workers" ] || fail "$label : « set $* » refusé mais nginx rechargé"
}

case_set_api() {
  local name="$PREFIX-set" volume="$PREFIX-vset" key bad
  new_volume "$volume"
  up "$name" "$volume"
  serves "$name" || fail "set : web ne démarre pas"
  for key in $UPSTREAM_KEYS TRASH_PURGE_OWNER; do
    if [ "$key" = TRASH_PURGE_OWNER ]; then bad=api; else bad=api:80; fi
    refused_set "SC-RETRAIT-011" "$key=$bad"
    names_correction "$OUT" "$key" "SC-RETRAIT-011 set"
  done
  refused_set "SC-RETRAIT-011, avec une autre clé" GATEWAY_LOGIN_LIMIT=on BOARD_T1_UPSTREAM=api:80
  echo "set OK : api:80 et api refusés avec la correction, sans écriture ni rechargement."
}

case_lists() {
  local name="$PREFIX-listes" volume="$PREFIX-vlistes" arg pair
  new_volume "$volume"
  up "$name" "$volume"
  serves "$name" || fail "listes : web ne démarre pas"
  for arg in ATTACHMENT_T1_UPSTREAM=attachment:9999 ATTACHMENT_T1_UPSTREAM=board:8080 \
    ATTACHMENT_T4_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=attachment:8080 ATTACHMENT_T5_UPSTREAM=attachment:8080 \
    NOTIFICATION_T1_UPSTREAM=notification:9999 NOTIFICATION_T1_UPSTREAM=attachment:8080 \
    NOTIFICATION_T3_UPSTREAM=board:8080 BOARD_T1_UPSTREAM=notification:8080 NOTIFICATION_T4_UPSTREAM=notification:8080 \
    IMPORT_T1_UPSTREAM=board:8080 IMPORT_T2_UPSTREAM=import:9999 IDENTITY_UPSTREAM=gateway:8080 \
    TRASH_PURGE_OWNER=maybe API_GATEWAY_UPSTREAM=api:80 API_GATEWAY_UPSTREAM=board:8080; do
    refused_set "(c, d, k) liste fermée" "$arg"
  done
  # Chaque clé accepte son service (déjà en place : aucun changement).
  # shellcheck disable=SC2046
  docker exec "$name" taskora-upstream set $(with) > /dev/null || fail "(e) « set » des défauts refusé"
  for pair in TRASH_PURGE_OWNER=none TRASH_PURGE_OWNER=board API_GATEWAY_UPSTREAM=legacy IDENTITY_WRITE_FREEZE=on \
    IDENTITY_WRITE_FREEZE=off GATEWAY_LOGIN_LIMIT=on GATEWAY_LOGIN_LIMIT=off; do
    docker exec "$name" taskora-upstream set "$pair" > /dev/null || fail "(e, h) « set $pair » refusé"
    grep -qx "$pair" <<< "$(docker exec "$name" taskora-upstream show)" || fail "(e, h) « $pair » non appliquée"
  done
  echo "listes OK : familles fermées ; purge board et none, legacy, gel et limite admis."
}

# ---------------------------------------------------------------- anciens fichiers : refus de démarrer
refused_start() { # libellé, clés fautives ; fichier déjà posé sur $PREFIX-vancien
  local label="$1" name="$PREFIX-ancien" volume="$PREFIX-vancien" before logs key
  shift
  before="$(stamp "$volume")"
  up "$name" "$volume"
  exits "$name" || fail "SC-RETRAIT-011 $label : web démarre sur un fichier qui porte api:80 ou api"
  [ "$(docker inspect -f '{{.State.ExitCode}}' "$name")" != 0 ] || fail "SC-RETRAIT-011 $label : code de sortie 0"
  logs="$(docker logs "$name" 2>&1)"
  for key in "$@"; do names_correction "$logs" "$key" "SC-RETRAIT-011 $label"; done
  has "$logs" "docker compose run --rm --no-deps --entrypoint taskora-upstream web init --replace-api" \
    "SC-RETRAIT-011 $label"
  if grep -q "MIGRÉ" <<< "$logs"; then fail "SC-RETRAIT-011 $label : migration au démarrage"; fi
  [ "$(stamp "$volume")" = "$before" ] || fail "SC-RETRAIT-011 $label : fichier modifié"
  one_off "$volume" -- show
  [ "$RC" != 0 ] || fail "SC-RETRAIT-011 $label : « show » accepte le fichier"
  one_off "$volume" -- set GATEWAY_LOGIN_LIMIT=on
  [ "$RC" != 0 ] || fail "SC-RETRAIT-011 $label : « set » accepte le fichier"
  [ "$(stamp "$volume")" = "$before" ] || fail "SC-RETRAIT-011 $label : fichier modifié par « show » ou « set »"
  echo "anciens OK ($label) : refus, fichier intact, clés et réparation nommées."
}
case_old_full() {
  # shellcheck disable=SC2046
  gen $(symfony) | seed "$PREFIX-vancien"
  # shellcheck disable=SC2086
  refused_start "19 clés à api:80 et api" $UPSTREAM_KEYS TRASH_PURGE_OWNER
}
case_old_one() {
  # shellcheck disable=SC2046
  gen $(with BOARD_T3_UPSTREAM=api:80) | seed "$PREFIX-vancien"
  refused_start "une seule clé" BOARD_T3_UPSTREAM
}
case_old_purge() {
  # shellcheck disable=SC2046
  gen $(with TRASH_PURGE_OWNER=api) | seed "$PREFIX-vancien"
  refused_start "purge seule" TRASH_PURGE_OWNER
}
case_old_15() { # vrai fichier de a2b018a : des clés manquent, mais la migration implicite ne le complète pas
  # shellcheck disable=SC2046
  written_by_a2b018a "$PREFIX-vancien" $(with ATTACHMENT_T1_UPSTREAM=api:80 NOTIFICATION_T3_UPSTREAM=api:80)
  refused_start "15 clés de a2b018a" ATTACHMENT_T1_UPSTREAM NOTIFICATION_T3_UPSTREAM
}

# ---------------------------------------------------------------- « api:080 », « api:0080 » : Symfony aussi
# Même règle que la gateway : l'hôte « api » avec un port qui vaut 80, quelle que soit son écriture.
refused_zero() { # libellé, valeur ; sortie attendue dans OUT
  has "$OUT" "BOARD_T1_UPSTREAM=$2 refusé : Symfony est retiré. Correction : BOARD_T1_UPSTREAM=board:8080" "$1"
}
case_leading_zeros() {
  local volume="$PREFIX-vreparer" bad before
  for bad in api:080 api:0080; do
    new_volume "$volume"
    one_off "$volume" -e "BOARD_T1_UPSTREAM=$bad" -- init
    [ "$RC" != 0 ] || fail "SC-RETRAIT-011 volume neuf : BOARD_T1_UPSTREAM=$bad accepté"
    refused_zero "SC-RETRAIT-011 volume neuf" "$bad"
    empty_volume "$volume" || fail "SC-RETRAIT-011 volume neuf : fichier écrit malgré $bad"
    # shellcheck disable=SC2046
    gen $(with "BOARD_T1_UPSTREAM=$bad") | seed "$volume"
    before="$(stamp "$volume")"
    one_off "$volume" -- show
    [ "$RC" != 0 ] || fail "SC-RETRAIT-011 : « show » accepte un fichier à $bad"
    refused_zero "SC-RETRAIT-011 ancien fichier" "$bad"
    has "$OUT" "init --replace-api" "SC-RETRAIT-011 ancien fichier à $bad"
    [ "$(stamp "$volume")" = "$before" ] || fail "SC-RETRAIT-011 : fichier à $bad modifié"
    one_off "$volume" -- init --replace-api
    [ "$RC" = 0 ] || fail "SC-RETRAIT-011 : « init --replace-api » ne répare pas $bad : $OUT"
    # shellcheck disable=SC2046
    [ "$(file_of "$volume")" = "$(gen $(with))" ] || fail "SC-RETRAIT-011 : fichier réparé inattendu ($bad)"
    one_off "$volume" -- set "BOARD_T1_UPSTREAM=$bad"
    [ "$RC" != 0 ] || fail "SC-RETRAIT-011 : « set » accepte $bad"
    refused_zero "SC-RETRAIT-011 set" "$bad"
  done
  # Un autre port sur « api » reste une valeur invalide ordinaire.
  one_off "$volume" -- set BOARD_T1_UPSTREAM=api:8000
  [ "$RC" != 0 ] || fail "liste fermée : BOARD_T1_UPSTREAM=api:8000 accepté"
  has "$OUT" "valeur invalide pour BOARD_T1_UPSTREAM" "liste fermée (api:8000)"
  echo "zeros OK : api:080 et api:0080 refusés comme api:80, et réparés."
}

# ---------------------------------------------------------------- « init --replace-api »
# Fichier à réparer déjà posé sur $PREFIX-vreparer : libellé, "clés remplacées", paires attendues.
repaired() {
  local label="$1" replaced="$2" volume="$PREFIX-vreparer" name="$PREFIX-reparer" key before logs added=
  shift 2
  if lacks_gateway_key "$volume"; then added=yes; fi
  one_off "$volume" "${HOSTILE[@]}" -e API_GATEWAY_UPSTREAM=gateway:8080 -- init --replace-api
  [ "$RC" = 0 ] || fail "SC-RETRAIT-011 $label : « init --replace-api » refusé : $OUT"
  # shellcheck disable=SC2046
  [ "$(file_of "$volume")" = "$(gen $(with "$@"))" ] \
    || fail "SC-RETRAIT-011 $label : fichier réparé inattendu : $(file_of "$volume" | tr '\n' ' ')"
  has "$OUT" WARN "SC-RETRAIT-011 $label"
  for key in $replaced; do has "$OUT" "$key" "SC-RETRAIT-011 $label (liste des changements)"; done
  [ -z "$added" ] || names_fallback "$OUT" "SC-RETRAIT-011 $label"
  before="$(stamp "$volume")"
  one_off "$volume" "${HOSTILE[@]}" -- init --replace-api
  [ "$RC" = 0 ] || fail "SC-RETRAIT-011 $label : rejeu refusé : $OUT"
  [ "$(stamp "$volume")" = "$before" ] || fail "SC-RETRAIT-011 $label : rejeu, fichier réécrit"
  up "$name" "$volume"
  serves "$name" || fail "SC-RETRAIT-011 $label : web ne démarre pas après réparation"
  [ "$(shown "$name")" = "$(line "$@")" ] || fail "SC-RETRAIT-011 $label : « $(shown "$name")», attendu « $(line "$@")»"
  logs="$(docker logs "$name" 2>&1)"
  if grep -q "MIGRÉ" <<< "$logs"; then fail "SC-RETRAIT-011 $label : seconde migration au démarrage"; fi
  docker rm -f "$name" > /dev/null
  read_by_831a1c3 "$volume" "$(line "$@")" "SC-RETRAIT-011 $label"
  echo "reparer OK ($label)."
}
case_repair_full() {
  # shellcheck disable=SC2046
  gen $(symfony) | seed "$PREFIX-vreparer"
  repaired "installation Symfony, legacy gardé" "$UPSTREAM_KEYS TRASH_PURGE_OWNER" API_GATEWAY_UPSTREAM=legacy
}
case_repair_kept() {
  local keep=(IDENTITY_WRITE_FREEZE=on TRASH_PURGE_OWNER=none API_GATEWAY_UPSTREAM=legacy GATEWAY_LOGIN_LIMIT=on)
  # shellcheck disable=SC2046
  gen $(symfony "${keep[@]}" BOARD_T1_UPSTREAM=board:8080) | seed "$PREFIX-vreparer"
  repaired "none, legacy, gel et limite gardés" "BOARD_T2_UPSTREAM IMPORT_T2_UPSTREAM" "${keep[@]}"
}
case_repair_purge() {
  # shellcheck disable=SC2046
  gen $(with TRASH_PURGE_OWNER=api) | seed "$PREFIX-vreparer"
  repaired "purge api seule" TRASH_PURGE_OWNER
}
case_repair_7() {
  # shellcheck disable=SC2046
  gen_only "$KEYS_7" $(symfony) | seed "$PREFIX-vreparer"
  # Clés d'origine réparées, clés absentes à leur défaut (gateway:8080), jamais depuis l'environnement.
  repaired "7 clés" "IDENTITY_UPSTREAM BOARD_T1_UPSTREAM"
}
case_repair_15() {
  # shellcheck disable=SC2046
  written_by_a2b018a "$PREFIX-vreparer" $(with ATTACHMENT_T1_UPSTREAM=api:80 NOTIFICATION_T3_UPSTREAM=api:80)
  repaired "15 clés de a2b018a" "ATTACHMENT_T1_UPSTREAM NOTIFICATION_T3_UPSTREAM"
}
case_repair_noop() {
  local volume="$PREFIX-vreparer" before
  # shellcheck disable=SC2046
  gen $(with API_GATEWAY_UPSTREAM=legacy TRASH_PURGE_OWNER=none) | seed "$volume"
  before="$(stamp "$volume")"
  one_off "$volume" "${HOSTILE[@]}" -- init --replace-api
  [ "$RC" = 0 ] || fail "SC-RETRAIT-011 fichier valide : « init --replace-api » refusé : $OUT"
  [ "$(stamp "$volume")" = "$before" ] || fail "SC-RETRAIT-011 fichier valide : réécrit"
  echo "reparer OK (fichier déjà valide : inchangé)."
}

# Fichier posé sur $PREFIX-vrefus : « init --replace-api » refuse et ne change rien.
refused_repair() {
  local label="$1" volume="$PREFIX-vrefus" before
  before="$(stamp "$volume")"
  one_off "$volume" -- init --replace-api
  [ "$RC" != 0 ] || fail "SC-RETRAIT-011 $label : « init --replace-api » accepté"
  [ "$(stamp "$volume")" = "$before" ] || fail "SC-RETRAIT-011 $label : fichier modifié malgré le refus"
  echo "refus OK ($label)."
}
case_refuse_absent() {
  local volume="$PREFIX-vrefus"
  new_volume "$volume"
  one_off "$volume" -- init --replace-api
  [ "$RC" != 0 ] || fail "SC-RETRAIT-011 fichier absent : « init --replace-api » accepté"
  if docker run --rm --network none -v "$volume":/d:ro --entrypoint test "$IMAGE" -e /d/upstreams.conf; then
    fail "SC-RETRAIT-011 fichier absent : fichier créé"
  fi
  echo "refus OK (fichier absent)."
}
case_refuse_added_line() {
  {
    # shellcheck disable=SC2046
    gen $(symfony)
    echo '# ligne ajoutée à la main'
  } | seed "$PREFIX-vrefus"
  refused_repair "ligne ajoutée"
}
case_refuse_missing_key() {
  # shellcheck disable=SC2046
  gen $(symfony) | grep -v upstream_board_t3 | seed "$PREFIX-vrefus"
  refused_repair "clé d'origine manquante"
}
case_refuse_other_value() {
  # shellcheck disable=SC2046
  gen $(symfony ATTACHMENT_T2_UPSTREAM=attachment:9999) | seed "$PREFIX-vrefus"
  refused_repair "autre valeur invalide"
}

case_lock() {
  local volume="$PREFIX-vverrou" holder="$PREFIX-verrou" before n
  # shellcheck disable=SC2046
  gen $(symfony) | seed "$volume"
  before="$(stamp "$volume")"
  docker run -d --name "$holder" --network none -v "$volume":/d --entrypoint sh "$IMAGE" \
    -c 'exec 9> /d/.lock; flock -n 9 && : > /d/pris && exec sleep 90' > /dev/null
  for n in $(seq 1 50); do
    docker exec "$holder" test -e /d/pris 2> /dev/null && break
    sleep 0.2
  done
  docker exec "$holder" test -e /d/pris || fail "verrou : non pris par le témoin"
  one_off "$volume" -- init --replace-api
  [ "$RC" != 0 ] || fail "SC-RETRAIT-011 verrou : « init --replace-api » réussit pendant que le verrou est pris"
  has "$OUT" verrou "SC-RETRAIT-011 verrou"
  [ "$(stamp "$volume")" = "$before" ] || fail "SC-RETRAIT-011 verrou : fichier modifié"
  docker rm -f "$holder" > /dev/null
  echo "verrou OK."
}

# ---------------------------------------------------------------- option inconnue d'« init »
TYPO=--replace-apii
case_option_absent() {
  local volume="$PREFIX-voption"
  new_volume "$volume"
  one_off "$volume" -- init "$TYPO"
  [ "$RC" != 0 ] || fail "SC-RETRAIT-011 : « init $TYPO » accepté (fichier absent)"
  empty_volume "$volume" || fail "SC-RETRAIT-011 : « init $TYPO » écrit un fichier absent"
  echo "option OK (fichier absent)."
}
case_option_present() { # libellé, clés du fichier
  local volume="$PREFIX-voption" before
  # shellcheck disable=SC2046
  gen_only "$2" $(with) | seed "$volume"
  before="$(stamp "$volume")"
  one_off "$volume" "${HOSTILE[@]}" -- init "$TYPO"
  [ "$RC" != 0 ] || fail "SC-RETRAIT-011 : « init $TYPO » accepté ($1)"
  [ "$(stamp "$volume")" = "$before" ] || fail "SC-RETRAIT-011 : « init $TYPO » réécrit le fichier ($1)"
  echo "option OK ($1)."
}

# ---------------------------------------------------------------- migration implicite (valeurs admises)
migrated() { # libellé, "clé=valeur d'environnement ignorée", paires attendues ; fichier sur $PREFIX-vmigration
  local label="$1" name="$PREFIX-migration" volume="$PREFIX-vmigration" ignored="$2" logs file added=
  shift 2
  if lacks_gateway_key "$volume"; then added=yes; fi
  up "$name" "$volume" "${HOSTILE[@]}"
  serves "$name" || fail "$label : web ne démarre pas"
  [ "$(shown "$name")" = "$(line "$@")" ] || fail "$label : « $(shown "$name")», attendu « $(line "$@")»"
  # shellcheck disable=SC2046
  [ "$(file_of "$volume")" = "$(gen $(with "$@"))" ] || fail "$label : fichier migré inattendu"
  logs="$(docker logs "$name" 2>&1)"
  has "$logs" "MIGRÉ" "$label"
  has "$logs" "$ignored (environnement) IGNORÉ" "$label"
  [ -z "$added" ] || names_fallback "$logs" "$label"
  loaded_by_nginx "$name" || fail "$label : nginx ne charge pas le fichier migré"
  file="$(stamp "$volume")"
  docker restart "$name" > /dev/null
  serves "$name" || fail "$label : web ne redémarre pas sur le fichier migré"
  logs="$(docker logs "$name" 2>&1)"
  [ "$(grep -c "MIGRÉ" <<< "$logs")" = 1 ] || fail "$label : seconde migration au redémarrage"
  [ "$(stamp "$volume")" = "$file" ] || fail "$label : fichier changé au redémarrage"
  echo "migration OK ($label)."
}
case_migrate() { # libellé, "clés du fichier", "clé=valeur ignorée", paires du fichier qui diffèrent
  local label="$1" keys="$2" ignored="$3"
  shift 3
  # shellcheck disable=SC2046
  gen_only "$keys" $(with "$@") | seed "$PREFIX-vmigration"
  migrated "$label" "$ignored" "$@"
}
case_migrate_15() {
  # shellcheck disable=SC2046
  written_by_a2b018a "$PREFIX-vmigration" $(with)
  migrated "15 clés de a2b018a" IMPORT_T1_UPSTREAM=api:80
}
case_missing_board_key() {
  local name="$PREFIX-migration" volume="$PREFIX-vmigration" before logs
  # shellcheck disable=SC2046
  gen_only "$KEYS_7" $(with) | grep -v upstream_board_t3 | seed "$volume"
  before="$(stamp "$volume")"
  up "$name" "$volume"
  exits "$name" || fail "(b) web démarre alors qu'une clé BOARD manque"
  logs="$(docker logs "$name" 2>&1)"
  has "$logs" "BOARD_T3_UPSTREAM absente ou invalide" "(b)"
  [ "$(stamp "$volume")" = "$before" ] || fail "(b) fichier modifié malgré le refus"
  echo "(b) OK : clé BOARD manquante, démarrage refusé, fichier intact."
}

# ---------------------------------------------------------------- fichier de la production
case_production() { # GATEWAY_LOGIN_LIMIT
  local name="$PREFIX-prod" volume="$PREFIX-vprod" limit="$1" label before logs
  label="SC-RETRAIT-011 production (limite $1)"
  # shellcheck disable=SC2046
  gen $(with GATEWAY_LOGIN_LIMIT="$limit") | seed "$volume"
  before="$(stamp "$volume")"
  # Environnement d'avant R4 (api:80), gateway absente.
  up "$name" "$volume" "${HOSTILE[@]}"
  serves "$name" || fail "$label : web ne démarre pas"
  [ "$(shown "$name")" = "$(line GATEWAY_LOGIN_LIMIT="$limit")" ] || fail "$label : « $(shown "$name")»"
  logs="$(docker logs "$name" 2>&1)"
  has "$logs" "BOARD_T1_UPSTREAM=api:80 (environnement) IGNORÉ" "$label"
  has "$logs" "TRASH_PURGE_OWNER=api (environnement) IGNORÉ" "$label"
  if grep -q "MIGRÉ" <<< "$logs"; then fail "$label : migration"; fi
  loaded_by_nginx "$name" || fail "$label : nginx ne charge pas le fichier"
  docker restart "$name" > /dev/null
  serves "$name" || fail "$label : web ne redémarre pas"
  [ "$(stamp "$volume")" = "$before" ] || fail "$label : fichier réécrit au démarrage"
  # Environnement de l'image seule.
  up "$name" "$volume"
  serves "$name" || fail "$label : web ne démarre pas sans surcharge d'environnement"
  [ "$(stamp "$volume")" = "$before" ] || fail "$label : fichier réécrit"
  one_off "$volume" -- init --replace-api
  [ "$RC" = 0 ] || fail "$label : « init --replace-api » refusé : $OUT"
  [ "$(stamp "$volume")" = "$before" ] || fail "$label : réécrit par « init --replace-api »"
  read_by_831a1c3 "$volume" "$(line GATEWAY_LOGIN_LIMIT="$limit")" "$label"
  docker rm -f "$name" > /dev/null
  echo "prod OK (limite $limit) : ni réécrit ni migré ; relu par 831a1c3."
}

run_case case_static
run_case case_fresh
run_case case_fresh_env
run_case case_from_env
run_case case_set_api
run_case case_lists
run_case case_old_full
run_case case_old_one
run_case case_old_purge
run_case case_old_15
run_case case_leading_zeros
run_case case_repair_full
run_case case_repair_kept
run_case case_repair_purge
run_case case_repair_7
run_case case_repair_15
run_case case_repair_noop
run_case case_refuse_absent
run_case case_refuse_added_line
run_case case_refuse_missing_key
run_case case_refuse_other_value
run_case case_lock
run_case case_option_absent
run_case case_option_present "fichier complet" "$KEYS_18 GATEWAY_LOGIN_LIMIT"
run_case case_option_present "fichier à compléter" "$KEYS_7"
run_case case_migrate "(a) 7 clés" "$KEYS_7" ATTACHMENT_T1_UPSTREAM=api:80
run_case case_migrate "(f) 11 clés" "$KEYS_11" TRASH_PURGE_OWNER=api
run_case case_migrate "(j) 12 clés, none gardé" "$KEYS_12" NOTIFICATION_T1_UPSTREAM=api:80 TRASH_PURGE_OWNER=none
run_case case_migrate "(l) SC-GW-015, 17 clés" "$KEYS_17" API_GATEWAY_UPSTREAM=legacy
run_case case_migrate "(m) SC-GW-015, 18 clés, legacy gardé" "$KEYS_18" GATEWAY_LOGIN_LIMIT=on API_GATEWAY_UPSTREAM=legacy
run_case case_migrate_15
run_case case_missing_board_key
run_case case_production off
run_case case_production on

[ "$RED" = 0 ] || fail "$RED cas en échec (voir ci-dessus)"
echo "taskora-upstream : tous les cas réussis (SC-RETRAIT-011, SC-GW-015)."
