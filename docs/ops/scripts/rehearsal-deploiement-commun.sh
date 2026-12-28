#!/bin/bash
# Répétition du déploiement commun (DC) sur PILE JETABLE, jamais « taskora ». Plan :
# docs/ops/plan-deploiement-commun.md. CI : .github/workflows/rehearsal-deploiement-commun.yml
#
#   RB0 état de la production : images construites à a2b018a (notification : sources de la production, 30e0049),
#       amonts, droits, .env, correctif « corps lu avant l'authentification » posé par ses propres scripts (#109)
#   RB1 variables, refus des commits sans les protections, construction, pré-contrôle, DRY : rien n'est recréé
#   RB2 panne à chaque étape du déploiement, sauvegarde non restaurable : état de départ retrouvé
#   RB3 double Ctrl-C ; Ctrl-C pendant « compose up » ; retour impossible sur board puis complété
#   RB4 arrêt brutal pendant la preuve de restauration (copie de la base retirée par le retour) puis au
#       milieu, reprise, retour avec web arrêté, puis le correctif rejoué (verifier, retour-board, board)
#   RB5 déploiement complet sous trafic : coupures mesurées, réponses inattendues gardées, contrôles finaux
#
# Aucun secret réel, aucun .env existant lu : tout est généré ici. Aucune sortie Internet des services
# (réseaux de sortie rendus internes). S3 : émulateur s3mock sur le réseau « backend ».
# Variables : REH_STOCKAGE=s3|local (s3), REH_IMPORT=avec-import|sans-import (avec-import), REH_COMMIT (HEAD),
# REH_DEPART (a2b018a), REH_COMMIT_NOTIF (30e0049), REH_PANNES (liste d'étapes), OUT, REH_PROJECT, KEEP=1.
# Le commit déployé est joué tel quel (#109 et #110 sont dans main), sans commit synthétique.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
# shellcheck disable=SC2015 # « test && ok || ko » : ok et ko réussissent toujours
set -u -o pipefail

P="${REH_PROJECT:-taskora-dc-rehearsal}"
STOCKAGE="${REH_STOCKAGE:-s3}"
IMPORT="${REH_IMPORT:-avec-import}"
W_PORT="${REH_WEB_PORT:-19680}"
A_PORT="${REH_API_PORT:-19681}"
D_PORT="${REH_DB_PORT:-19607}"
refuse() { echo "REFUS : $*" >&2; exit 1; }
case "$P" in taskora-dc-rehearsal | taskora-dc-rehearsal-*) ;; *) refuse "projet « $P » : seul un projet taskora-dc-rehearsal est admis (jamais « taskora »)" ;; esac
case "$STOCKAGE" in s3 | local) ;; *) refuse "REH_STOCKAGE" ;; esac
case "$IMPORT" in avec-import | sans-import) ;; *) refuse "REH_IMPORT" ;; esac
for port in "$W_PORT" "$A_PORT" "$D_PORT"; do
  case "$port" in '' | *[!0-9]*) refuse "port non numérique" ;; 8080 | 8081 | 8088 | 3307) refuse "port $port réservé à l'exploitation" ;; esac
done
for tool in docker git jq curl openssl perl awk python3; do command -v "$tool" > /dev/null || refuse "outil absent : $tool"; done

REPO="$(cd "$(dirname "$0")/../../.." && pwd)"
OUT="${OUT:-$(mktemp -d "${TMPDIR:-/tmp}/rehearsal-dc.XXXXXX")}"
mkdir -p "$OUT/logs" "$OUT/home" "$OUT/shims" "$OUT/mesures"
chmod 700 "$OUT/home"
PRIVE="$(mktemp -d "${TMPDIR:-/tmp}/reh-dc-prive.XXXXXX")" # jetons et secrets : jamais publié
PROD="$OUT/prod"
M="$OUT/mesures"
: > "$OUT/journal.txt"
: > "$OUT/resultats.txt"
FAILS=0
STARTED=0
RB=RB0
RB_FAILS=0
PIDS=""

log() { echo "$(date -u +%H:%M:%S) [$RB] $*" | tee -a "$OUT/journal.txt"; }
ok() { log "OK    $*"; }
ko() { log "ECHEC $*"; FAILS=$((FAILS + 1)); RB_FAILS=$((RB_FAILS + 1)); }
die() { ko "$* (arrêt)"; exit 1; }
expect() { if [ "$2" = "$3" ]; then ok "$1 = $2"; else ko "$1 = $2, attendu $3"; fi; }
fin_etape() { echo "$RB $([ "$RB_FAILS" = 0 ] && echo REUSSIE || echo "ECHEC ($RB_FAILS)")" >> "$OUT/resultats.txt"; }
etape() { fin_etape; RB=$1; RB_FAILS=0; shift; log "=== $*"; }
now() { perl -MTime::HiRes=time -e 'printf "%.3f", time'; }
elapsed() { awk -v a="$1" -v b="$(now)" 'BEGIN{printf "%.0f", b - a}'; }

export COMPOSE_PROJECT_NAME="$P"
unset COMPOSE_PROFILES COMPOSE_FILE
PROFILS=(--profile identity --profile board --profile notification --profile attachment --profile import)
# Compose de la pile, avec la liste de fichiers ACTUELLEMENT en service (dc-* la change).
dc() { (cd "$PROD" && COMPOSE_FILE="$(fichiers)" docker compose "${PROFILS[@]}" "$@"); }
fichiers() {
  local f
  f=$(docker inspect "$P-web-1" --format '{{index .Config.Labels "com.docker.compose.project.config_files"}}' 2> /dev/null | tr ',' ':')
  # web peut venir d'être recréé avec des surcouches : toutes celles-ci existent aux deux commits.
  echo "${f:-docker-compose.yml:docker-compose.notification-egress.yml:docker-compose.reh.yml}"
}
cid() { echo "$P-$1-1"; }
sql() { docker exec "$(cid database)" sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -uroot -N -B -e "$1"' sh "$1"; }
health() { docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$(cid "$1")" 2> /dev/null; }
image_de() { docker inspect "$(cid "$1")" --format '{{.Image}}' 2> /dev/null || echo absent; }
show() { docker exec "$(cid web)" taskora-upstream show; }
BASE="http://127.0.0.1:$W_PORT"
wait_healthy() {
  local end=$((SECONDS + 600)) svc
  for svc in "$@"; do
    until [ "$(health "$svc")" = healthy ]; do [ "$SECONDS" -lt "$end" ] || die "$svc pas « healthy » après 10 min"; sleep 1; done
  done
}
wait_route() { # chemin : cinq 200 de suite par web
  local end=$((SECONDS + 300)) good=0
  local auth=()
  [ -f "$PRIVE/h-a" ] && auth=(-H @"$PRIVE/h-a")
  while [ "$good" -lt 5 ]; do
    [ "$SECONDS" -lt "$end" ] || die "web ne répond pas en 200 sur $1"
    if [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' ${auth[@]+"${auth[@]}"} "$BASE$1")" = 200 ]; then good=$((good + 1)); else good=0; fi
    sleep 0.5
  done
}

cleanup() {
  status=$?
  trap - EXIT INT TERM
  rm -f "${OUT:?}/run"
  for pid in $PIDS; do kill "$pid" 2> /dev/null; done
  fin_etape
  if [ "$STARTED" = 1 ]; then
    docker compose -p "$P" logs --no-color --timestamps > "$OUT/logs/compose.log" 2>&1
    if [ "${KEEP:-0}" != 1 ]; then
      local c v n
      c=$(docker ps -aq --filter "label=com.docker.compose.project=$P")
      [ -z "$c" ] || docker rm -f $c > /dev/null 2>&1
      # Le MariaDB jetable de la preuve de restauration n'est pas un conteneur compose : par son nom exact.
      [ -z "$(docker ps -aq --filter "name=^$P-dc-restauration\$")" ] || docker rm -f "$P-dc-restauration" > /dev/null 2>&1
      v=$(docker volume ls -q --filter "label=com.docker.compose.project=$P")
      [ -z "$v" ] || docker volume rm $v > /dev/null 2>&1
      n=$(docker network ls -q --filter "label=com.docker.compose.project=$P")
      [ -z "$n" ] || docker network rm $n > /dev/null 2>&1
    fi
  fi
  # Les journaux publiés ne portent aucun secret généré : toute fuite est un échec.
  if [ -s "$PRIVE/secrets" ] && grep -rqF -f "$PRIVE/secrets" "$OUT/logs" "$M" "$OUT/journal.txt" 2> /dev/null; then
    echo "FUITE : un secret généré figure dans les journaux ; journaux supprimés" | tee -a "$OUT/resultats.txt"
    rm -rf "${OUT:?}/logs" "${M:?}"
    FAILS=$((FAILS + 1))
  fi
  rm -rf "${PRIVE:?}"
  echo "===== RESULTATS" | tee -a "$OUT/journal.txt"
  tee -a "$OUT/journal.txt" < "$OUT/resultats.txt"
  echo "échecs : $FAILS ; journaux : $OUT" | tee -a "$OUT/journal.txt"
  [ "$status" -ne 0 ] || [ "$FAILS" = 0 ] || status=1
  exit "$status"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

# ------------------------------------------------------------------ RB0 : état de la production
[ -z "$(docker ps -aq --filter "label=com.docker.compose.project=$P")" ] || die "des conteneurs du projet $P existent déjà"
COMMIT=$(git -C "$REPO" rev-parse --verify "${REH_COMMIT:-HEAD}^{commit}") || die "commit à déployer introuvable"
DEPART=$(git -C "$REPO" rev-parse --verify "${REH_DEPART:-a2b018a}^{commit}") || die "commit de départ introuvable (historique complet requis)"
NOTIF=$(git -C "$REPO" rev-parse --verify "${REH_COMMIT_NOTIF:-30e0049}^{commit}") || die "commit de notification introuvable"
# Commit sans #107 (ni le reste) : l'arbre de départ, un cran plus loin.
SANS_107=$(GIT_AUTHOR_NAME=repetition GIT_AUTHOR_EMAIL=repetition@exemple.test GIT_COMMITTER_NAME=repetition \
  GIT_COMMITTER_EMAIL=repetition@exemple.test git -C "$REPO" commit-tree "$DEPART^{tree}" -p "$DEPART" -m "repetition: sans protections") || die "commit témoin"
log "départ ${DEPART:0:12} (notification ${NOTIF:0:12}), à déployer ${COMMIT:0:12} ; stockage $STOCKAGE ; $IMPORT"
git clone -q "$REPO" "$OUT/outils" && git -C "$OUT/outils" checkout -q --detach "$(git -C "$REPO" rev-parse HEAD)" || die "copie du dépôt (scripts)"
git clone -q "$REPO" "$PROD" && git -C "$PROD" checkout -q --detach "$DEPART" || die "checkout de « production »"
OPS="$OUT/outils/docs/ops/scripts"
printf 'fichier non suivi à préserver\n' > "$PROD/note-non-suivie.txt"

if [ "$(uname)" = Linux ]; then
  cat > "$OUT/shims/date" << 'EOF'
#!/bin/bash
case "${1:-} ${2:-}" in
  "-u -v-1H") exec /bin/date -u -d '1 hour ago' "$3" ;;
  "-j -u") exec /bin/date -u -d "${5}Z" "$6" ;;
  "-r "[0-9]*) exec /bin/date -d "@$2" "$3" ;;
esac
exec /bin/date "$@"
EOF
  cat > "$OUT/shims/sysctl" << 'EOF'
#!/bin/bash
[ "$*" = "-n kern.boottime" ] || exec /usr/sbin/sysctl "$@"
echo "{ sec = $(($(/bin/date +%s) - $(cut -d. -f1 /proc/uptime))), usec = 0 }"
EOF
  cat > "$OUT/shims/df" << 'EOF'
#!/bin/bash
[ "$*" = "-g /System/Volumes/Data" ] || exec /bin/df "$@"
echo "Filesystem 1G-blocks Used Available"
/bin/df -BG --output=source,size,used,avail / | awk 'NR==2{gsub("G",""); print}'
EOF
  chmod +x "$OUT/shims/date" "$OUT/shims/sysctl" "$OUT/shims/df"
fi
# Pseudo-terminal : « OUI » tapé à chaque invite (REH_REPONSES) ; INT et TERM transmis au groupe du script.
cat > "$OUT/shims/tty.py" << 'EOF'
import os, pty, select, signal, sys

reponses = [r for r in os.environ.get("REH_REPONSES", "").split(",") if r]
SIGNAUX = (signal.SIGINT, signal.SIGTERM, signal.SIGHUP)
pid, fd = pty.fork()
if pid == 0:
    for s in SIGNAUX + (signal.SIGPIPE,):
        signal.signal(s, signal.SIG_DFL)
    os.execvp(sys.argv[1], sys.argv[1:])


def transmettre(sig, _):
    try:
        os.killpg(pid, sig)
    except ProcessLookupError:
        pass


for s in SIGNAUX:
    signal.signal(s, transmettre)
vu, repondu, etat = b"", 0, None
while True:
    if select.select([fd], [], [], 1)[0]:
        try:
            data = os.read(fd, 4096)
        except OSError:
            break
        if not data:
            break
        sys.stdout.buffer.write(data.replace(b"\r", b""))
        sys.stdout.flush()
        vu += data
        while vu.count(b"Tapez OUI") > repondu:
            repondu += 1
            os.write(fd, (reponses.pop(0) if reponses else "non").encode() + b"\n")
    elif etat is None:
        fini, st = os.waitpid(pid, os.WNOHANG)
        if fini:
            etat = st
    else:
        break
if etat is None:
    etat = os.waitpid(pid, 0)[1]
sys.exit(128 + os.WTERMSIG(etat) if os.WIFSIGNALED(etat) else os.WEXITSTATUS(etat))
EOF

# ------------------------------------------------------------------ .env de « production » (factices)
secret() { local v; v=$(openssl rand -hex 32); [ -z "${GITHUB_ACTIONS:-}" ] || echo "::add-mask::$v" >&2; printf '%s\n' "$v" >> "$PRIVE/secrets"; printf '%s' "$v"; }
b64u() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
openssl ecparam -name prime256v1 -genkey -noout -out "$PRIVE/k.pem" || die "clé VAPID"
VPUB="$(openssl ec -in "$PRIVE/k.pem" -pubout -outform DER 2> /dev/null | tail -c 65 | b64u)"
VPRIV="$(openssl ec -in "$PRIVE/k.pem" -outform DER 2> /dev/null | dd bs=1 skip=7 count=32 2> /dev/null | b64u)"
printf '%s\n' "$VPRIV" >> "$PRIVE/secrets"
(
  umask 077
  {
    for n in APP_SECRET JWT_PASSPHRASE INTERNAL_API_SECRET INTERNAL_SECRET_IDENTITY_TO_BOARD INTERNAL_SECRET_BOARD_TO_SYMFONY \
      DB_PASSWORD DB_ROOT_PASSWORD IDENTITY_DB_PASSWORD BOARD_DB_PASSWORD NOTIFICATION_DB_PASSWORD \
      INTERNAL_SECRET_BOARD_TO_NOTIFICATION; do # ce dernier : exigé par notification depuis T0
      echo "$n=$(secret $n)"
    done
    echo "BOARD_GRANT_COMMENT_FILES=on"
    echo "WEB_PORT=$W_PORT"; echo "API_PORT=$A_PORT"; echo "DB_PORT=$D_PORT"
    echo "WEB_BIND=127.0.0.1"; echo "API_BIND=127.0.0.1"; echo "DB_BIND=127.0.0.1"
    echo "NOTIFICATION_VAPID_PUBLIC_KEY=$VPUB"
    echo "NOTIFICATION_VAPID_PRIVATE_KEY=$VPRIV"
    echo "NOTIFICATION_VAPID_SUBJECT=mailto:repetition@exemple.test"
    echo "COMPOSE_FILE=docker-compose.yml:docker-compose.notification-egress.yml:docker-compose.reh.yml"
    [ -z "${MAVEN_MIRROR_URL:-}" ] || echo "MAVEN_MIRROR_URL=$MAVEN_MIRROR_URL"
  } > "$PROD/.env"
  {
    echo "STORAGE_DRIVER=$STOCKAGE"
    if [ "$STOCKAGE" = s3 ]; then
      echo "AWS_S3_BUCKET=taskora-ci"; echo "AWS_S3_REGION=eu-west-3"; echo "AWS_S3_ENDPOINT=http://s3:9090"
      echo "AWS_S3_PREFIX=/ci-pref/"; echo "AWS_ACCESS_KEY_ID=ci-api-access-key-factice"; echo "AWS_SECRET_ACCESS_KEY=ci-api-secret-key-factice"
    fi
  } > "$PROD/backend/.env"
)
{
  echo "services:"
  if [ "$STOCKAGE" = s3 ]; then
    cat << 'EOF'
  s3:
    image: adobe/s3mock:5.2.3@sha256:ab01a6946750f451ca215a47e91030695b260e4003b8a5a6201d25029b8fca92
    environment:
      COM_ADOBE_TESTING_S3MOCK_STORE_INITIAL_BUCKETS: taskora-ci
      COM_ADOBE_TESTING_S3MOCK_STORE_REGION: eu-west-3
    networks: [backend]
EOF
  else
    echo "  converter: {}"
  fi
  echo "networks:"
  echo "  push_egress: {internal: true}"
  echo "  storage_egress: {internal: true}"
  echo "  import-egress: {internal: true}"
} > "$PROD/docker-compose.reh.yml"

t0=$(now)
dc build api web identity board jwt-public > "$OUT/logs/build-depart.log" 2>&1 || { tail -40 "$OUT/logs/build-depart.log"; die "construction des images de départ"; }
mkdir -p "$OUT/src-notif"
git -C "$REPO" archive "$NOTIF" services | tar -x -C "$OUT/src-notif" || die "archive de notification"
docker build --build-arg MAVEN_MIRROR_URL="${MAVEN_MIRROR_URL:-}" -f "$OUT/src-notif/services/notification-service/Dockerfile" \
  -t "$P-notification:latest" "$OUT/src-notif/services" > "$OUT/logs/build-notif.log" 2>&1 || { tail -30 "$OUT/logs/build-notif.log"; die "image de notification de départ"; }
ok "images de départ construites en $(elapsed "$t0") s"
STARTED=1
services=(database api converter web identity board notification)
[ "$STOCKAGE" != s3 ] || services=("${services[@]}" s3)
dc up -d --no-build "${services[@]}" > "$OUT/logs/up.log" 2>&1 || { tail -30 "$OUT/logs/up.log"; die "up -d"; }
wait_healthy database api identity board notification
docker exec "$(cid web)" taskora-upstream set IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 \
  BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board \
  NOTIFICATION_T1_UPSTREAM=notification:8080 NOTIFICATION_T2_UPSTREAM=notification:8080 > /dev/null 2>&1 || die "amonts de départ"
wait_route /api/health

# ------------------------------------------------------------------ correctif #109, comme en production
DCONF="${DOCKER_CONFIG:-$HOME/.docker}"
ENV_OPS=(env -u COMPOSE_FILE HOME="$OUT/home" DOCKER_CONFIG="$DCONF" PATH="$OUT/shims:$PATH"
  TASKORA_PROJECT="$P" TASKORA_CHECKOUT="$PROD" TASKORA_URL="$BASE")
mkdir -p "$OUT/correctif"
for f in correctif-corps.sh correctif-corps-board.yml session.sh; do
  cp "$OPS/$f" "$OUT/correctif/$f" || die "script du correctif : $f"
done
correctif() { # correctif MODE
  local j="$OUT/logs/correctif-$1.log"
  "${ENV_OPS[@]}" bash "$OUT/correctif/correctif-corps.sh" "$1" >> "$j" 2>&1 < /dev/null || { sed 's/^/    | /' "$j"; die "correctif-corps.sh $1"; }
  sed 's/^/    | /' "$j"
}
correctif nginx
correctif board
wait_route_401=$((SECONDS + 120))
until [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE/api/boards")" = 401 ]; do
  [ "$SECONDS" -lt "$wait_route_401" ] || die "board injoignable après le correctif"
  sleep 1
done
ok "correctif #109 en place (limite nginx, board avec sa surcouche)"

# ------------------------------------------------------------------ jeu de référence (API publique)
password="reh-$(openssl rand -hex 16)"
register() { curl -fsS -m 30 -H 'Content-Type: application/json' \
  --data "$(jq -nc --arg n "$1" --arg e "$2" --arg p "$password" '{name:$n,email:$e,password:$p}')" "$BASE/api/auth/register"; }
owner="$(register Alice alice-dc@exemple.test)" || die "inscription A"
bob="$(register Bruno bruno-dc@exemple.test)" || die "inscription B"
(umask 077; echo "Authorization: Bearer $(jq -r .token <<< "$owner")" > "$PRIVE/h-a"; echo "Authorization: Bearer $(jq -r .token <<< "$bob")" > "$PRIVE/h-b")
BOB="$(jq -r .user.id <<< "$bob")"
as_a() { curl -fsS -m 30 -H @"$PRIVE/h-a" -H 'Content-Type: application/json' --data "$2" "$BASE$1"; }
board="$(as_a /api/boards '{"title":"Repetition"}' | jq -er .id)" || die "tableau non créé"
list="$(as_a "/api/boards/$board/lists" '{"title":"Liste"}' | jq -er .id)" || die "liste non créée"
CARD="$(as_a "/api/lists/$list/cards" '{"title":"Carte"}' | jq -er .id)" || die "carte non créée"
as_a "/api/boards/$board/members" '{"email":"bruno-dc@exemple.test"}' > /dev/null || die "membre non ajouté"
as_a "/api/cards/$CARD/assignees" "{\"userId\":$BOB}" > /dev/null || die "membre non assigné"
ok "jeu de référence créé par les services de départ"

# ------------------------------------------------------------------ outils des étapes suivantes
# Lancements du MariaDB jetable, notés par le bouchon « docker » (arguments sans secret).
GOENV=("${ENV_OPS[@]}" PRECONTROLE_MIN_H=0 DC_DEPART="$DEPART" REH_RUN_JETABLE="$M/jetable.txt")
# Ctrl-C pendant « compose up » : le « up » du service nommé attend 8 s avant de partir et note qu'il a survécu.
cat > "$OUT/shims/docker" << EOF
#!/bin/bash
reel=$(command -v docker)
EOF
cat >> "$OUT/shims/docker" << 'EOF'
if [ -n "${REH_UP_LENT:-}" ] && [ ! -e "$REH_UP_LENT" ] && [ "${1:-}" = compose ] && [ "${!#}" = "${REH_UP_SERVICE:-}" ]; then
  case " $* " in
    *" --dry-run "*) ;;
    *" up -d --no-deps --no-build "*)
      echo debut > "$REH_UP_LENT"
      sleep 8
      echo survecu >> "$REH_UP_LENT"
      ;;
  esac
fi
if [ -n "${REH_RUN_JETABLE:-}" ] && [ "${1:-}" = run ]; then
  case " $* " in *-dc-restauration" "*) echo "$*" >> "$REH_RUN_JETABLE" ;; esac
fi
exec "$reel" "$@"
EOF
chmod +x "$OUT/shims/docker"
D_DC="$OUT/home/taskora-backups/deploiement-commun"
NUM=0
ARGS=()
REP=""
gs() { # script [VAR=val...] : joue un script avec ARGS ; sortie dans $G ; code dans $RC
  local script=$1
  shift
  NUM=$((NUM + 1))
  G="$OUT/logs/$(printf '%02d' "$NUM")-${script%.sh}.log"
  if [ -n "$REP" ]; then
    "${GOENV[@]}" "$@" REH_REPONSES="$REP" python3 -I "$OUT/shims/tty.py" bash "$OPS/$script" ${ARGS[@]+"${ARGS[@]}"} > "$G" 2>&1 < /dev/null
  else
    "${GOENV[@]}" "$@" bash "$OPS/$script" ${ARGS[@]+"${ARGS[@]}"} > "$G" 2>&1 < /dev/null
  fi
  RC=$?
  ARGS=()
  REP=""
  echo "----- $script (code $RC) : $(basename "$G")" >> "$OUT/journal.txt"
  sed 's/^/    | /' "$G"
}
dit() { grep -qF -- "$2" "$G" && ok "$1" || ko "$1 : « $2 » absent de $(basename "$G")"; }

conf_web() { docker exec "$(cid web)" cat /etc/nginx/conf.d/default.conf; }
fichier_amonts() { docker exec "$(cid web)" cat /etc/nginx/taskora-upstreams/upstreams.conf; }
variables_correctif() { docker inspect "$(cid board)" --format '{{range .Config.Env}}{{println .}}{{end}}' | grep -cE '^SPRING_(MVC_FORMCONTENT_FILTER|SERVLET_MULTIPART)_ENABLED=false$'; }
annonce_board() { docker exec "$(cid web)" curl -s -m 5 -o /dev/null -w '%{http_code}' -X PATCH -H 'Content-Type: application/x-www-form-urlencoded' -H 'Content-Length: 5000000' --data-binary '' http://board:8080/api/boards/1; }
annonce_web() { curl -s -m 5 -o /dev/null -w '%{http_code}' -X PATCH -H 'Content-Type: application/x-www-form-urlencoded' -H 'Content-Length: 3000000' --data-binary '' "$BASE/api/boards/1"; }
corps_annonces() { # libellé
  expect "$1 : corps annoncé sans jeton, board:8080" "$(annonce_board)" 401
  expect "$1 : corps annoncé sans jeton, extérieur" "$(annonce_web)" 413
}
depart_ids() { local s; for s in database converter; do docker inspect "$(cid "$s")" --format "$s {{.Id}} {{.State.StartedAt}}"; done; }
photo() { # images des cinq services, amonts, commit, .env, fichiers non suivis
  local s
  for s in api web identity board notification; do echo "$s $(image_de "$s")"; done
  show
  git -C "$PROD" rev-parse HEAD
  cksum < "$PROD/.env"
  cksum < "$PROD/note-non-suivie.txt"
  echo "default.conf $(conf_web | cksum)"
  echo "fichier-amonts $(fichier_amonts | cksum)"
  echo "board-correctif variables=$(variables_correctif) surcouche=$(docker inspect "$(cid board)" --format '{{index .Config.Labels "com.docker.compose.project.config_files"}}' | tr ',' '\n' | grep -c 'board\.override\.yml')"
  depart_ids
}
etat_de_depart() { # libellé : tout est revenu comme avant DC
  wait_healthy database api identity board notification
  wait_route /api/health
  wait_route /api/boards
  wait_route /api/notifications/unread-count
  wait_route /api/me
  photo > "$M/apres.txt"
  if diff "$M/depart.txt" "$M/apres.txt" > "$M/diff.txt"; then ok "$1 : état de départ retrouvé (images, amonts, checkout, .env, base non recréée)"
  else ko "$1 : écart avec l'état de départ : $(tr '\n' ' ' < "$M/diff.txt" | head -c 600)"; fi
  local s
  for s in attachment import; do
    [ -z "$(docker ps -aq --filter "name=^$P-$s-1\$")" ] && ok "$1 : $s retiré" || ko "$1 : conteneur $s encore présent"
  done
  [ -z "$(git -C "$PROD" status --porcelain --untracked-files=no)" ] && ok "$1 : checkout propre" || ko "$1 : fichiers suivis modifiés"
  corps_annonces "$1"
}
comment() { curl -s -m 10 -o /dev/null -w '%{http_code}' -H @"$PRIVE/h-a" -H 'Content-Type: application/json' --data "{\"content\":\"$1\"}" "$BASE/api/cards/$CARD/comments"; }

# Gardien, pendant toute la suite : jamais une ancienne image d'api ou de web tant que board a les nouvelles
# variables (adresses fixes, donc nouveaux secrets).
API_AVANT=$(image_de api)
WEB_AVANT=$(image_de web)
gardien() {
  local e a w
  while [ -f "$OUT/gardien" ]; do
    e=$(docker inspect "$(cid board)" --format '{{if .State.Running}}{{range .Config.Env}}{{println .}}{{end}}{{end}}' 2> /dev/null)
    if grep -qE '^(NOTIFICATION|STORAGE)_INTERNAL_URL=http' <<< "$e"; then
      a=$(docker inspect "$(cid api)" --format '{{if .State.Running}}{{.Image}}{{end}}' 2> /dev/null)
      w=$(docker inspect "$(cid web)" --format '{{if .State.Running}}{{.Image}}{{end}}' 2> /dev/null)
      [ "$a" != "$API_AVANT" ] || echo "$(date -u +%T) ancienne image d'api avec board nouveau" >> "$M/interdit.txt"
      [ "$w" != "$WEB_AVANT" ] || echo "$(date -u +%T) ancienne image de web avec board nouveau" >> "$M/interdit.txt"
    fi
    sleep 1
  done
}
: > "$M/interdit.txt"
touch "$OUT/gardien"
gardien &
PIDS="$!"

# ------------------------------------------------------------------ RB1 : variables, construction, portes
etape RB1 "variables, construction et pré-contrôle : aucun conteneur touché"
docker ps -aq --filter "label=com.docker.compose.project=$P" | sort > "$M/conteneurs-0.txt"
photo > "$M/depart.txt"
ARGS=("$STOCKAGE" "$IMPORT")
gs dc-variables.sh
expect "dc-variables, code" "$RC" 0
dit "secret de notification déjà en place" "INTERNAL_SECRET_BOARD_TO_NOTIFICATION : déjà posé"
cp "$PROD/.env" "$PRIVE/env-apres-variables"
sed -nE 's/^(ATTACHMENT|IMPORT)_DB_PASSWORD=//p; s/^INTERNAL_SECRET_[A-Z_]+=//p' "$PROD/.env" >> "$PRIVE/secrets"
if [ "$STOCKAGE" = s3 ]; then # ce que l'utilisateur ajoute à la main
  {
    echo "AWS_S3_BUCKET=taskora-ci"; echo "AWS_S3_REGION=eu-west-3"; echo "AWS_S3_ENDPOINT=http://s3:9090"; echo "AWS_S3_PREFIX=/ci-pref/"
    echo "ATTACHMENT_AWS_ACCESS_KEY_ID=ci-attachment-access-key-factice"; echo "ATTACHMENT_AWS_SECRET_ACCESS_KEY=ci-attachment-secret-key-factice"
  } >> "$PROD/.env"
fi
photo > "$M/depart.txt" # le .env porte désormais les variables de DC : il ne doit plus changer
corps_annonces "départ"

ARGS=("$SANS_107" "$STOCKAGE" "$IMPORT")
gs dc-precontrole.sh
expect "commit sans les protections, code" "$RC" 1
dit "commit sans #107 refusé" "ne contient pas #107"
dit "commit sans #110 refusé" "ne contient pas #110"
dit "commit sans la limite de 2 Mo refusé" "n'a pas la limite de 2 Mo"
correctif retour-nginx
ARGS=("$COMMIT" "$STOCKAGE" "$IMPORT")
gs dc-precontrole.sh
expect "web sans la limite, code" "$RC" 1
dit "web sans la limite : relevé rouge" "web sans la limite du correctif"
correctif nginx
photo > "$M/depart.txt"

ARGS=("$COMMIT" "$STOCKAGE" "$IMPORT")
gs dc-precontrole.sh
expect "pré-contrôle avant construction, code" "$RC" 1
dit "pré-contrôle : images exigées" "dc-construire.sh"
t0=$(now)
ARGS=("$COMMIT")
gs dc-construire.sh
expect "construction, code" "$RC" 0
log "DUREE construction des images : $(elapsed "$t0") s"
expect "conteneurs après construction" "$(docker ps -aq --filter "label=com.docker.compose.project=$P" | sort | cksum)" "$(cksum < "$M/conteneurs-0.txt")"
ARGS=("$COMMIT" "$STOCKAGE" "$IMPORT")
gs dc-precontrole.sh
expect "pré-contrôle, code" "$RC" 0
dit "pré-contrôle : taille de la base et bornes du jetable" "MariaDB jetable : tmpfs"
ARGS=("$COMMIT" "$STOCKAGE" "$IMPORT")
gs dc-deployer.sh
expect "sans compte rendu de répétition, code" "$RC" 1
dit "sans compte rendu : refus nommé" "REPETITION_DC"
ARGS=("$COMMIT" "$STOCKAGE" "$IMPORT")
gs dc-deployer.sh SANS_REPETITION=1 DRY=1
expect "DRY, code" "$RC" 0
photo > "$M/apres.txt"
diff "$M/depart.txt" "$M/apres.txt" > /dev/null && ok "DRY : rien n'a changé" || ko "DRY a changé l'état"

deployer() { # [VAR=val...] : dc-deployer avec les « OUI » tapés
  ARGS=("$COMMIT" "$STOCKAGE" "$IMPORT")
  REP=OUI,OUI,OUI,OUI
  gs dc-deployer.sh SANS_REPETITION=1 "$@"
}

# ------------------------------------------------------------------ RB2 : panne à chaque étape
etape RB2 "panne à chaque étape : retour automatique"
ETAPES="releve checkout base attachment import notification api web identity sondes board controles"
[ "$IMPORT" = avec-import ] || ETAPES="${ETAPES/ import / }"
for e in ${REH_PANNES:-$ETAPES}; do
  t0=$(now)
  deployer DC_PANNE="$e"
  expect "panne à « $e », code" "$RC" 1
  dit "panne à « $e » : annoncée" "PANNE SIMULEE : $e"
  case "$e" in
    releve) dit "panne à « $e » : rien à revenir" "rien n'a été recréé" ;;
    *) dit "panne à « $e » : retour confirmé" "RETOUR COMPLET" ;;
  esac
  etat_de_depart "panne à « $e »"
  expect "panne à « $e » : écriture par board ensuite" "$(comment "apres-$e")" 201
  log "DUREE cycle « $e » : $(elapsed "$t0") s"
done

deployer DC_PANNE=restauration
expect "sauvegarde qui perd des lignes, code" "$RC" 1
dit "sauvegarde qui perd des lignes : annoncée" "PANNE SIMULEE : restauration"
dit "sauvegarde qui perd des lignes : refusée" "sauvegarde non prouvée restaurable"
expect "MariaDB jetable retiré" "$(docker ps -aq --filter "name=^$P-dc-restauration\$" | wc -l | tr -d ' ')" 0
etat_de_depart "sauvegarde non restaurable"

# ------------------------------------------------------------------ RB3 : double Ctrl-C ; board sans retour
etape RB3 "double Ctrl-C pendant le déploiement ; retour de board impossible puis complété"
NUM=$((NUM + 1))
G="$OUT/logs/$(printf '%02d' "$NUM")-double-ctrl-c.log"
"${GOENV[@]}" SANS_REPETITION=1 DC_PANNE=web:attente REH_REPONSES=OUI,OUI,OUI,OUI \
  python3 -I "$OUT/shims/tty.py" bash "$OPS/dc-deployer.sh" "$COMMIT" "$STOCKAGE" "$IMPORT" > "$G" 2>&1 < /dev/null &
TTY=$!
PIDS="$PIDS $TTY"
end=$((SECONDS + 900))
until grep -q 'PANNE SIMULEE : web:attente' "$G" 2> /dev/null; do
  [ "$SECONDS" -lt "$end" ] && kill -0 "$TTY" 2> /dev/null || { sed 's/^/    | /' "$G"; die "l'étape web n'a pas été atteinte"; }
  sleep 2
done
kill -INT "$TTY"
sleep 2
kill -INT "$TTY"
wait "$TTY"
RC=$?
sed 's/^/    | /' "$G"
expect "double Ctrl-C, code" "$RC" 130
dit "double Ctrl-C : retour confirmé" "RETOUR COMPLET"
etat_de_depart "double Ctrl-C"

NUM=$((NUM + 1))
G="$OUT/logs/$(printf '%02d' "$NUM")-ctrl-c-pendant-up.log"
"${GOENV[@]}" SANS_REPETITION=1 REH_UP_LENT="$M/up-board.txt" REH_UP_SERVICE=board REH_REPONSES=OUI,OUI,OUI,OUI \
  python3 -I "$OUT/shims/tty.py" bash "$OPS/dc-deployer.sh" "$COMMIT" "$STOCKAGE" "$IMPORT" > "$G" 2>&1 < /dev/null &
TTY=$!
PIDS="$PIDS $TTY"
end=$((SECONDS + 900))
until [ -s "$M/up-board.txt" ]; do
  [ "$SECONDS" -lt "$end" ] && kill -0 "$TTY" 2> /dev/null || { sed 's/^/    | /' "$G"; die "« compose up » de board non atteint"; }
  sleep 1
done
kill -INT "$TTY"
wait "$TTY"
RC=$?
sed 's/^/    | /' "$G"
expect "Ctrl-C pendant compose up, code" "$RC" 130
expect "Ctrl-C pendant compose up : le « up » n'a pas été coupé" "$(tail -n 1 "$M/up-board.txt")" survecu
dit "Ctrl-C pendant compose up : retour confirmé" "RETOUR COMPLET"
etat_de_depart "Ctrl-C pendant compose up"

deployer DC_PANNE=controles DC_PANNE_RETOUR=board
expect "retour de board impossible, code" "$RC" 1
dit "retour partiel annoncé" "RETOUR PARTIEL"
[ "$(image_de api)" != "$API_AVANT" ] && [ "$(image_de web)" != "$WEB_AVANT" ] && ok "api et web gardent leurs nouvelles images" || ko "api ou web revenus alors que board n'est pas revenu"
gs dc-retour.sh
expect "retour relancé, code" "$RC" 0
dit "retour relancé : complet" "RETOUR COMPLET"
etat_de_depart "retour relancé"

# ------------------------------------------------------------------ RB4 : arrêt brutal, reprise, retour
etape RB4 "arrêts brutaux (preuve de restauration, après api), reprise, retour à la demande, correctif rejoué"
jetables() { docker ps -aq --filter "name=^$P-dc-restauration\$" | wc -l | tr -d ' '; }
deployer DC_PANNE=restauration:coupure
expect "arrêt brutal pendant la restauration, code" "$RC" 137
expect "arrêt brutal : la copie de la base reste dans le jetable" "$(jetables)" 1
ARGS=("$COMMIT" "$STOCKAGE" "$IMPORT")
gs dc-precontrole.sh
expect "pré-contrôle avec un jetable laissé, code" "$RC" 1
dit "pré-contrôle : jetable signalé" "le conteneur $P-dc-restauration existe"
gs dc-retour.sh
expect "retour après arrêt brutal pendant la restauration, code" "$RC" 0
dit "jetable retiré par le retour" "$P-dc-restauration retiré"
expect "plus de copie de la base" "$(jetables)" 0
etat_de_depart "arrêt brutal pendant la restauration"
deployer DC_PANNE=api:coupure
expect "arrêt brutal, code" "$RC" 137
[ "$(image_de api)" != "$API_AVANT" ] && ok "arrêt brutal : api recréée, rien n'est revenu seul" || ko "arrêt brutal : état inattendu"
deployer
expect "reprise, code" "$RC" 0
dit "reprise annoncée" "REPRISE"
dit "reprise : terminée" "DEPLOIEMENT COMMUN TERMINE"
VOL=$(docker inspect "$(cid web)" --format '{{range .Mounts}}{{if eq .Destination "/etc/nginx/taskora-upstreams"}}{{.Name}}{{end}}{{end}}')
volume() { docker run --rm --network none -v "$VOL:/u" --entrypoint sh "$P-web:latest" -c "$1"; }
docker stop "$(cid web)" > /dev/null || die "arrêt de web"
volume 'cp -p /u/upstreams.conf /u/repetition.sauve && echo "# abime" >> /u/upstreams.conf' || die "fichier d'amonts non abîmé"
ids_avant=$(docker ps -aq --filter "label=com.docker.compose.project=$P" | sort | cksum)
gs dc-retour.sh
expect "amonts illisibles partout, code" "$RC" 1
dit "amonts illisibles : refus" "amonts illisibles"
expect "amonts illisibles : aucun conteneur touché" "$(docker ps -aq --filter "label=com.docker.compose.project=$P" | sort | cksum)" "$ids_avant"
expect "amonts illisibles : checkout inchangé" "$(git -C "$PROD" rev-parse HEAD)" "$COMMIT"
volume 'mv /u/repetition.sauve /u/upstreams.conf' || die "fichier d'amonts non remis"
gs dc-retour.sh
expect "retour à la demande, web arrêté, code" "$RC" 0
dit "web arrêté : amonts lus dans le volume" "amonts lus dans le volume"
etat_de_depart "retour à la demande"
expect "écriture par board après retour" "$(comment apres-retour)" 201
# Après un retour de DC, le correctif doit rester maniable par son propre script (non modifié).
note() { grep -cF -- "$2" "$OUT/logs/correctif-$1.log" 2> /dev/null; }
correctif verifier
expect "après retour de DC, verifier : A en place" "$(note verifier 'A : en place')" 1
expect "après retour de DC, verifier : B en place" "$(note verifier 'B : en place')" 1
correctif retour-board
expect "après retour de DC, retour-board" "$(note retour-board 'B RETIREE')" 1
expect "board sans les variables du correctif" "$(variables_correctif)" 0
correctif board
expect "après retour de DC, board reposé" "$(note board 'B EN PLACE')" 2
wait_healthy board
wait_route /api/boards
expect "variables du correctif de nouveau posées" "$(variables_correctif)" 2
etat_de_depart "correctif rejoué après le retour de DC"
expect "écriture par board après le correctif rejoué" "$(comment apres-correctif)" 201

# ------------------------------------------------------------------ RB5 : déploiement complet sous trafic
etape RB5 "déploiement complet sous trafic"
read_loop() { # chemin fichier : environ 5 requêtes par seconde ; heure et corps de toute réponse inattendue
  local c corps="$PRIVE/corps-${2##*/}"
  while [ -f "$OUT/run" ]; do
    s="$(now)"
    : > "$corps"
    c=$(curl -s -m 2 -o "$corps" -w '%{http_code}' -H @"$PRIVE/h-a" "$BASE$1")
    echo "$s $c" >> "$2"
    [ "$c" = 200 ] ||
      echo "$(date -u +%Y-%m-%dT%H:%M:%SZ) $s $1 code=$c corps=$(head -c 400 "$corps" | tr '\r\n' '  ')" >> "$M/inattendus.txt"
    sleep 0.2
  done
}
# Journal de web AVANT et APRES sa recréation : un fichier par conteneur, suivi tant qu'il existe.
suivre_web() {
  local id vu="" n=0
  while [ -f "$OUT/run" ]; do
    id=$(docker inspect "$(cid web)" --format '{{.Id}}' 2> /dev/null)
    if [ -n "$id" ] && [ "$id" != "$vu" ]; then
      n=$((n + 1))
      vu=$id
      docker logs -f --timestamps "$id" > "$M/web-$n.log" 2>&1 &
    fi
    sleep 0.1
  done
  # shellcheck disable=SC2046 # un PID par argument
  kill $(jobs -p) 2> /dev/null
}
write_loop() {
  n=0
  while [ -f "$OUT/run" ]; do
    n=$((n + 1))
    s="$(now)"
    : > "$PRIVE/corps-commentaire"
    c=$(curl -s -m 10 -o "$PRIVE/corps-commentaire" -w '%{http_code}' -H @"$PRIVE/h-a" -H 'Content-Type: application/json' \
      --data "{\"content\":\"trafic-$n\"}" "$BASE/api/cards/$CARD/comments")
    echo "$s $c" >> "$M/sonde-commentaire.txt"
    [ "$c" = 201 ] ||
      echo "$(date -u +%Y-%m-%dT%H:%M:%SZ) $s commentaire code=$c corps=$(head -c 400 "$PRIVE/corps-commentaire" | tr '\r\n' '  ')" >> "$M/inattendus.txt"
    sleep 1
  done
}
touch "$OUT/run"
: > "$M/sonde-commentaire.txt"
: > "$M/inattendus.txt"
suivre_web &
PIDS="$PIDS $!"
ROUTES="page:/ sante:/api/health tableaux:/api/boards compte:/api/me notifications:/api/notifications/unread-count"
for r in $ROUTES; do
  : > "$M/sonde-${r%%:*}.txt"
  read_loop "${r#*:}" "$M/sonde-${r%%:*}.txt" &
  PIDS="$PIDS $!"
done
write_loop &
PIDS="$PIDS $!"
sleep 15
t0=$(now)
deployer
expect "déploiement complet, code" "$RC" 0
dit "terminé" "DEPLOIEMENT COMMUN TERMINE"
dit "sauvegarde prouvée restaurable" "restauration prouvée"
dit "après DC : corps annoncé refusé" "401 sur board:8080, 413 de l'extérieur"
log "DUREE déploiement (portes, sauvegarde, recréations, contrôles) : $(elapsed "$t0") s"
sleep 20
rm -f "${OUT:?}/run"
sleep 12
for r in $ROUTES commentaire:POST; do
  f="$M/sonde-${r%%:*}.txt"
  attendu=200
  [ "${r%%:*}" != commentaire ] || attendu=201
  l=$(awk -v ok="$attendu" '{ if ($2 != ok) { if (d == "") d = $1; e++ } else if (d != "") { x = $1 - d; if (x > m) m = x; t += x; d = "" } }
    END { printf "requêtes=%d en_échec=%d plus_longue_coupure=%.1f s cumul=%.1f s fini_en_échec=%s", NR, e, m, t, (d == "" ? "non" : "oui") }' "$f")
  log "COUPURE ${r%%:*} : $l ; codes $(awk '{print $2}' "$f" | sort | uniq -c | awk '{printf "%s×%s ", $2, $1}')"
  case "$l" in *"fini_en_échec=non") ok "${r%%:*} : rétabli" ;; *) ko "${r%%:*} : encore en échec à la fin" ;; esac
done
# Cause d'une réponse 4xx ou 5xx inattendue : la ligne du corps et celles de web au même moment, avant et après.
while read -r quand _ chemin code _; do
  log "INATTENDU $quand $chemin $code"
done < <(grep -E ' code=[45]' "$M/inattendus.txt")
grep -E ' code=[45]' "$M/inattendus.txt" | head -n 20 >> "$OUT/journal.txt"
grep -hE '"[A-Z]+ /api/[^ ]* HTTP/1\.[01]" (400|5[0-9][0-9]) ' "$M"/web-*.log 2> /dev/null | head -n 20 |
  while IFS= read -r l; do log "INATTENDU web : $l"; done
[ -s "$M/web-2.log" ] && ok "journal de web gardé avant et après sa recréation" || ko "journal de web après recréation absent"
CLES='^(IMPORT_T[12]_UPSTREAM|API_GATEWAY_UPSTREAM|GATEWAY_LOGIN_LIMIT)='
expect "amonts inchangés hors clés ajoutées" "$(show | grep -vE "$CLES" | cksum)" "$(grep -E '^[A-Z0-9_]+_(UPSTREAM|FREEZE|OWNER)=' "$M/depart.txt" | grep -vE "$CLES" | cksum)"
expect "clés d'import" "$(show | grep -c '^IMPORT_T[12]_UPSTREAM=api:80$')" 2
expect "gateway non routée" "$(show | grep -cxE 'API_GATEWAY_UPSTREAM=legacy|GATEWAY_LOGIN_LIMIT=off')" 2
expect "gateway non démarrée" "$(docker ps -aq --filter "name=^$P-gateway-1\$" | wc -l | tr -d ' ')" 0
expect "fichier d'amonts : lignes de la production inchangées" \
  "fichier-amonts $(fichier_amonts | grep -vE 'upstream_import_t[12] |upstream_api_gateway |gateway_login_limit ' | cksum)" "$(grep '^fichier-amonts ' "$M/depart.txt")"
corps_annonces "après DC"
expect "base et convertisseur non recréés" "$(depart_ids | cksum)" "$(tail -2 "$M/depart.txt" | cksum)"
expect "checkout sur le commit déployé" "$(git -C "$PROD" rev-parse HEAD)" "$COMMIT"
expect "fichier non suivi préservé" "$(cksum < "$PROD/note-non-suivie.txt")" "$(printf 'fichier non suivi à préserver\n' | cksum)"
expect "révision de l'image d'attachment (porte de T4)" "$(docker image inspect "$(image_de attachment)" --format '{{index .Config.Labels "org.opencontainers.image.revision"}}')" "$COMMIT"
l=$(head -n 1 "$M/jetable.txt")
case "$l" in *"--memory "*"--memory-swap "*":size="*) ok "MariaDB jetable lancé avec mémoire et tmpfs bornés" ;; *) ko "MariaDB jetable sans bornes : ${l:-non lancé}" ;; esac
expect "MariaDB jetable absent après DC" "$(jetables)" 0
expect "limite mémoire de board" "$(docker inspect "$(cid board)" --format '{{.HostConfig.Memory}}')" 1073741824
[ -s "$D_DC/dc-fin.txt" ] && [ -s "$OUT/home/taskora-backups/bascule-notification/dc-fin.txt" ] && ok "dc-fin.txt écrit" || ko "dc-fin.txt absent"
since=$(date -u +%Y-%m-%dT%H:%M:%SZ)
expect "écriture après DC" "$(comment final)" 201
sleep 30
n=$(docker logs --since "$since" "$(cid web)" 2>&1 | grep -cE '"POST /internal/notifications HTTP/1\.1" 200 [0-9]+ upstream=[0-9.]+:80/200')
[ "$n" -ge 1 ] && ok "board → web:8088 → Symfony en 200 ($n)" || ko "aucun appel interne par l'adresse fixe"
expect "outbox de board en attente ou en échec" "$(sql "SELECT COUNT(*) FROM board.outbox_message WHERE status <> 'DELIVERED' AND status <> 'HELD'")" 0
deployer
expect "relance après succès, code" "$RC" 0
dit "relance après succès : déjà fait" "DEJA TERMINE"

rm -f "${OUT:?}/gardien"
sleep 2
if [ -s "$M/interdit.txt" ]; then ko "ancienne image d'api ou de web avec board nouveau : $(head -3 "$M/interdit.txt" | tr '\n' ' ')"
else ok "jamais d'ancienne image d'api ou de web avec board nouveau (relevé chaque seconde)"; fi
# shellcheck disable=SC2046 # un identifiant de conteneur par argument
log "MEMOIRE (docker stats) : $(docker stats --no-stream --format '{{.Name}}={{.MemUsage}}' $(docker ps -q --filter "label=com.docker.compose.project=$P") | sed "s/$P-//; s/ \/ /\//" | tr '\n' ' ')"
log "DISQUE images : $(for s in api web identity board notification attachment import jwt-public; do docker image inspect "$P-$s:latest" --format "$s={{.Size}}" 2> /dev/null; done | awk -F= '{printf "%s=%.0f Mio ", $1, $2 / 1048576}')"
log "DISQUE $(docker system df --format '{{.Type}}={{.Size}}' | tr '\n' ' ')"
