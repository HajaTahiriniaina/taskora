#!/bin/bash
# Répétition du correctif « corps lu avant l'authentification » sur PILE JETABLE (CI Linux), jamais
# « taskora ». Plan : docs/ops/plan-correctif-corps.md.
#   R0 état de la production : images construites à a2b018a (notification : 30e0049), amonts, jeu de référence
#   R1 défaut reproduit : attente du corps, arrêt de board sous quelques gros corps sans compte
#   R2 refus : fichier nginx inattendu, étiquette déplacée, COMPOSE_FILE qui change board
#   R3 pannes provoquées et double Ctrl-C : retour de chaque étape
#   R4 A seule   ;   R5 B seule   ;   R6 A et B
# Les gros corps ne sont envoyés QU'ICI (runner). Aucun secret réel : tout est généré.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
# shellcheck disable=SC2015 # « test && ok || ko » : ok et ko réussissent toujours
set -u -o pipefail

P="${REH_PROJECT:-taskora-cc-rehearsal}"
refuse() { echo "REFUS : $*" >&2; exit 1; }
case "$P" in taskora-cc-rehearsal | taskora-cc-rehearsal-*) ;; *) refuse "projet « $P » (jamais « taskora »)" ;; esac
[ -n "${GITHUB_ACTIONS:-}" ] || refuse "à jouer en CI seulement"
W_PORT=19780 A_PORT=19781 D_PORT=19707
REPO="$(cd "$(dirname "$0")/../../.." && pwd)"
OPS="$REPO/docs/ops/scripts"
OUT="${OUT:-$(mktemp -d)}"
mkdir -p "$OUT/logs" "$OUT/home"
PRIVE="$(mktemp -d)"
PROD="$OUT/prod"
: > "$OUT/journal.txt"
FAILS=0
STARTED=0
RB=R0

log() { echo "$(date -u +%H:%M:%S) [$RB] $*" | tee -a "$OUT/journal.txt"; }
ok() { log "OK    $*"; }
ko() { log "ECHEC $*"; FAILS=$((FAILS + 1)); }
die() { ko "$* (arrêt)"; exit 1; }
expect() { if [ "$2" = "$3" ]; then ok "$1 = $2"; else ko "$1 = $2, attendu $3"; fi; }
etape() { RB=$1; shift; log "=== $*"; }

export COMPOSE_PROJECT_NAME="$P"
unset COMPOSE_PROFILES COMPOSE_FILE
dc() { (cd "$PROD" && docker compose --profile identity --profile board --profile notification "$@"); }
cid() { echo "$P-$1-1"; }
BASE="http://127.0.0.1:$W_PORT"
health() { docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$(cid "$1")" 2> /dev/null; }
wait_healthy() {
  local end=$((SECONDS + 600)) svc
  for svc in "$@"; do
    until [ "$(health "$svc")" = healthy ]; do [ "$SECONDS" -lt "$end" ] || die "$svc pas « healthy »"; sleep 1; done
  done
}
wait_code() { # chemin code : cinq de suite
  local end=$((SECONDS + 300)) good=0
  while [ "$good" -lt 5 ]; do
    [ "$SECONDS" -lt "$end" ] || die "$1 ne répond pas $2"
    if [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE$1")" = "$2" ]; then good=$((good + 1)); else good=0; sleep 0.5; fi
  done
}
pret() { wait_healthy board; wait_code /api/boards 401; }

cleanup() {
  status=$?
  trap - EXIT INT TERM
  if [ "$STARTED" = 1 ]; then
    docker compose -p "$P" logs --no-color --timestamps 2> /dev/null | tail -n 4000 > "$OUT/logs/compose.log"
    local c v n
    c=$(docker ps -aq --filter "label=com.docker.compose.project=$P")
    [ -z "$c" ] || docker rm -f $c > /dev/null 2>&1
    v=$(docker volume ls -q --filter "label=com.docker.compose.project=$P")
    [ -z "$v" ] || docker volume rm $v > /dev/null 2>&1
    n=$(docker network ls -q --filter "label=com.docker.compose.project=$P")
    [ -z "$n" ] || docker network rm $n > /dev/null 2>&1
  fi
  if [ -s "$PRIVE/secrets" ] && grep -rqF -f "$PRIVE/secrets" "$OUT/logs" "$OUT/journal.txt" 2> /dev/null; then
    echo "FUITE : un secret généré figure dans les journaux ; journaux supprimés" | tee -a "$OUT/journal.txt"
    rm -rf "${OUT:?}/logs"
    FAILS=$((FAILS + 1))
  fi
  rm -rf "${PRIVE:?}"
  echo "échecs : $FAILS" | tee -a "$OUT/journal.txt"
  [ "$status" -ne 0 ] || [ "$FAILS" = 0 ] || status=1
  exit "$status"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

# ------------------------------------------------------------------ R0
DEPART=$(git -C "$REPO" rev-parse --verify "a2b018a^{commit}") || die "a2b018a introuvable (historique complet requis)"
git clone -q "$REPO" "$PROD" && git -C "$PROD" checkout -q --detach "$DEPART" || die "checkout de « production »"
secret() { local v; v=$(openssl rand -hex 32); echo "::add-mask::$v" >&2; printf '%s\n' "$v" >> "$PRIVE/secrets"; printf '%s' "$v"; }
b64u() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
openssl ecparam -name prime256v1 -genkey -noout -out "$PRIVE/k.pem" || die "clé VAPID"
VPUB="$(openssl ec -in "$PRIVE/k.pem" -pubout -outform DER 2> /dev/null | tail -c 65 | b64u)"
VPRIV="$(openssl ec -in "$PRIVE/k.pem" -outform DER 2> /dev/null | dd bs=1 skip=7 count=32 2> /dev/null | b64u)"
printf '%s\n' "$VPRIV" >> "$PRIVE/secrets"
BASE_FILES="docker-compose.yml:docker-compose.notification-egress.yml:docker-compose.reh.yml"
(
  umask 077
  {
    for n in APP_SECRET JWT_PASSPHRASE INTERNAL_API_SECRET INTERNAL_SECRET_IDENTITY_TO_BOARD INTERNAL_SECRET_BOARD_TO_SYMFONY \
      DB_PASSWORD DB_ROOT_PASSWORD IDENTITY_DB_PASSWORD BOARD_DB_PASSWORD NOTIFICATION_DB_PASSWORD \
      INTERNAL_SECRET_BOARD_TO_NOTIFICATION; do
      echo "$n=$(secret)"
    done
    echo "BOARD_GRANT_COMMENT_FILES=on"
    echo "WEB_PORT=$W_PORT"; echo "API_PORT=$A_PORT"; echo "DB_PORT=$D_PORT"
    echo "WEB_BIND=127.0.0.1"; echo "API_BIND=127.0.0.1"; echo "DB_BIND=127.0.0.1"
    echo "NOTIFICATION_VAPID_PUBLIC_KEY=$VPUB"
    echo "NOTIFICATION_VAPID_PRIVATE_KEY=$VPRIV"
    echo "NOTIFICATION_VAPID_SUBJECT=mailto:repetition@exemple.test"
    echo "COMPOSE_FILE=$BASE_FILES"
    [ -z "${MAVEN_MIRROR_URL:-}" ] || echo "MAVEN_MIRROR_URL=$MAVEN_MIRROR_URL"
  } > "$PROD/.env"
)
cat > "$PROD/docker-compose.reh.yml" << 'EOF'
services:
  converter: {}
networks:
  push_egress: {internal: true}
EOF
dc build api web identity board jwt-public > "$OUT/logs/build.log" 2>&1 || { tail -40 "$OUT/logs/build.log"; die "construction à a2b018a"; }
# notification : image de la bascule T2 (30e0049), comme en production ; à a2b018a, ses routes n'existent pas (404).
NOTIF=$(git -C "$REPO" rev-parse --verify "30e0049^{commit}") || die "30e0049 introuvable (historique complet requis)"
git clone -q "$REPO" "$OUT/notif" && git -C "$OUT/notif" checkout -q --detach "$NOTIF" || die "sources de notification"
docker build ${MAVEN_MIRROR_URL:+--build-arg MAVEN_MIRROR_URL="$MAVEN_MIRROR_URL"} -f "$OUT/notif/services/notification-service/Dockerfile" \
  -t "$P-notification:latest" "$OUT/notif/services" > "$OUT/logs/build-notification.log" 2>&1 || { tail -40 "$OUT/logs/build-notification.log"; die "construction de notification"; }
STARTED=1
dc up -d --no-build database api converter web identity board notification > "$OUT/logs/up.log" 2>&1 || { tail -30 "$OUT/logs/up.log"; die "up -d"; }
wait_healthy database api identity board notification
docker exec "$(cid web)" taskora-upstream set IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 \
  BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board \
  NOTIFICATION_T1_UPSTREAM=notification:8080 NOTIFICATION_T2_UPSTREAM=notification:8080 > /dev/null 2>&1 || die "amonts de départ"
wait_code /api/health 200
pret

password="reh-$(openssl rand -hex 16)"
owner="$(curl -fsS -m 30 -H 'Content-Type: application/json' \
  --data "$(jq -nc --arg p "$password" '{name:"Alice",email:"alice-cc@exemple.test",password:$p}')" "$BASE/api/auth/register")" || die "inscription"
(umask 077; echo "Authorization: Bearer $(jq -r .token <<< "$owner")" > "$PRIVE/h")
as_a() { curl -fsS -m 30 -H @"$PRIVE/h" -H 'Content-Type: application/json' --data "$2" "$BASE$1"; }
board="$(as_a /api/boards '{"title":"Repetition"}' | jq -er .id)" || die "tableau"
list="$(as_a "/api/boards/$board/lists" '{"title":"Liste"}' | jq -er .id)" || die "liste"
CARD="$(as_a "/api/lists/$list/cards" '{"title":"Carte"}' | jq -er .id)" || die "carte"
ok "pile a2b018a et jeu de référence"
expect "frontend/nginx.conf de la branche : lignes du correctif" "$(grep -c '# correctif-corps$' "$REPO/frontend/nginx.conf")" 14

# ------------------------------------------------------------------ outils
G=""
RC=0
NUM=0
D_CC="$OUT/home/taskora-backups/correctif-corps"
GOENV=(env -u COMPOSE_FILE HOME="$OUT/home" DOCKER_CONFIG="${DOCKER_CONFIG:-$HOME/.docker}"
  TASKORA_PROJECT="$P" TASKORA_CHECKOUT="$PROD" TASKORA_URL="$BASE")
lancer() { # mode [VAR=val...]
  local mode=$1
  shift
  NUM=$((NUM + 1))
  G="$OUT/logs/$(printf '%02d' "$NUM")-$mode.log"
  "${GOENV[@]}" "$@" bash "$OPS/correctif-corps.sh" "$mode" > "$G" 2>&1 < /dev/null
  RC=$?
  echo "----- correctif-corps.sh $mode (code $RC)" >> "$OUT/journal.txt"
  sed 's/^/    | /' "$G" | tee -a "$OUT/journal.txt"
}
dit() { grep -qF -- "$2" "$G" && ok "$1" || ko "$1 : « $2 » absent"; }
conf() { docker exec "$(cid web)" cat /etc/nginx/conf.d/default.conf | cksum; }
amonts() { docker exec "$(cid web)" cat /etc/nginx/taskora-upstreams/upstreams.conf | cksum; }
corrige() { docker inspect "$(cid board)" --format '{{range .Config.Env}}{{println .}}{{end}}' | grep -cE '^SPRING_(MVC_FORMCONTENT_FILTER|SERVLET_MULTIPART)_ENABLED=false$'; }
image() { docker inspect "$(cid board)" --format '{{.Image}}'; }
CONF0=$(conf)
AMONTS0=$(amonts)
IMG0=$(image)
depart() { # libellé
  pret
  expect "$1 : nginx d'origine" "$(conf)" "$CONF0"
  expect "$1 : variables sur board" "$(corrige)" 0
  expect "$1 : image de board" "$(image)" "$IMG0"
  expect "$1 : amonts" "$(amonts)" "$AMONTS0"
}
annonce() { curl -s -m 5 -o /dev/null -w '%{http_code}' -X PATCH -H 'Content-Type: application/x-www-form-urlencoded' -H "Content-Length: $1" --data-binary '' "$BASE/api/boards/1"; }
interne() { docker exec "$(cid web)" curl -s -m 5 -o /dev/null -w '%{http_code}' -X PATCH -H 'Content-Type: application/x-www-form-urlencoded' -H 'Content-Length: 5000000' --data-binary '' http://board:8080/api/boards/1; }

{ printf 'a='; head -c 100000000 /dev/zero | tr '\0' a; } > "$PRIVE/f100"
{ printf 'a='; head -c 1990000 /dev/zero | tr '\0' a; } > "$PRIVE/f2"
{ printf '{"title":"'; head -c 100000000 /dev/zero | tr '\0' a; printf '"}'; } > "$PRIVE/j100"
{ printf '{"title":"'; head -c 1990000 /dev/zero | tr '\0' a; printf '"}'; } > "$PRIVE/j2"
restarts() { docker inspect "$(cid board)" --format '{{.RestartCount}}'; }
# salve NOMBRE FICHIER TYPE CHEMIN [entête] : envois simultanés ; pose CODES et ARRETS (redémarrages de board).
salve() {
  local i pids="" r0 auth=()
  [ -z "${5:-}" ] || auth=(-H @"$5")
  r0=$(restarts)
  rm -f "$PRIVE"/code.*
  for ((i = 0; i < $1; i++)); do
    curl -s -m 90 -o /dev/null -w '%{http_code}\n' -X PATCH -H "Content-Type: $3" -H 'Expect:' ${auth[@]+"${auth[@]}"} -T "$2" "$BASE$4" > "$PRIVE/code.$i" &
    pids="$pids $!"
  done
  wait $pids
  sleep 5
  CODES=$(cat "$PRIVE"/code.* | sort | uniq -c | awk '{printf "%s×%s ", $1, $2}')
  ARRETS=$(($(restarts) - r0))
  wait_healthy board
  pret
}
FORM=application/x-www-form-urlencoded
attaque() { # libellé attendu(aucun) : la même attaque que celle qui a arrêté board
  salve "$KO_N" "$PRIVE/f100" "$FORM" /api/boards/1
  log "$1 : $KO_N corps de 100 Mo sans compte : codes $CODES; arrêts de board : $ARRETS"
  expect "$1 : arrêts de board" "$ARRETS" 0
}
normal() { # libellé : description et commentaire au maximum permis (200 000 octets), téléversements de 3 Mo
  local c long
  long=$(head -c 200000 /dev/zero | tr '\0' x)
  printf '{"description":"%s"}' "$long" > "$PRIVE/desc.json"
  printf '{"content":"%s"}' "$long" > "$PRIVE/com.json"
  c=$(curl -s -m 30 -o /dev/null -w '%{http_code}' -X PATCH -H @"$PRIVE/h" -H 'Content-Type: application/json' --data-binary @"$PRIVE/desc.json" "$BASE/api/cards/$CARD")
  expect "$1 : description de 200 000 octets" "$c" 200
  c=$(curl -s -m 30 -o /dev/null -w '%{http_code}' -H @"$PRIVE/h" -H 'Content-Type: application/json' --data-binary @"$PRIVE/com.json" "$BASE/api/cards/$CARD/comments")
  expect "$1 : commentaire de 200 000 octets" "$c" 201
  c=$(curl -s -m 60 -o /dev/null -w '%{http_code}' -H @"$PRIVE/h" -F "file=@$PRIVE/trois.bin;filename=trois.bin" "$BASE/api/cards/$CARD/attachments")
  expect "$1 : pièce jointe de 3 Mo" "$c" 201
  c=$(curl -s -m 60 -o /dev/null -w '%{http_code}' -H @"$PRIVE/h" -F "file=@$PRIVE/trois.bin;filename=trois.bin" "$BASE/api/uploads")
  expect "$1 : /api/uploads de 3 Mo" "$c" 201
}
head -c 3000000 /dev/urandom > "$PRIVE/trois.bin"

# ------------------------------------------------------------------ R1 : le défaut
etape R1 "défaut reproduit sur a2b018a"
expect "corps de 100 Mo annoncé, par web" "$(annonce 100000000)" 000
expect "corps annoncé, droit sur board" "$(interne)" 000
KO_N=""
for n in 1 2 3 4 6 8 12; do
  salve "$n" "$PRIVE/f100" "$FORM" /api/boards/1
  log "défaut : $n corps de 100 Mo simultanés sans compte : codes $CODES; arrêts de board : $ARRETS"
  if [ "$ARRETS" != 0 ]; then KO_N=$n; break; fi
done
[ -n "$KO_N" ] && ok "défaut reproduit : board arrêté par $KO_N corps de 100 Mo sans compte" || die "défaut non reproduit (arrêt de board)"
log "traces d'OutOfMemoryError dans les journaux de board : $(docker logs "$(cid board)" 2>&1 | grep -c 'OutOfMemoryError')"
lancer verifier
expect "verifier, code" "$RC" 0
dit "verifier : A applicable" "A : absente, applicable"
dit "verifier : B applicable" "B : absente, applicable"
depart "verifier"

# ------------------------------------------------------------------ R2 : refus
etape R2 "refus sans rien changer"
docker exec "$(cid web)" sh -c 'cp /etc/nginx/conf.d/default.conf /tmp/o && sed -i "s#location ~ ^/api/push(/.\*)?\\\$ {#location ~ ^/api/push {#" /etc/nginx/conf.d/default.conf'
AUTRE=$(conf)
[ "$AUTRE" != "$CONF0" ] || die "altération sans effet"
lancer nginx
expect "nginx, fichier inattendu : code" "$RC" 1
expect "nginx, fichier inattendu : inchangé" "$(conf)" "$AUTRE"
docker exec "$(cid web)" sh -c 'cat /tmp/o > /etc/nginx/conf.d/default.conf'
docker tag "$(docker inspect "$(cid web)" --format '{{.Image}}')" "$P-board:latest" || die "étiquette d'essai"
lancer board
expect "board, étiquette déplacée : code" "$RC" 1
dit "board, étiquette déplacée : refus nommé" "ne désigne PAS"
docker tag "$IMG0" "$P-board:latest" || die "étiquette remise"
printf 'services:\n  board:\n    environment:\n      BOARD_ROUTING_MARKER: "on"\n' > "$PROD/docker-compose.reh2.yml"
cp "$PROD/.env" "$PRIVE/env.o"
sed -i "s#^COMPOSE_FILE=.*#COMPOSE_FILE=$BASE_FILES:docker-compose.reh2.yml#" "$PROD/.env"
lancer board
expect "board, COMPOSE_FILE différent : code" "$RC" 1
dit "board, COMPOSE_FILE différent : refus nommé" "COMPOSE_FILE"
cat "$PRIVE/env.o" > "$PROD/.env"
depart "refus"

# ------------------------------------------------------------------ R3 : pannes et Ctrl-C
etape R3 "panne provoquée et double Ctrl-C : retour de chaque étape"
for p in ecriture rechargement controle; do
  lancer nginx CC_PANNE="$p"
  expect "nginx, panne $p : code" "$RC" 1
  dit "nginx, panne $p : retour fait" "RETOUR FAIT"
  depart "nginx, panne $p"
done
for p in recreation controle; do
  lancer board CC_PANNE="$p"
  expect "board, panne $p : code" "$RC" 1
  dit "board, panne $p : retour fait" "RETOUR FAIT"
  depart "board, panne $p"
done
ctrlc() { # mode point : deux SIGINT au groupe du script, le second pendant le retour
  local pid end=$((SECONDS + 240))
  NUM=$((NUM + 1))
  G="$OUT/logs/$(printf '%02d' "$NUM")-ctrlc-$1.log"
  "${GOENV[@]}" CC_PANNE="$2:attente" perl -e 'setpgrp(0,0); $SIG{INT}="DEFAULT"; exec @ARGV' bash "$OPS/correctif-corps.sh" "$1" > "$G" 2>&1 < /dev/null &
  pid=$!
  until grep -q "PANNE SIMULEE" "$G"; do
    [ "$SECONDS" -lt "$end" ] && kill -0 "$pid" 2> /dev/null || die "Ctrl-C $1 : point d'attente jamais atteint"
    sleep 0.5
  done
  kill -INT -- "-$pid"
  sleep 1
  kill -INT -- "-$pid" 2> /dev/null
  wait "$pid"
  RC=$?
  sed 's/^/    | /' "$G" | tee -a "$OUT/journal.txt"
  expect "double Ctrl-C $1 : code" "$RC" 130
  dit "double Ctrl-C $1 : retour fait" "RETOUR FAIT"
}
ctrlc nginx rechargement
depart "Ctrl-C nginx"
ctrlc board recreation
depart "Ctrl-C board"

# ------------------------------------------------------------------ R4 : A seule
etape R4 "A seule"
lancer nginx
expect "nginx, code" "$RC" 0
CONFA=$(conf)
lancer nginx
dit "seconde exécution sans effet" "déjà en place"
expect "seconde exécution : fichier" "$(conf)" "$CONFA"
docker restart "$(cid web)" > /dev/null
wait_code /api/boards 401
expect "après redémarrage de web : fichier" "$(conf)" "$CONFA"
expect "après redémarrage de web : 3 Mo annoncés" "$(annonce 3000000)" 413
expect "A seule, droit sur board (réseau interne)" "$(interne)" 000
attaque "A seule"
for n in 50 200; do
  salve "$n" "$PRIVE/f2" "$FORM" /api/boards/1
  log "A seule, LIMITE : $n corps de 2 Mo simultanés sans compte : codes $CODES; arrêts de board : $ARRETS"
done
normal "A seule"
lancer retour-nginx
expect "retour-nginx, code" "$RC" 0
depart "retour-nginx"
lancer retour-nginx
dit "second retour-nginx sans effet" "rien à retirer"

# ------------------------------------------------------------------ R5 : B seule
etape R5 "B seule"
lancer board
expect "board, code" "$RC" 0
log "COUPURE $(grep 'coupure de board' "$G")"
expect "variables sur board" "$(corrige)" 2
expect "image de board" "$(image)" "$IMG0"
ID=$(docker inspect "$(cid board)" --format '{{.Id}} {{.State.StartedAt}}')
lancer board
dit "seconde exécution sans effet" "déjà en place"
expect "seconde exécution : conteneur" "$(docker inspect "$(cid board)" --format '{{.Id}} {{.State.StartedAt}}')" "$ID"
expect "B seule : corps annoncé, droit sur board" "$(interne)" 401
expect "B seule : corps de 100 Mo annoncé, par web (nginx l'attend)" "$(annonce 100000000)" 000
attaque "B seule"
salve 200 "$PRIVE/f2" "$FORM" /api/boards/1
log "B seule : 200 corps de 2 Mo sans compte : codes $CODES; arrêts de board : $ARRETS"
expect "B seule, 200 × 2 Mo : arrêts" "$ARRETS" 0
salve "$KO_N" "$PRIVE/j100" application/json "/api/cards/$CARD" "$PRIVE/h"
log "B seule, LIMITE : $KO_N corps JSON de 100 Mo AVEC compte : codes $CODES; arrêts de board : $ARRETS"
normal "B seule"
lancer retour-board
expect "retour-board, code" "$RC" 0
depart "retour-board"

# ------------------------------------------------------------------ R6 : A et B
etape R6 "A et B"
lancer nginx
expect "nginx, code" "$RC" 0
lancer board
expect "board, code" "$RC" 0
log "COUPURE $(grep 'coupure de board' "$G")"
lancer verifier
expect "verifier, code" "$RC" 0
dit "verifier : A en place" "A : en place"
dit "verifier : B en place" "B : en place"
attaque "A et B"
salve 200 "$PRIVE/f2" "$FORM" /api/boards/1
expect "A et B, 200 × 2 Mo sans compte : arrêts" "$ARRETS" 0
salve "$KO_N" "$PRIVE/j100" application/json "/api/cards/$CARD" "$PRIVE/h"
log "A et B : $KO_N corps JSON de 100 Mo avec compte : codes $CODES; arrêts de board : $ARRETS"
expect "A et B, 100 Mo avec compte : arrêts" "$ARRETS" 0
salve 50 "$PRIVE/j2" application/json "/api/cards/$CARD" "$PRIVE/h"
log "A et B, LIMITE : 50 corps JSON de 2 Mo avec compte : codes $CODES; arrêts de board : $ARRETS"
normal "A et B"
expect "amonts inchangés" "$(amonts)" "$AMONTS0"
dc up -d --no-deps --no-build --force-recreate web > "$OUT/logs/recreation-web.log" 2>&1 || die "recréation de web"
wait_code /api/boards 401
expect "web recréé : A est perdue" "$(conf)" "$CONF0"
lancer retour-board
expect "retour-board, code" "$RC" 0
depart "fin"
[ -z "$(git -C "$PROD" status --porcelain --untracked-files=no)" ] && ok "checkout de « production » propre" || ko "checkout modifié"
[ -f "$D_CC/board.override.yml" ] && ok "surcouche gardée hors du dépôt" || ko "surcouche absente"
