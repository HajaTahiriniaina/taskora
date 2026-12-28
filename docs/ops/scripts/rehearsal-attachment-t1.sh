#!/bin/bash
# Répétition RB0-RB9 de la bascule T1 d'attachment sur PILE JETABLE, jamais « taskora ». Joue les VRAIS scripts
# (mesures-attachment-t1, go-attachment-t1, check-attachment-t1, et par eux session, commun-attachment,
# precontrole, check-t2) depuis une copie du dépôt, contre la pile jetable.
# Plan : docs/ops/plan-deploiement-attachment-P3-T0-T1.md. CI : .github/workflows/rehearsal-attachment-t1.yml
#
#   rehearsal-attachment-t1.sh s3      MinIO (contrôle la signature v4), clé propre à attachment
#   rehearsal-attachment-t1.sh local   volume uploads partagé avec api, ACL de l'uid 10003
#
# Etat de départ : celui qui suit le déploiement commun. Images du commit joué, IDENTITY, BOARD_T1..T5 et
# NOTIFICATION_T1 basculées, attachment démarré NON routé, COMPOSE_FILE avec la sortie de notification et la
# surcouche d'attachment du pilote.
#
# Variables facultatives : OUT, REH_PROJECT (préfixe taskora-attachment-t1-rehearsal obligatoire),
# REH_WEB_PORT, REH_API_PORT, REH_DB_PORT, KEEP=1. Secrets générés ici, jamais affichés ; aucun .env existant
# lu. Sous Linux, sysctl, date et df (syntaxe macOS des scripts de go) sont remplacés par des doublures.
# Code de sortie : 0 tous les critères tenus, 1 sinon.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
# shellcheck disable=SC2015 # « test && ok || ko » : ok et ko réussissent toujours
set -u -o pipefail

MODE="${1:-}"
P="${REH_PROJECT:-taskora-attachment-t1-rehearsal}"
W_PORT="${REH_WEB_PORT:-19780}"
A_PORT="${REH_API_PORT:-19781}"
D_PORT="${REH_DB_PORT:-19618}"
MINIO=bitnamilegacy/minio@sha256:451fe6858cb770cc9d0e77ba811ce287420f781c7c1b806a386f6896471a349c

refuse() { echo "REFUS : $*" >&2; exit 1; }
# ------------------------------------------------------------------ gardes, avant toute commande Docker
case "$MODE" in s3 | local) ;; *) refuse "usage : rehearsal-attachment-t1.sh s3|local" ;; esac
case "$P" in
  taskora-attachment-t1-rehearsal | taskora-attachment-t1-rehearsal-*) ;;
  *) refuse "projet « $P » : seul un projet taskora-attachment-t1-rehearsal est admis (jamais « taskora »)" ;;
esac
for port in "$W_PORT" "$A_PORT" "$D_PORT"; do
  case "$port" in
    '' | *[!0-9]*) refuse "port non numérique" ;;
    8080 | 8081 | 8088 | 3307) refuse "port $port réservé à la pile d'exploitation" ;;
  esac
done
for tool in docker git jq curl openssl perl awk python3; do
  command -v "$tool" > /dev/null || refuse "outil absent : $tool"
done

REPO="$(cd "$(dirname "$0")/../../.." && pwd)"
OUT="${OUT:-$(mktemp -d "${TMPDIR:-/tmp}/rehearsal-attachment-t1.XXXXXX")}"
mkdir -p "$OUT/logs" "$OUT/home" "$OUT/shims"
chmod 700 "$OUT/home"
PRIVE="$(mktemp -d "${TMPDIR:-/tmp}/reh-at1-prive.XXXXXX")" # jetons, secrets, fichiers : jamais publié
: > "$OUT/journal.txt"
: > "$OUT/resultats.txt"
FAILS=0
STARTED=0
RB=RB0
RB_FAILS=0
GO_PID=""
DL_PID=""
SONDE_PIDS=""

log() { echo "$(date -u +%H:%M:%S) [$RB] $*" | tee -a "$OUT/journal.txt"; }
ok() { log "OK    $*"; }
ko() { log "ECHEC $*"; FAILS=$((FAILS + 1)); RB_FAILS=$((RB_FAILS + 1)); }
die() { ko "$* (arrêt)"; exit 1; }
expect() { if [ "$2" = "$3" ]; then ok "$1 = $2"; else ko "$1 = $2, attendu $3"; fi; }
fin_etape() { echo "$RB $([ "$RB_FAILS" = 0 ] && echo REUSSIE || echo "ECHEC ($RB_FAILS)")" >> "$OUT/resultats.txt"; }
etape() { fin_etape; RB=$1; RB_FAILS=0; shift; log "=== $*"; }
now() { perl -MTime::HiRes=time -e 'printf "%.3f", time'; }
elapsed() { awk -v a="$1" -v b="$(now)" 'BEGIN{printf "%.2f", b - a}'; }
# nombre MOTIF COMMANDE... : « illisible » si la commande échoue (un 0 serait un faux vert).
nombre() {
  local motif=$1 l
  shift
  l="$("$@" 2>&1)" || { echo illisible; return; }
  grep -c -- "$motif" <<< "$l"
}

# ------------------------------------------------------------------ pile
export COMPOSE_PROJECT_NAME="$P"
F="$OUT/prod"
if [ "$MODE" = s3 ]; then SURCOUCHE=docker-compose.attachment-s3.yml; else SURCOUCHE=docker-compose.attachment-local.yml; fi
export COMPOSE_FILE="$F/docker-compose.yml:$F/docker-compose.notification-egress.yml:$F/$SURCOUCHE:$F/docker-compose.reh.yml"
unset COMPOSE_PROFILES
PROFILS=(--profile identity --profile board --profile notification --profile attachment)
dc() { (cd "$F" && docker compose "${PROFILS[@]}" "$@"); }
cid() { echo "$P-$1-1"; }
health() { docker inspect -f '{{.State.Health.Status}}' "$(cid "$1")" 2> /dev/null; }
wait_healthy() {
  end=$((SECONDS + 600))
  for svc in "$@"; do
    until [ "$(health "$svc")" = healthy ]; do
      [ "$SECONDS" -lt "$end" ] || die "$svc pas « healthy » après 10 min"
      sleep 1
    done
  done
}
show() { dc exec -T web taskora-upstream show < /dev/null; }
amont() { local a; a="$(show)" || { echo illisible; return; }; printf '%s\n' "$a" | sed -n "s/^$1=//p"; }
T1() { amont ATTACHMENT_T1_UPSTREAM; }

cleanup() {
  status=$?
  trap - EXIT INT TERM
  [ -z "$GO_PID" ] || kill -TERM -- "-$GO_PID" 2> /dev/null
  [ -z "$DL_PID" ] || kill "$DL_PID" 2> /dev/null
  # shellcheck disable=SC2086
  [ -z "$SONDE_PIDS" ] || kill $SONDE_PIDS 2> /dev/null
  fin_etape
  if [ "$STARTED" = 1 ]; then
    dc logs --no-color --timestamps > "$PRIVE/compose.log" 2>&1
    grep -E ' (ERROR|WARN) ' "$PRIVE/compose.log" | grep -E "^(attachment|board|identity|notification)" | cut -c1-200 | sed -E 's#[0-9a-f]{32}#X#g' > "$OUT/logs/erreurs-services.log"
    if [ "${KEEP:-0}" != 1 ]; then
      RB=RB9
      RB_FAILS=0
      log "=== nettoyage : down -v de $P"
      dc down -v --remove-orphans --rmi local > "$OUT/logs/down.log" 2>&1 || ko "down -v en échec"
      expect "conteneurs restants" "$(nombre . docker ps -aq --filter "label=com.docker.compose.project=$P")" 0
      expect "volumes restants" "$(nombre . docker volume ls -q --filter "label=com.docker.compose.project=$P")" 0
      expect "réseaux restants" "$(nombre . docker network ls -q --filter "label=com.docker.compose.project=$P")" 0
      fin_etape
    fi
  fi
  rm -rf "$PRIVE"
  echo "===== RESULTATS ($MODE)" | tee -a "$OUT/journal.txt"
  tee -a "$OUT/journal.txt" < "$OUT/resultats.txt"
  echo "échecs : $FAILS ; journaux : $OUT" | tee -a "$OUT/journal.txt"
  [ "$status" -ne 0 ] || [ "$FAILS" = 0 ] || status=1
  exit "$status"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

# ------------------------------------------------------------------ RB0 : état qui suit le déploiement commun
log "=== pile neuve $P, pilote $MODE (ports $W_PORT, $A_PORT, $D_PORT)"
[ "$(nombre . docker ps -aq --filter "label=com.docker.compose.project=$P")" = 0 ] || die "des conteneurs du projet $P existent déjà (ou docker illisible)"
git clone -q "$REPO" "$F" || die "copie du dépôt"
git -C "$F" checkout -q --detach "$(git -C "$REPO" rev-parse HEAD)" || die "copie du dépôt : commit"
rm -f "$F"/docs/reviews/*repetition-attachment-t1*.md
OPS="$F/docs/ops/scripts"
log "code et scripts joués : commit $(git -C "$F" rev-parse --short HEAD)"

if [ "$(uname)" = Linux ]; then
  cat > "$OUT/shims/date" << 'EOF'
#!/bin/bash
# Doublure de la syntaxe BSD utilisée par les scripts de go (-v-1H, -j -f, -r SECONDES).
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
fi
# Doublure de panne devant docker, pour les scripts de go seulement : sans variable REH_*, appel tel quel.
printf '#!/bin/bash\nREEL=%q\n' "$(command -v docker)" > "$OUT/shims/docker"
cat >> "$OUT/shims/docker" << 'EOF'
if [ -n "${REH_AJOUT:-}" ] && [ "${1:-}" = logs ]; then
  case "${!#}" in
    *-"$REH_AJOUT_DE"-1)
      "$REEL" "$@"
      rc=$?
      printf '%s\n' "$REH_AJOUT"
      exit "$rc"
      ;;
  esac
fi
exec "$REEL" "$@"
EOF
chmod +x "$OUT/shims/"*

SECRETS=(APP_SECRET JWT_PASSPHRASE INTERNAL_API_SECRET INTERNAL_SECRET_IDENTITY_TO_BOARD INTERNAL_SECRET_BOARD_TO_SYMFONY INTERNAL_SECRET_BOARD_TO_ATTACHMENT INTERNAL_SECRET_BOARD_TO_NOTIFICATION DB_PASSWORD DB_ROOT_PASSWORD IDENTITY_DB_PASSWORD BOARD_DB_PASSWORD ATTACHMENT_DB_PASSWORD NOTIFICATION_DB_PASSWORD)
for n in "${SECRETS[@]}"; do
  export "$n=$(openssl rand -hex 32)"
  [ -z "${GITHUB_ACTIONS:-}" ] || echo "::add-mask::${!n}"
done
MU="u$(openssl rand -hex 8)" MP="$(openssl rand -hex 20)" # administrateur MinIO, clé d'api
AU="a$(openssl rand -hex 8)" AP="$(openssl rand -hex 20)" # clé propre à attachment
KMS="$(openssl rand -base64 32)"
[ -z "${GITHUB_ACTIONS:-}" ] || for n in "$MU" "$MP" "$AU" "$AP" "$KMS"; do echo "::add-mask::$n"; done

# « backend/.env » (api) et « .env » racine (attachment) de la pile jetable : écrits ici, comme l'utilisateur
# le fait en production.
(umask 077
  if [ "$MODE" = s3 ]; then
    printf 'STORAGE_DRIVER=s3\nAWS_S3_BUCKET=taskora-reh\nAWS_S3_REGION=eu-west-3\nAWS_S3_ENDPOINT=http://s3:9000\nAWS_S3_PREFIX=pref\nAWS_ACCESS_KEY_ID=%s\nAWS_SECRET_ACCESS_KEY=%s\n' "$MU" "$MP" > "$F/backend/.env"
  else
    printf 'STORAGE_DRIVER=local\n' > "$F/backend/.env"
  fi)
env_racine() { # env_racine PILOTE PREFIXE CLE SECRET : les variables de stockage d'attachment
  (umask 077
    if [ "$1" = s3 ]; then
      printf 'STORAGE_DRIVER=s3\nAWS_S3_BUCKET=taskora-reh\nAWS_S3_REGION=eu-west-3\nAWS_S3_ENDPOINT=http://s3:9000\nAWS_S3_PREFIX=%s\nATTACHMENT_AWS_ACCESS_KEY_ID=%s\nATTACHMENT_AWS_SECRET_ACCESS_KEY=%s\n' "$2" "$3" "$4" > "$F/.env"
    else
      printf 'STORAGE_DRIVER=local\n' > "$F/.env"
    fi)
}
env_bon() { env_racine "$MODE" pref "$AU" "$AP"; }
env_bon

if [ "$MODE" = s3 ]; then
  (umask 077; cat > "$F/docker-compose.reh.yml" << EOF
services:
  s3:
    image: $MINIO
    environment:
      MINIO_ROOT_USER: $MU
      MINIO_ROOT_PASSWORD: $MP
      MINIO_DEFAULT_BUCKETS: taskora-reh
      MINIO_REGION_NAME: eu-west-3
      # Symfony et attachment écrivent avec ServerSideEncryption AES256 : MinIO exige une clé KMS.
      MINIO_KMS_SECRET_KEY: reh-cle:$KMS
    networks: [backend]
EOF
  )
else
  echo "services: {}" > "$F/docker-compose.reh.yml"
fi

export WEB_PORT="$W_PORT" API_PORT="$A_PORT" DB_PORT="$D_PORT" WEB_BIND=127.0.0.1 API_BIND=127.0.0.1 DB_BIND=127.0.0.1
export BOARD_GRANT_COMMENT_FILES=on
export TASKORA_PROJECT="$P" TASKORA_CHECKOUT="$F" TASKORA_URL="http://127.0.0.1:$W_PORT" PRECONTROLE_MIN_H=0 ATT_MARGE=0
export IMPORT_ATTENTE_S=2 # attente d'un import en cours, bornée court en répétition
BASE="$TASKORA_URL"
DCONF="${DOCKER_CONFIG:-$HOME/.docker}"
# Les scripts de go écrivent sous $HOME/taskora-backups : HOME isolé.
GOENV=(env HOME="$OUT/home" DOCKER_CONFIG="$DCONF" PATH="$OUT/shims:$PATH")
DA="$OUT/home/taskora-backups/bascule-attachment"
DB="$OUT/home/taskora-backups/bascule-board-2026-12"
mkdir -p "$DA" "$DB"
chmod 700 "$DA" "$DB"

N=0
ARGS=()
gs() { # script [VAR=val...] : joue un script (ARGS en arguments) ; sortie dans $G ; code dans $RC
  local script=$1
  shift
  N=$((N + 1))
  G="$OUT/logs/$(printf '%02d' "$N")-${script%.sh}.log"
  "${GOENV[@]}" "$@" bash "$OPS/$script" ${ARGS[@]+"${ARGS[@]}"} > "$G" 2>&1 < /dev/null
  RC=$?
  ARGS=()
  echo "----- $script (code $RC) : $(basename "$G")" >> "$OUT/journal.txt"
  sed 's/^/    | /' "$G"
}
dit() { grep -qF -- "$2" "$G" && ok "$1" || ko "$1 : « $2 » absent de $(basename "$G")"; }
refus() { # libellé texte : le dernier script a refusé (code 1) pour cette raison, sans rien commuter
  expect "$1, code" "$RC" 1
  dit "$1" "$2"
  expect "$1 : T1 reste sur Symfony" "$(T1)" api:80
}
lancer() { # nom [VAR=val...] : go-attachment-t1.sh dans son propre groupe de processus, en arrière-plan
  N=$((N + 1))
  G="$OUT/logs/$(printf '%02d' "$N")-$1.log"
  shift
  : > "$G"
  # INT est ignoré dans un travail d'arrière-plan : rétabli avant exec pour simuler Ctrl-C.
  "${GOENV[@]}" "$@" perl -e 'use POSIX qw(setsid); setsid(); $SIG{INT} = "DEFAULT"; exec @ARGV or die' \
    bash "$OPS/go-attachment-t1.sh" >> "$G" 2>&1 < /dev/null &
  GO_PID=$!
}
attendre() { # description commande... : jusqu'à ce que la commande réussisse, script toujours en cours
  local quoi=$1 end=$((SECONDS + 900))
  shift
  until "$@"; do
    [ "$SECONDS" -lt "$end" ] && kill -0 "$GO_PID" 2> /dev/null || { cat "$G"; die "$(basename "$G") : $quoi n'a pas eu lieu"; }
    sleep 0.3
  done
}
contient() { grep -qF -- "$1" "$G"; }
fin_lancement() {
  wait "$GO_PID"
  RC=$?
  GO_PID=""
  echo "----- $(basename "$G") (code $RC)" >> "$OUT/journal.txt"
  sed 's/^/    | /' "$G"
}

t0="$(now)"
SERVICES=(api web identity board notification attachment jwt-public)
[ "$MODE" = s3 ] || SERVICES+=(uploads-acl)
dc build "${SERVICES[@]}" > "$OUT/logs/build.log" 2>&1 || { tail -40 "$OUT/logs/build.log"; die "construction des images"; }
ok "images construites en $(elapsed "$t0") s"
STARTED=1
mc() { dc exec -T s3 mc "$@" < /dev/null; }
# L'image bitnami lance une instance provisoire (création du compartiment), l'arrête, puis lance la définitive :
# MinIO n'est prêt qu'après dix réponses de suite, vues depuis le réseau de la pile.
attendre_minio() {
  local n=0
  end=$((SECONDS + 180))
  until [ "$n" -ge 10 ]; do
    if mc alias set l http://s3:9000 "$MU" "$MP" > /dev/null 2>&1 && mc ls l/taskora-reh > /dev/null 2>&1; then n=$((n + 1)); else n=0; fi
    [ "$SECONDS" -lt "$end" ] || die "MinIO ou son compartiment indisponible après 3 min"
    sleep 1
  done
}
if [ "$MODE" = s3 ]; then
  dc up -d s3 > "$OUT/logs/up-s3.log" 2>&1 || { tail -20 "$OUT/logs/up-s3.log"; die "MinIO"; }
  attendre_minio
  mc admin user add l "$AU" "$AP" > /dev/null 2>&1 && mc admin policy attach l readwrite --user "$AU" > /dev/null 2>&1 || die "clé propre à attachment"
  ok "MinIO prêt, clé distincte créée"
fi
dc up -d --no-build database api converter web identity board notification attachment > "$OUT/logs/up.log" 2>&1 || { tail -30 "$OUT/logs/up.log"; die "up -d"; }
wait_healthy database api identity board notification attachment
dc exec -T web taskora-upstream set IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 \
  BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board \
  NOTIFICATION_T1_UPSTREAM=notification:8080 > /dev/null < /dev/null || die "amonts de départ"
attendre_sante() {
  end=$((SECONDS + 300))
  until [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE/api/health")" = 200 ]; do
    [ "$SECONDS" -lt "$end" ] || die "web ne répond pas"
    sleep 1
  done
}
attendre_sante

# ------------------------------------------------------------------ jeu de référence (API publique, Symfony)
password="reh-$(openssl rand -hex 16)"
reg="$(curl -fsS -m 30 -H 'Content-Type: application/json' \
  --data "$(jq -nc --arg p "$password" '{name:"Alice",email:"alice-at1@exemple.test",password:$p}')" "$BASE/api/auth/register")" || die "inscription"
(umask 077; echo "Authorization: Bearer $(jq -r .token <<< "$reg")" > "$PRIVE/h")
poster() { curl -fsS -m 60 -H @"$PRIVE/h" -H 'Content-Type: application/json' --data "$2" "$BASE$1"; }
BOARD="$(poster /api/boards '{"title":"Repetition"}' | jq -er .id)" || die "tableau"
LISTE="$(poster "/api/boards/$BOARD/lists" '{"title":"Liste"}' | jq -er .id)" || die "liste"
CARTE="$(poster "/api/lists/$LISTE/cards" '{"title":"Carte"}' | jq -er .id)" || die "carte"
televerser() { curl -fsS -m 300 -H @"$PRIVE/h" -F "file=@$1" "$BASE/api/cards/$CARTE/attachments"; }
python3 -I - "$PRIVE" << 'EOF' || die "fichiers d'essai"
import os, struct, sys, zlib
d = sys.argv[1]
def png(n):
    raw = b"".join(b"\x00" + os.urandom(3 * 64) for _ in range(64))
    c = lambda t, b: struct.pack(">I", len(b)) + t + b + struct.pack(">I", zlib.crc32(t + b))
    open(f"{d}/nom-sentinelle-image{n}.png", "wb").write(b"\x89PNG\r\n\x1a\n" + c(b"IHDR", struct.pack(">IIBBBBB", 64, 64, 8, 2, 0, 0, 0)) + c(b"IDAT", zlib.compress(raw)) + c(b"IEND", b""))
for n in range(5):
    png(n)
open(f"{d}/nom-sentinelle-tableur.csv", "w").write("a;b\n1;2\n")
with open(f"{d}/nom-sentinelle-gros.bin", "wb") as f:
    for _ in range(100):
        f.write(os.urandom(1048576))
EOF
for i in 0 1 2 3 4; do r="$(televerser "$PRIVE/nom-sentinelle-image$i.png")" || { dc logs --no-color --no-log-prefix api 2>&1 | grep -E "Uncaught|CRITICAL" | sed -E "s#[0-9a-f]{32}#X#g" | tail -3 | cut -c1-600; die "téléversement d'image"; }; done
IMG_URL="$(jq -er .url <<< "$r")"
CSV_ID="$(televerser "$PRIVE/nom-sentinelle-tableur.csv" | jq -er .id)" || die "téléversement CSV"
r="$(televerser "$PRIVE/nom-sentinelle-gros.bin")" || die "téléversement de 100 Mio"
GROS_ID="$(jq -er .id <<< "$r")"
GROS_URL="$(jq -er .url <<< "$r")"
GROS_SHA="$(openssl dgst -sha256 -r "$PRIVE/nom-sentinelle-gros.bin" | cut -d' ' -f1)"
ok "jeu de référence : 5 images, 1 CSV, 1 fichier de 100 Mio, téléversés par Symfony"
"${GOENV[@]}" D="$DB" bash -c '. "$1/session.sh" && verify_baseline t5' sh "$OPS" > "$OUT/logs/board-baseline.log" 2>&1
grep -qx 'exit=0' "$OUT/logs/board-baseline.log" && [ -s "$DB/verify-t5/baseline.json" ] && ok "référence verify de board" || { tail -20 "$OUT/logs/board-baseline.log"; die "référence verify de board"; }
# La fenêtre jugée par le go commence au dernier démarrage : les 502 du démarrage de la pile en sortent.
dc restart web > "$OUT/logs/restart-web.log" 2>&1 || die "redémarrage de web"
attendre_sante
sleep 2

# telecharger FICHIER CHEMIN DEBIT : en arrière-plan ; FICHIER.fin apparaît à la fin
telecharger() {
  rm -f "$PRIVE/$1" "$PRIVE/$1.fin"
  (curl -s -m 600 -L --limit-rate "$3" -H @"$PRIVE/h" -o "$PRIVE/$1" -w '%{http_code}' "$BASE$2" > "$PRIVE/$1.code"; : > "$PRIVE/$1.fin") &
  DL_PID=$!
}
en_cours() { [ ! -f "$PRIVE/$1.fin" ]; }
controle_telechargement() { # libellé fichier
  wait "$DL_PID"
  DL_PID=""
  expect "$1 : code" "$(cat "$PRIVE/$2.code")" 200
  expect "$1 : 100 Mio identiques" "$(openssl dgst -sha256 -r "$PRIVE/$2" | cut -d' ' -f1)" "$GROS_SHA"
  rm -f "$PRIVE/$2"
}
recreer_attachment() {
  dc up -d --no-deps --no-build attachment > /dev/null 2>&1
  wait_healthy attachment
  sleep 2
}

# ------------------------------------------------------------------ RB1 : portes, sans rien commuter
etape RB1 "mesures, portes et pannes avant bascule : aucun refus ne commute"
gs go-attachment-t1.sh DRY=1 SANS_REPETITION=1
refus "sans mesures" "mesures absentes ou rouges"
gs mesures-attachment-t1.sh
expect "mesures, code" "$RC" 0
dit "verdict des mesures" "VERDICT_T1=OK"
dit "pilote relevé" "Q1 pilote=$MODE"
dit "M12 mesurée" "M12 n=200"
sql() { dc exec -T database sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -uroot -N -B -e "$1"' sh "$1" < /dev/null || die "requête de répétition"; }
# Mesures de plus de 24 h : refusées par le go.
cp "$DA/mesures-attachment-t1.txt" "$PRIVE/mesures.ok"
perl -pi -e 's/^MESURES_EPOCH=(\d+)$/"MESURES_EPOCH=" . ($1 - 90000)/e' "$DA/mesures-attachment-t1.txt"
gs go-attachment-t1.sh DRY=1 SANS_REPETITION=1
refus "mesures de plus de 24 h" "mesures de plus de 24 h"
cp "$PRIVE/mesures.ok" "$DA/mesures-attachment-t1.txt"
# M3 non nul : la dérogation exige la référence d'une décision écrite, affichée par le go.
sql "UPDATE taskora.attachment SET storage_key=CONCAT('x-',storage_key) WHERE id=$CSV_ID"
gs mesures-attachment-t1.sh
expect "M3 non nul sans dérogation, code" "$RC" 1
dit "verdict rouge" "VERDICT_T1=ROUGE"
gs mesures-attachment-t1.sh DEROGATION_M3_M6=1
expect "dérogation sans référence, code" "$RC" 1
dit "référence exigée" "référence d'une décision écrite"
gs mesures-attachment-t1.sh DEROGATION_M3_M6=D-REH-ABSENTE
expect "référence inconnue, code" "$RC" 1
dit "référence inconnue refusée" "absente de docs/specs/decisions.md"
# La ligne citée doit nommer M3 ou M6 : le nom de la référence lui-même ne compte pas.
printf '\n- **D-REH-M3-MUET** : décision factice sur un autre sujet (M30, M36).\n' >> "$F/docs/specs/decisions.md"
gs mesures-attachment-t1.sh DEROGATION_M3_M6=D-REH-M3-MUET
expect "décision qui ne nomme ni M3 ni M6, code" "$RC" 1
dit "décision hors sujet refusée" "ne nomme ni M3 ni M6"
printf '\n- **D-REH-M6** : décision factice de répétition, M6 acceptée.\n' >> "$F/docs/specs/decisions.md"
gs mesures-attachment-t1.sh DEROGATION_M3_M6=D-REH-M6
expect "décision qui nomme M6, code" "$RC" 0
dit "décision M6 acceptée" "DEROGATION_M3_M6=D-REH-M6"
printf '\n- **D-REH-M3** : décision factice de répétition, M3 acceptée.\n' >> "$F/docs/specs/decisions.md"
gs mesures-attachment-t1.sh DEROGATION_M3_M6=D-REH-M3
expect "dérogation référencée, code" "$RC" 0
gs go-attachment-t1.sh DRY=1 SANS_REPETITION=1
expect "go avec dérogation, code" "$RC" 0
dit "dérogation affichée par le go" "dérogation M3/M6 : D-REH-M3"
sql "UPDATE taskora.attachment SET storage_key=SUBSTRING(storage_key,3) WHERE id=$CSV_ID"
gs mesures-attachment-t1.sh
expect "mesures après remise en état, code" "$RC" 0
# Base sans image, puis image non servie : rouge, jamais vert.
sql "UPDATE taskora.attachment SET storage_key=CONCAT(storage_key,'.reh') WHERE storage_key REGEXP '[.](png|jpg|gif|webp)\$'"
gs go-attachment-t1.sh DRY=1 SANS_REPETITION=1
refus "aucune image en base" "aucune image en base"
sql "UPDATE taskora.attachment SET storage_key=LEFT(storage_key,CHAR_LENGTH(storage_key)-4) WHERE storage_key LIKE '%.reh'"
c="$("${GOENV[@]}" bash -c '. "$1/session.sh" > /dev/null && . "$1/commun-attachment.sh" && att_cles_images() { echo absent.png; } && att_latence 5' sh "$OPS" 2>&1 < /dev/null)"
expect "image en 404, code de la mesure" "$?" 1
grep -q 'code 404' <<< "$c" && ok "404 rapide signalé" || ko "404 rapide non signalé : $c"
# La configuration résolue doit garder la sortie réseau de notification.
gs go-attachment-t1.sh DRY=1 SANS_REPETITION=1 COMPOSE_FILE="$F/docker-compose.yml:$F/$SURCOUCHE:$F/docker-compose.reh.yml"
refus "surcouche de notification oubliée" "push_egress"
gs go-attachment-t1.sh DRY=1
refus "sans compte rendu de répétition" "aucun compte rendu de répétition"
gs go-attachment-t1.sh DRY=1 SANS_REPETITION=1
expect "DRY, code" "$RC" 0
dit "DRY : portes vertes" "DRY : portes vertes"
dit "sortie de notification gardée" "push_egress gardé"
dit "image ancienne éprouvée" "image ancienne servie par attachment"
dit "stockage comparé" "stockage identique pour api et attachment ; pilote : $MODE"
[ ! -d "$DA/verify-at1" ] && [ -z "$(ls "$DA"/dump-* 2> /dev/null)" ] && ok "DRY : ni sauvegarde ni référence" || ko "DRY a écrit une sauvegarde ou une référence"
dc stop attachment > /dev/null 2>&1
gs go-attachment-t1.sh SANS_REPETITION=1
refus "attachment arrêté" "attachment n'est pas sain"
recreer_attachment
if [ "$MODE" = s3 ]; then env_racine s3 autre "$AU" "$AP"; else env_racine s3 pref "$AU" "$AP"; fi
recreer_attachment
gs go-attachment-t1.sh SANS_REPETITION=1
refus "stockage différent d'api" "stockage différent"
if [ "$MODE" = s3 ]; then
  env_racine s3 pref "$MU" "$MP"
  recreer_attachment
  gs go-attachment-t1.sh SANS_REPETITION=1
  refus "clé d'accès partagée avec api" "utilise la clé d'accès d'api"
fi
env_bon
recreer_attachment
if [ "$MODE" = s3 ]; then
  # En pause et non arrêté : un redémarrage relancerait l'instance provisoire.
  dc pause s3 > /dev/null 2>&1 || die "pause de MinIO"
  gs go-attachment-t1.sh SANS_REPETITION=1
  refus "stockage muet" "ne donne pas accès à un objet réel"
  dc unpause s3 > /dev/null 2>&1 || die "reprise de MinIO"
  attendre_minio
  # Clé en lecture seule : l'objet reste accessible, l'écriture de contrôle échoue.
  mc admin policy detach l readwrite --user "$AU" > /dev/null 2>&1 && mc admin policy attach l readonly --user "$AU" > /dev/null 2>&1 || die "politique en lecture seule"
  gs go-attachment-t1.sh SANS_REPETITION=1
  refus "clé sans droit d'écriture" "storage-check en échec"
  mc admin policy detach l readonly --user "$AU" > /dev/null 2>&1 && mc admin policy attach l readwrite --user "$AU" > /dev/null 2>&1 || die "politique rétablie"
else
  dc exec -T api chmod 555 public/uploads < /dev/null || die "chmod"
  gs go-attachment-t1.sh SANS_REPETITION=1
  refus "volume sans droit d'écriture" "storage-check en échec"
  dc exec -T api chmod 775 public/uploads < /dev/null || die "chmod"
  ANNEE="$(date -u +%Y)"
  dc exec -T api chmod 700 "public/uploads/$ANNEE" < /dev/null || die "chmod"
  gs go-attachment-t1.sh SANS_REPETITION=1
  refus "volume illisible (droits)" "illisibles par attachment"
  dc exec -T api chmod 775 "public/uploads/$ANNEE" < /dev/null || die "chmod"
fi

# ------------------------------------------------------------------ RB2, RB3 : pannes après bascule
etape RB2 "contrôle à chaud rouge (erreur au journal), pendant un téléchargement de 100 Mio"
lancer go-erreur SANS_REPETITION=1 REH_AJOUT="2026-01-01 ERROR panne simulée" REH_AJOUT_DE=attachment
attendre "la bascule" contient "T0="
sleep 15
expect "T1 basculée pendant l'observation" "$(T1)" attachment:8080
telecharger dl-rouge "/api/attachments/$GROS_ID/content" 800k
fin_lancement
expect "contrôle rouge, code" "$RC" 1
dit "motif du rouge" "erreurs dans les journaux"
dit "retour annoncé" "ATTACHMENT_T1_UPSTREAM de nouveau sur Symfony."
expect "T1 après retour automatique" "$(T1)" api:80
controle_telechargement "téléchargement pendant le retour automatique" dl-rouge

etape RB3 "interruption (Ctrl-C) puis service tué après la bascule : retour automatique"
lancer go-ctrlc SANS_REPETITION=1
attendre "la bascule" contient "T0="
sleep 10
kill -INT -- "-$GO_PID"
fin_lancement
expect "Ctrl-C, code" "$RC" 130
dit "Ctrl-C : retour" "ATTACHMENT_T1_UPSTREAM de nouveau sur Symfony."
expect "T1 après Ctrl-C" "$(T1)" api:80
lancer go-tue SANS_REPETITION=1
attendre "la bascule" contient "T0="
sleep 10
dc kill attachment > /dev/null 2>&1
fin_lancement
expect "service tué, code" "$RC" 1
dit "service tué : retour" "ATTACHMENT_T1_UPSTREAM de nouveau sur Symfony."
expect "T1 après service tué" "$(T1)" api:80
expect "contenu servi après retour" "$(curl -s -m 30 -L -o /dev/null -w '%{http_code}' -H @"$PRIVE/h" "$BASE/api/attachments/$CSV_ID/content")" 200
recreer_attachment

# ------------------------------------------------------------------ RB4 : bascule nominale sous téléchargement
etape RB4 "bascule par le script pendant un téléchargement de 100 Mio servi par Symfony"
# La porte « répétition » est franchie par un compte rendu, comme en production.
printf 'REPETITION_ATTACHMENT_T1=REUSSIE\n' > "$F/docs/reviews/0000-00-00-repetition-attachment-t1.md"
lancer go-nominal
attendre "les portes" contient "== 6."
telecharger dl-bascule "/api/attachments/$GROS_ID/content" 700k
attendre "la bascule" contient "T0="
sleep 1
en_cours dl-bascule && ok "téléchargement en cours à la bascule" || ko "téléchargement fini avant la bascule"
fin_lancement
expect "bascule, code" "$RC" 0
dit "T1 basculée" "T1 BASCULEE, contrôles à chaud verts"
dit "répétition lue" "répétition T1 : réussie"
expect "T1" "$(T1)" attachment:8080
controle_telechargement "téléchargement pendant la bascule" dl-bascule

# ------------------------------------------------------------------ RB5 : retour et reprise (SC-ATTACH-042)
etape RB5 "retour puis nouvelle bascule sous sondes à 10/s et téléchargements de 100 Mio"
ids_web() { docker inspect "$(cid web)" --format '{{.Id}} {{.State.StartedAt}} {{.RestartCount}}'; }
W0="$(ids_web)"
sonde() { # fichier chemin [options curl] : 10 requêtes/s
  local f=$1 c=$2
  shift 2
  (while :; do echo "$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$@" "$BASE$c")" >> "$OUT/logs/$f"; sleep 0.1; done) &
  SONDE_PIDS="$SONDE_PIDS $!"
}
sonde sonde-uploads.txt "$IMG_URL"
sonde sonde-content.txt "/api/attachments/$CSV_ID/content" -H @"$PRIVE/h"
if [ "$MODE" = s3 ]; then CHEMIN_GROS="/api/attachments/$GROS_ID/content"; else CHEMIN_GROS="$GROS_URL"; fi
commuter() { # amont libellé
  local t
  t="$(now)"
  dc exec -T web taskora-upstream set "ATTACHMENT_T1_UPSTREAM=$1" > /dev/null 2>&1 < /dev/null || ko "commutation vers $1"
  t="$(elapsed "$t")"
  log "latence de commutation vers $1 : $t s"
  awk -v t="$t" 'BEGIN{exit !(t <= 5)}' && ok "$2 : commutation en 5 s au plus" || ko "$2 : commutation de $t s"
}
passe() { # libellé source amont
  telecharger "dl-$1" "$CHEMIN_GROS" 4m
  sleep 3
  en_cours "dl-$1" && ok "$1 : téléchargement servi par $2 en cours" || ko "$1 : téléchargement fini trop tôt"
  commuter "$3" "$1"
  en_cours "dl-$1" && ok "$1 : téléchargement toujours en cours après la commutation" || ko "$1 : téléchargement interrompu ou fini"
  controle_telechargement "$1" "dl-$1"
  sleep 3
}
passe retour attachment api:80
passe reprise symfony attachment:8080
# shellcheck disable=SC2086
kill $SONDE_PIDS 2> /dev/null
wait $SONDE_PIDS 2> /dev/null
SONDE_PIDS=""
for f in sonde-uploads.txt sonde-content.txt; do
  b="$(awk -v f="$f" '$1=="000"{z++} $1 ~ /^5/{e++} END{print f, "total="NR, "sans_reponse="z+0, "5xx="e+0}' "$OUT/logs/$f")"
  log "$b"
  awk '{split($2,t,"=");split($3,a,"=");split($4,b,"="); exit !(t[2]>0 && a[2]<=5 && b[2]==0)}' <<< "$b" && ok "$f : 0 x 5xx, 5 sans réponse au plus" || ko "$f hors seuil"
done
expect "web ni recréé ni redémarré" "$(ids_web)" "$W0"

# ------------------------------------------------------------------ RB6 : essai et contrôle complet
etape RB6 "essai : les trois gestes, et eux seuls, rendent le contrôle conforme"
ARGS=(essai)
gs check-attachment-t1.sh
expect "sans essai (les requêtes des scripts ne comptent pas), code" "$RC" 2
dit "essai incomplet annoncé" "ESSAI INCOMPLET"
nav() { curl -s -m 30 -o /dev/null -w '%{http_code}' -A "Mozilla/5.0 (repetition)" "$@"; }
c="$(nav "$BASE$IMG_URL")"
case "$c" in 200 | 302) ok "geste : image affichée ($c)" ;; *) ko "image : $c" ;; esac
expect "geste : aperçu d'un fichier" "$(nav -H @"$PRIVE/h" "$BASE/api/attachments/$CSV_ID/content")" 200
c="$(nav "$BASE$IMG_URL?download=1")"
case "$c" in 200 | 302) ok "geste : téléchargement ($c)" ;; *) ko "téléchargement : $c" ;; esac
ARGS=(essai)
gs check-attachment-t1.sh
expect "sans le refus d'un compte non membre, code" "$RC" 2
dit "refus non membre demandé" "compte non membre"
# Un 404 qui suit la suppression de la pièce ne prouve rien, sauf si elle est de nouveau servie ensuite.
ligne() { printf '10.0.0.1 - - [x] "%s HTTP/1.1" %s 5 "-" "Mozilla"' "$1" "$2"; }
piece='GET /api/attachments/999999/content'
for suppression in 'DELETE /api/attachments/999999' 'DELETE /api/cards/999999'; do
  ARGS=(essai)
  gs check-attachment-t1.sh REH_AJOUT="$(ligne "$piece" 200)
$(ligne "$suppression" 204)
$(ligne "$piece" 404)" REH_AJOUT_DE=web
  expect "404 après « $suppression », code" "$RC" 2
  dit "404 après suppression non compté" "contenu refusé à un compte non membre 0"
done
ARGS=(essai)
gs check-attachment-t1.sh REH_AJOUT="$(ligne "$piece" 200)
$(ligne 'DELETE /api/cards/999999' 204)
$(ligne "$piece" 404)
$(ligne "$piece" 200)" REH_AJOUT_DE=web
dit "404 après suppression d'une autre carte, pièce encore servie ensuite : compté" "contenu refusé à un compte non membre 1"
reg="$(curl -fsS -m 30 -H 'Content-Type: application/json' \
  --data "$(jq -nc --arg p "$password" '{name:"Bob",email:"bob-at1@exemple.test",password:$p}')" "$BASE/api/auth/register")" || die "inscription du non-membre"
(umask 077; echo "Authorization: Bearer $(jq -r .token <<< "$reg")" > "$PRIVE/h2")
expect "geste : contenu refusé à un non-membre" "$(nav -H @"$PRIVE/h2" "$BASE/api/attachments/$CSV_ID/content")" 404
ARGS=(essai)
gs check-attachment-t1.sh
expect "après l'essai, code" "$RC" 0
dit "contrôle conforme" "CONTROLE essai : CONFORME"
marque() { cat "$DA/at1-conforme.txt" 2> /dev/null || echo absente; }
expect "marque de conformité de T1" "$(marque)" "$(cat "$DA/at1-T0.txt")"
ARGS=(chaud)
gs check-attachment-t1.sh REH_AJOUT='10.0.0.1 - - [x] "GET /uploads/y HTTP/1.1" 500 0 "-" "Mozilla"' REH_AJOUT_DE=web
expect "un 5xx au journal, code" "$RC" 1
dit "5xx signalé" "1 réponses 5xx"
expect "contrôle relancé rouge : marque effacée" "$(marque)" absente
# Ligne de journal d'api telle que Symfony l'écrit : refus d'un utilisateur (400, 409, 422 : niveau 400), puis 500.
REFUS_4XX='{"message":"Uncaught PHP Exception Reh\\HttpException: \"refus\" at Reh.php line 1","context":{},"level":400,"level_name":"ERROR","channel":"request","datetime":"reh"}'
ERREUR_500='{"message":"Uncaught PHP Exception RuntimeException: \"panne\" at Reh.php line 1","context":{},"level":500,"level_name":"CRITICAL","channel":"request","datetime":"reh"}'
ARGS=(chaud)
gs check-attachment-t1.sh REH_AJOUT="$REFUS_4XX" REH_AJOUT_DE=api
expect "contrôle avec un refus 400 d'api, code" "$RC" 0
ARGS=(chaud)
gs check-attachment-t1.sh REH_AJOUT="$ERREUR_500" REH_AJOUT_DE=api
expect "contrôle avec un 500 d'api, code" "$RC" 1
dit "500 d'api compté" "api (Uncaught, CRITICAL) 1"
# 503 « import en cours » (import d'une pile dont T1 d'import est basculée) : retranché, sauf import bloqué.
ligne_import() { printf '10.0.0.1 - - [%s] "POST /api/import/trello HTTP/1.1" %s 69 "-" "reh" rt=%s' "$(date -u '+%d/%b/%Y:%H:%M:%S +0000')" "$1" "$2"; }
ARGS=(chaud)
gs check-attachment-t1.sh REH_AJOUT="$(ligne_import 503 20.100)
$(ligne_import 201 0.200)" REH_AJOUT_DE=web
expect "contrôle avec un 503 d'import en cours suivi d'un 201, code" "$RC" 0
dit "503 d'import en cours à part" "503 « import en cours » (à part) : 1"
dit "503 retranché des 5xx" "; 5xx : 0 ;"
ARGS=(chaud)
gs check-attachment-t1.sh REH_AJOUT="$(ligne_import 503 20.100)" REH_AJOUT_DE=web
expect "contrôle avec un 503 sans import abouti après lui, code" "$RC" 1
dit "import bloqué vu" "ROUGE : import bloqué"
gs go-attachment-t1.sh
expect "go rejoué avec T1 routée, code" "$RC" 1
dit "go rejoué refusé" "amont attendu absent : ATTACHMENT_T1_UPSTREAM=api:80"
gs mesures-attachment-t1.sh
expect "mesures avec T1 routée, code" "$RC" 1
dit "M12 refusée" "T1 ne doit pas être routée"
connexions() { "${GOENV[@]}" bash -c '. "$1/session.sh" > /dev/null && . "$1/commun-attachment.sh" && att_connexions' sh "$OPS" < /dev/null; }
c="$(connexions)"
[ "$c" != 0 ] && [ -n "$c" ] && ok "preuve d'amont : $c connexions de web vers attachment" || ko "preuve d'amont : « $c » avec T1 routée"
commuter api:80 "retour final"
sleep 65
curl -s -m 10 -o /dev/null "$BASE$IMG_URL"
expect "preuve d'amont : connexions 65 s après le retour" "$(connexions)" 0
ARGS=(chaud)
gs check-attachment-t1.sh
expect "contrôle après retour, code" "$RC" 1
dit "contrôle après retour" "T1 n'est pas servie par attachment"

# ------------------------------------------------------------------ RB7 : rien de sensible dans les sorties
etape RB7 "aucun nom de fichier, clé de stockage, signature ni secret dans les sorties des scripts"
cles="$(dc exec -T database sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -uroot -N -B -e "SELECT storage_key FROM taskora.attachment UNION SELECT thumb_key FROM taskora.attachment WHERE thumb_key IS NOT NULL"' < /dev/null)"
[ -n "$cles" ] && ok "clés à chercher : $(grep -c . <<< "$cles")" || ko "aucune clé à chercher"
{
  grep -oE '[a-f0-9]{32}' <<< "$cles"
  echo 'nom-sentinelle'
  echo 'X-Amz-Signature=[0-9a-f]'
  for n in "${SECRETS[@]}"; do echo "${!n}"; done
  echo "$MP"
  echo "$AP"
} > "$PRIVE/motifs"
x=0
for f in "$OUT"/logs/[0-9]*.log "$DA"/mesures-attachment-t1.txt "$DA"/verify-*.log "$DA"/storage-check-t1.log; do
  [ -f "$f" ] || continue
  c=$(grep -cEf "$PRIVE/motifs" "$f")
  x=$((x + c))
done
expect "occurrences dans les sorties des scripts" "$x" 0
dc logs --no-color --no-log-prefix attachment > "$PRIVE/att.log" 2>&1
expect "occurrences dans le journal d'attachment" "$(grep -cEf "$PRIVE/motifs" "$PRIVE/att.log")" 0
