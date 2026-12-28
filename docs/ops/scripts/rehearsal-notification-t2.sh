#!/bin/bash
# Répétition RB0-RB9 de la préparation et de la bascule T2 de notification (appareils Web Push) sur PILE
# JETABLE, jamais « taskora ». Joue les VRAIS scripts (prep-notification-t2, go-notification-t2,
# check-notification-t2, et ceux de T1 pour arriver à l'état « T1 basculée et conforme »), depuis une copie
# du dépôt. Plan : docs/ops/plan-deploiement-notification-T2.md. CI : .github/workflows/rehearsal-notification-t2.yml
#
# Etat de départ : web, api, identity, board et le compose du commit a2b018a, image de notification construite
# depuis services/ du commit joué (celle que go-notification-n2.sh construit), IDENTITY et BOARD_T1..T5
# basculées. T1 est ensuite basculée par son script.
#
# Service push : SIMULÉ. Un nginx répond sous le nom fcm.googleapis.com sur le réseau push_egress, rendu
# interne (aucune route vers Internet) avec une plage que le filtre d'adresses du service juge publique ;
# notification-service fait confiance à l'autorité de test par les propriétés système de la JVM. Symfony
# résout ce nom sur sa propre boucle locale. Aucun appel à un vrai service push, clés VAPID jetables.
#
# Variables facultatives : OUT, REH_PROJECT (préfixe taskora-notif-t2-rehearsal obligatoire), REH_WEB_PORT,
# REH_API_PORT, REH_DB_PORT, KEEP=1. Secrets générés ici, jamais affichés ; aucun .env existant lu. Sous
# Linux, sysctl, date et df (syntaxe macOS des scripts de go) sont remplacés par des doublures.
# Code de sortie : 0 tous les critères tenus, 1 sinon.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
# shellcheck disable=SC2015 # « test && ok || ko » : ok et ko réussissent toujours
set -u -o pipefail

P="${REH_PROJECT:-taskora-notif-t2-rehearsal}"
W_PORT="${REH_WEB_PORT:-19690}"
A_PORT="${REH_API_PORT:-19691}"
D_PORT="${REH_DB_PORT:-19608}"
PROD_SHA=a2b018a # checkout de production

refuse() { echo "REFUS : $*" >&2; exit 1; }
# ------------------------------------------------------------------ gardes, avant toute commande Docker
case "$P" in
  taskora-notif-t2-rehearsal | taskora-notif-t2-rehearsal-*) ;;
  *) refuse "projet « $P » : seul un projet taskora-notif-t2-rehearsal est admis (jamais « taskora »)" ;;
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
OUT="${OUT:-$(mktemp -d "${TMPDIR:-/tmp}/rehearsal-notification-t2.XXXXXX")}"
mkdir -p "$OUT/logs" "$OUT/home" "$OUT/shims" "$OUT/prod" "$OUT/tls"
chmod 700 "$OUT/home"
PRIVE="$(mktemp -d "${TMPDIR:-/tmp}/reh-t2-prive.XXXXXX")" # jetons et secrets : jamais publié
: > "$OUT/journal.txt"
: > "$OUT/resultats.txt"
FAILS=0
STARTED=0
RB=RB0
RB_FAILS=0
GO_PID=""

log() { echo "$(date -u +%H:%M:%S) [$RB] $*" | tee -a "$OUT/journal.txt"; }
ok() { log "OK    $*"; }
ko() { log "ECHEC $*"; FAILS=$((FAILS + 1)); RB_FAILS=$((RB_FAILS + 1)); }
die() { ko "$* (arrêt)"; exit 1; }
expect() { if [ "$2" = "$3" ]; then ok "$1 = $2"; else ko "$1 = $2, attendu $3"; fi; }
fin_etape() { echo "$RB $([ "$RB_FAILS" = 0 ] && echo REUSSIE || echo "ECHEC ($RB_FAILS)")" >> "$OUT/resultats.txt"; }
etape() { fin_etape; RB=$1; RB_FAILS=0; shift; log "=== $*"; }
now() { perl -MTime::HiRes=time -e 'printf "%.3f", time'; }
elapsed() { awk -v a="$1" -v b="$(now)" 'BEGIN{printf "%.2f", b - a}'; }

# ------------------------------------------------------------------ pile
export COMPOSE_PROJECT_NAME="$P" COMPOSE_FILE="$OUT/prod/docker-compose.yml:$OUT/prod/docker-compose.reh.yml"
unset COMPOSE_PROFILES
PROFILS=(--profile identity --profile board --profile notification)
dc() { (cd "$OUT/prod" && docker compose "${PROFILS[@]}" "$@"); }
sql() { dc exec -T database sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -uroot -N -B -e "$1"' sh "$1"; }
cid() { echo "$P-$1-1"; }
health() { docker inspect -f '{{.State.Health.Status}}' "$(cid "$1")" 2> /dev/null; }
cree() { docker inspect "$(cid notification)" --format '{{.Created}}'; }
reseaux() { docker inspect "$(cid notification)" --format '{{range $k, $v := .NetworkSettings.Networks}}{{$k}} {{end}}'; }
sur_egress() { local r; r="$(reseaux 2> /dev/null)" && [[ " $r" == *" ${P}_push_egress "* ]]; }
cle_dans_conteneur() { dc exec -T notification sh -c 'test -n "$VAPID_PUBLIC_KEY"'; }
wait_healthy() {
  end=$((SECONDS + 600))
  for svc in "$@"; do
    until [ "$(health "$svc")" = healthy ]; do
      [ "$SECONDS" -lt "$end" ] || die "$svc pas « healthy » après 10 min"
      sleep 1
    done
  done
}
show() { dc exec -T web taskora-upstream show; }
amont() { local a; a="$(show)" || { echo illisible; return; }; printf '%s\n' "$a" | sed -n "s/^$1=//p"; }
nombre() {
  local motif=$1 l
  shift
  l="$("$@" 2>&1)" || { echo illisible; return; }
  grep -c -- "$motif" <<< "$l"
}

cleanup() {
  status=$?
  trap - EXIT INT TERM
  [ -z "$GO_PID" ] || kill -TERM -- "-$GO_PID" 2> /dev/null
  fin_etape
  if [ "$STARTED" = 1 ]; then
    dc logs --no-color --timestamps > "$OUT/logs/compose.log" 2>&1
    if [ "${KEEP:-0}" != 1 ]; then
      RB=RB9
      RB_FAILS=0
      log "=== nettoyage : down -v de $P"
      dc down -v --remove-orphans --rmi local > "$OUT/logs/down.log" 2>&1 || ko "down -v en échec"
      docker image rm "$P-notification:avant-t1" > /dev/null 2>&1
      expect "conteneurs restants" "$(nombre . docker ps -aq --filter "label=com.docker.compose.project=$P")" 0
      expect "volumes restants" "$(nombre . docker volume ls -q --filter "label=com.docker.compose.project=$P")" 0
      expect "réseaux restants" "$(nombre . docker network ls -q --filter "label=com.docker.compose.project=$P")" 0
      fin_etape
    fi
  fi
  rm -rf "$PRIVE"
  echo "===== RESULTATS" | tee -a "$OUT/journal.txt"
  tee -a "$OUT/journal.txt" < "$OUT/resultats.txt"
  echo "échecs : $FAILS ; journaux : $OUT" | tee -a "$OUT/journal.txt"
  [ "$status" -ne 0 ] || [ "$FAILS" = 0 ] || status=1
  exit "$status"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

# ------------------------------------------------------------------ RB0 : pile dans l'état de la production
log "=== pile neuve $P (ports $W_PORT, $A_PORT, $D_PORT)"
[ "$(nombre . docker ps -aq --filter "label=com.docker.compose.project=$P")" = 0 ] || die "des conteneurs du projet $P existent déjà (ou docker illisible)"
git -C "$REPO" archive "$PROD_SHA" | tar -x -C "$OUT/prod" || die "archive de $PROD_SHA"
[ -f "$OUT/prod/docker-compose.notification-egress.yml" ] || die "surcouche de sortie absente de $PROD_SHA"
git clone -q "$REPO" "$OUT/outils" || die "copie du dépôt"
git -C "$OUT/outils" checkout -q --detach "$(git -C "$REPO" rev-parse HEAD)" || die "copie du dépôt : commit"
rm -f "$OUT"/outils/docs/reviews/*repetition-notification-t2*.md
OPS="$OUT/outils/docs/ops/scripts"
log "scripts joués : commit $(git -C "$OUT/outils" rev-parse --short HEAD)"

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
if [ -n "${REH_LOGS:-}" ] && [ "${1:-}" = logs ]; then
  case "${!#}" in
    *-"$REH_LOGS_DE"-1)
      echo "panne simulée de docker logs" >&2
      exit 1
      ;;
  esac
fi
if [ -n "${REH_AJOUT:-}" ] && [ "${1:-}" = logs ] && [[ "$*" != *--until* ]]; then
  case "${!#}" in
    *-"$REH_AJOUT_DE"-1)
      "$REEL" "$@"
      rc=$?
      printf '%s\n' "$REH_AJOUT"
      exit "$rc"
      ;;
  esac
fi
if [ -n "${REH_SORTIE:-}" ] && [[ "$*" == *"/dev/tcp/fcm.googleapis.com/443"* ]]; then
  exit 1
fi
if [ -n "${REH_LENT:-}" ] && [[ "$*" == *"$REH_LENT"* ]]; then
  # Comme le vrai docker compose (Go), SIGINT, SIGTERM et SIGHUP sont réarmés même hérités ignorés : la
  # commande ne survit à un second Ctrl-C que si elle est hors du groupe du terminal.
  perl -e '$SIG{INT} = $SIG{TERM} = $SIG{HUP} = "DEFAULT"; open(F, ">", $ENV{REH_MARQUE}) or die; close F; sleep 8' || exit 130
fi
exec "$REEL" "$@"
EOF
# Pseudo-terminal : les « OUI » demandés par les scripts sont tapés à l'apparition de l'invite (REH_REPONSES,
# séparées par des virgules ; au-delà, « non »). INT, TERM et HUP reçus sont transmis au groupe du script,
# comme le ferait un terminal.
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
chmod +x "$OUT/shims/docker" "$OUT/shims/"[ds]*

SECRETS=(APP_SECRET JWT_PASSPHRASE INTERNAL_API_SECRET INTERNAL_SECRET_IDENTITY_TO_BOARD INTERNAL_SECRET_BOARD_TO_SYMFONY INTERNAL_SECRET_BOARD_TO_ATTACHMENT INTERNAL_SECRET_BOARD_TO_NOTIFICATION DB_PASSWORD DB_ROOT_PASSWORD IDENTITY_DB_PASSWORD BOARD_DB_PASSWORD ATTACHMENT_DB_PASSWORD NOTIFICATION_DB_PASSWORD)
for n in "${SECRETS[@]}"; do
  export "$n=$(openssl rand -hex 32)"
  [ -z "${GITHUB_ACTIONS:-}" ] || echo "::add-mask::${!n}"
  printf '%s\n' "${!n}" >> "$PRIVE/secrets"
done
# ------------------------------------------------------------------ clés jetables (VAPID, abonnements)
b64u() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
paire() { # pose PUB et PRIV (base64url sans remplissage, format d'app:push:keys)
  openssl ecparam -name prime256v1 -genkey -noout -out "$PRIVE/k.pem" || die "génération de clé"
  PUB="$(openssl ec -in "$PRIVE/k.pem" -pubout -outform DER 2> /dev/null | tail -c 65 | b64u)"
  PRIV="$(openssl ec -in "$PRIVE/k.pem" -outform DER 2> /dev/null | dd bs=1 skip=7 count=32 2> /dev/null | b64u)"
  [ "${#PUB}" = 87 ] && [ "${#PRIV}" = 43 ] || die "clé générée de taille inattendue"
  [ -z "${GITHUB_ACTIONS:-}" ] || { echo "::add-mask::$PUB"; echo "::add-mask::$PRIV"; }
  printf '%s\n%s\n' "$PUB" "$PRIV" >> "$PRIVE/secrets"
}
paire
VPUB=$PUB VPRIV=$PRIV VSUB="mailto:repetition@exemple.test"
paire
APUB=$PUB APRIV=$PRIV # autre paire cohérente, différente de celle de Symfony
export REH_SYM_PUB="$VPUB" REH_SYM_PRIV="$VPRIV" REH_SYM_SUB="$VSUB"
unset NOTIFICATION_VAPID_PUBLIC_KEY NOTIFICATION_VAPID_PRIVATE_KEY NOTIFICATION_VAPID_SUBJECT
# Le « .env racine » de la pile jetable, que l'utilisateur remplit en production : écrit ici, jamais lu.
env_vapid() { (umask 077; printf 'NOTIFICATION_VAPID_PUBLIC_KEY=%s\nNOTIFICATION_VAPID_PRIVATE_KEY=%s\nNOTIFICATION_VAPID_SUBJECT=%s\n' "$1" "$2" "$3" > "$OUT/prod/.env"); }

# ------------------------------------------------------------------ service push simulé
tls() {
  local d="$OUT/tls"
  openssl req -x509 -newkey rsa:2048 -nodes -keyout "$PRIVE/ca.key" -out "$d/ca.crt" -days 2 -subj /CN=reh-ca 2> /dev/null &&
    openssl req -newkey rsa:2048 -nodes -keyout "$d/srv.key" -out "$PRIVE/srv.csr" -subj /CN=fcm.googleapis.com 2> /dev/null &&
    printf 'subjectAltName=DNS:fcm.googleapis.com\n' > "$PRIVE/san" &&
    openssl x509 -req -in "$PRIVE/srv.csr" -CA "$d/ca.crt" -CAkey "$PRIVE/ca.key" -set_serial 1 -out "$d/srv.crt" -days 2 -extfile "$PRIVE/san" 2> /dev/null &&
    chmod 755 "$d" && chmod 644 "$d/ca.crt" "$d/srv.crt" "$d/srv.key"
}
tls || die "certificats du simulateur"
cat > "$OUT/tls/sim.conf" << 'EOF'
events {}
http {
  log_format push '$request_method $uri $status enc=$http_content_encoding ttl=$http_ttl';
  access_log /dev/stdout push;
  server {
    listen 443 ssl;
    server_name fcm.googleapis.com;
    ssl_certificate /reh/srv.crt;
    ssl_certificate_key /reh/srv.key;
    location /fcm/send/refuse { return 403; }
    location /fcm/send/parti { return 410; }
    location / { return 201; }
  }
}
EOF
cat > "$OUT/prod/docker-compose.reh.yml" << EOF
services:
  notification:
    environment:
      JAVA_TOOL_OPTIONS: -XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -Djavax.net.ssl.trustStore=/reh/truststore.p12 -Djavax.net.ssl.trustStoreType=PKCS12 -Djavax.net.ssl.trustStorePassword=changeit
    volumes:
      - $OUT/tls/truststore.p12:/reh/truststore.p12:ro
  api:
    extra_hosts: ["fcm.googleapis.com:127.0.0.1"]
    environment:
      VAPID_PUBLIC_KEY: \${REH_SYM_PUB}
      VAPID_PRIVATE_KEY: \${REH_SYM_PRIV}
      VAPID_SUBJECT: \${REH_SYM_SUB}
  push-sim:
    image: $P-web
    entrypoint: ["nginx", "-c", "/reh/sim.conf", "-g", "daemon off;"]
    healthcheck:
      disable: true
    volumes:
      - $OUT/tls:/reh:ro
    networks:
      push_egress:
        aliases: [fcm.googleapis.com]
networks:
  push_egress:
    internal: true
    ipam:
      config:
        - subnet: 11.213.7.0/24
EOF

export WEB_PORT="$W_PORT" API_PORT="$A_PORT" DB_PORT="$D_PORT" WEB_BIND=127.0.0.1 API_BIND=127.0.0.1 DB_BIND=127.0.0.1
export BOARD_GRANT_COMMENT_FILES=on
export TASKORA_PROJECT="$P" TASKORA_CHECKOUT="$OUT/prod" TASKORA_URL="http://127.0.0.1:$W_PORT" PRECONTROLE_MIN_H=0
export IMPORT_ATTENTE_S=2 # attente d'un import en cours, bornée court en répétition
BASE="$TASKORA_URL"
DCONF="${DOCKER_CONFIG:-$HOME/.docker}"
GOENV=(env HOME="$OUT/home" DOCKER_CONFIG="$DCONF" PATH="$OUT/shims:$PATH")
D_NOTIF_DIR="$OUT/home/taskora-backups/bascule-notification"
D_BOARD_DIR="$OUT/home/taskora-backups/bascule-board-2026-12"
mkdir -p "$D_NOTIF_DIR" "$D_BOARD_DIR"
chmod 700 "$D_NOTIF_DIR" "$D_BOARD_DIR"

gs() { # script [VAR=val...] : joue un script ; sortie dans $G et $OUT/logs ; code dans $RC
  local script=$1
  shift
  N=$((${N:-0} + 1))
  G="$OUT/logs/$(printf '%02d' "$N")-${script%.sh}.log"
  if [ -n "$REP" ]; then # avec un terminal ; REP : réponses aux « Tapez OUI »
    "${GOENV[@]}" "$@" REH_REPONSES="$REP" python3 -I "$OUT/shims/tty.py" bash "$OPS/$script" ${ARGS[@]+"${ARGS[@]}"} > "$G" 2>&1 < /dev/null
  else # sans terminal
    "${GOENV[@]}" "$@" bash "$OPS/$script" ${ARGS[@]+"${ARGS[@]}"} > "$G" 2>&1 < /dev/null
  fi
  RC=$?
  ARGS=()
  REP=""
  echo "----- $script (code $RC) : $(basename "$G")" >> "$OUT/journal.txt"
  sed 's/^/    | /' "$G"
}
ARGS=()
REP=""
absent() { grep -qF -- "$2" "$G" && ko "$1 : « $2 » présent dans $(basename "$G")" || ok "$1"; }
# Un arrêt de la porte « T1 conforme » dit de transmettre la sortie et ne propose jamais de revenir sur T1.
arret_t1() {
  refus "$1" "$2"
  dit "$1 : sortie à transmettre" "transmettre cette sortie"
  absent "$1 : aucun retour de T1 proposé" "NOTIFICATION_T1_UPSTREAM=api:80"
}
dit() { grep -qF -- "$2" "$G" && ok "$1" || ko "$1 : « $2 » absent de $(basename "$G")"; }
refus() { # libellé texte : le dernier script a refusé (code 1) pour cette raison
  expect "$1, code" "$RC" 1
  dit "$1" "$2"
}

t0="$(now)"
dc build api web identity board jwt-public > "$OUT/logs/build-prod.log" 2>&1 || { tail -40 "$OUT/logs/build-prod.log"; die "construction des images de $PROD_SHA"; }
docker build ${MAVEN_MIRROR_URL:+--build-arg MAVEN_MIRROR_URL="$MAVEN_MIRROR_URL"} -f "$OUT/outils/services/notification-service/Dockerfile" \
  -t "$P-notification:latest" "$OUT/outils/services" > "$OUT/logs/build-notification.log" 2>&1 || { tail -40 "$OUT/logs/build-notification.log"; die "construction de l'image de notification"; }
docker run --rm -u 0 --entrypoint keytool -v "$OUT/tls:/w" "$P-notification:latest" -importcert -noprompt -alias reh \
  -file /w/ca.crt -keystore /w/truststore.p12 -storetype PKCS12 -storepass changeit > "$OUT/logs/keytool.log" 2>&1 || { cat "$OUT/logs/keytool.log"; die "magasin de confiance de test"; }
ok "images construites en $(elapsed "$t0") s"
STARTED=1
dc up -d --no-build database api converter web identity board notification push-sim > "$OUT/logs/up.log" 2>&1 || { tail -30 "$OUT/logs/up.log"; die "up -d"; }
wait_healthy database api identity board notification
dc exec -T web taskora-upstream set IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 \
  BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board > /dev/null || die "amonts de départ"
end=$((SECONDS + 300))
until [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE/api/health")" = 200 ]; do
  [ "$SECONDS" -lt "$end" ] || die "web ne répond pas"
  sleep 1
done
sur_egress && ko "notification déjà sur le réseau de sortie au départ" || ok "notification sans sortie réseau au départ"

# ------------------------------------------------------------------ jeu de référence (API publique)
password="reh-$(openssl rand -hex 16)"
register() { curl -fsS -m 30 -H 'Content-Type: application/json' \
  --data "$(jq -nc --arg n "$1" --arg e "$2" --arg p "$password" '{name:$n,email:$e,password:$p}')" "$BASE/api/auth/register"; }
owner="$(register Alice alice-t2@exemple.test)" || die "inscription A"
bob="$(register Bruno bruno-t2@exemple.test)" || die "inscription B"
(umask 077; echo "Authorization: Bearer $(jq -r .token <<< "$owner")" > "$PRIVE/h-a"; echo "Authorization: Bearer $(jq -r .token <<< "$bob")" > "$PRIVE/h-b")
BOB="$(jq -r .user.id <<< "$bob")"
as_a() { curl -fsS -m 30 -H @"$PRIVE/h-a" -H 'Content-Type: application/json' --data "$2" "$BASE$1"; }
get_b() { curl -fsS -m 30 -H @"$PRIVE/h-b" "$BASE$1"; }
code_de() { # compte méthode chemin [corps] : code HTTP
  local h=$1 m=$2 c=$3
  if [ "$#" = 4 ]; then curl -s -m 30 -o /dev/null -w '%{http_code}' -X "$m" -H @"$PRIVE/h-$h" -H 'Content-Type: application/json' --data "$4" "$BASE$c"
  else curl -s -m 30 -o /dev/null -w '%{http_code}' -X "$m" -H @"$PRIVE/h-$h" "$BASE$c"; fi
}
code_b() { code_de b "$@"; }
code_a() { code_de a "$@"; }
unread() { get_b /api/notifications/unread-count | jq -r .unread; }
attendre_non_lues() {
  end=$((SECONDS + 15))
  while [ "$SECONDS" -lt "$end" ]; do
    [ "$(unread)" -ge "$1" ] && return 0
    sleep 0.5
  done
  return 1
}
scenario() { # titre : trois notifications pour B (ajout au tableau, assignation, commentaire)
  local base_nl list
  base_nl="$(unread)"
  BOARD_ID="$(as_a /api/boards "{\"title\":\"$1\"}" | jq -er .id)" || die "tableau $1"
  list="$(as_a "/api/boards/$BOARD_ID/lists" '{"title":"Liste"}' | jq -er .id)" || die "liste"
  CARD_ID="$(as_a "/api/lists/$list/cards" '{"title":"Carte"}' | jq -er .id)" || die "carte"
  as_a "/api/boards/$BOARD_ID/members" '{"email":"bruno-t2@exemple.test"}' > /dev/null || die "ajout de B au tableau"
  attendre_non_lues $((base_nl + 1)) || die "notification d'ajout au tableau absente après 15 s"
  sleep 1
  as_a "/api/cards/$CARD_ID/assignees" "{\"userId\":$BOB}" > /dev/null || die "assignation"
  attendre_non_lues $((base_nl + 2)) || die "notification d'assignation absente après 15 s"
  sleep 1
  as_a "/api/cards/$CARD_ID/comments" '{"content":"Commentaire de répétition"}' > /dev/null || die "commentaire"
  attendre_non_lues $((base_nl + 3)) || die "notification de commentaire absente après 15 s"
}
# Appareil synthétique : abonner NOM pose E_<NOM> (corps JSON du point d'accès) sans rien afficher.
appareil() { # nom [préfixe de chemin] : écrit $PRIVE/sub-nom.json (abonnement) et ep-nom.json (point d'accès seul)
  paire
  local e a
  e="https://fcm.googleapis.com/fcm/send/${2:-reh}-$1-$(openssl rand -hex 12)"
  a="$(openssl rand 16 | b64u)"
  printf '%s\n' "${e##*/}" "$a" >> "$PRIVE/secrets"
  (umask 077
    jq -nc --arg e "$e" --arg k "$PUB" --arg a "$a" --arg d "$1" '{endpoint:$e,keys:{p256dh:$k,auth:$a},device:$d}' > "$PRIVE/sub-$1.json"
    jq -nc --arg e "$e" '{endpoint:$e}' > "$PRIVE/ep-$1.json")
}
abonner() { curl -s -m 30 -o /dev/null -w '%{http_code}' -H @"$PRIVE/h-b" -H 'Content-Type: application/json' --data @"$PRIVE/sub-$1.json" "$BASE/api/push/subscriptions"; }
par_point() { # méthode chemin nom : requête de B avec le seul point d'accès
  curl -s -m 30 -o /dev/null -w '%{http_code}' -X "$1" -H @"$PRIVE/h-b" -H 'Content-Type: application/json' --data @"$PRIVE/ep-$3.json" "$BASE$2"
}
id_de() { get_b /api/push | jq -r --arg d "$1" '[.devices[] | select(.device == $d)][0].id // empty'; }
nb_appareils() { get_b /api/push | jq -r --arg d "$1" '[.devices[] | select(.device == $d)] | length'; }
recus() { # nom : envois acceptés par le simulateur pour cet appareil
  dc logs --no-color push-sim 2> /dev/null | grep -cE "POST /fcm/send/[a-z]+-$1-[0-9a-f]+ 201 enc=aes128gcm ttl=86400"
}

recu_en() { # nom minimum : attend au plus 10 s que le simulateur ait journalisé l'envoi
  end=$((SECONDS + 10))
  while [ "$SECONDS" -lt "$end" ]; do
    [ "$(recus "$1")" -ge "$2" ] && break
    sleep 0.5
  done
  recus "$1"
}

scenario Reference
"${GOENV[@]}" D="$D_BOARD_DIR" bash -c '. "$1/session.sh" && verify_baseline t5' sh "$OPS" > "$OUT/logs/board-baseline.log" 2>&1
grep -qx 'exit=0' "$OUT/logs/board-baseline.log" && [ -s "$D_BOARD_DIR/verify-t5/baseline.json" ] && ok "référence verify de board" || { tail -20 "$OUT/logs/board-baseline.log"; die "référence verify de board"; }
# Appareil abonné par Symfony AVANT toute bascule (SC-NOTIF-025).
appareil ancien
expect "abonnement par Symfony" "$(abonner ancien)" 201

lancer() { # nom script [VAR=val...] : joue un script de go dans son propre groupe de processus, en arrière-plan
  G="$OUT/logs/$1.log"
  local script=$2
  shift 2
  rm -f "$OUT/marque"
  # INT est ignoré dans un travail d'arrière-plan : rétabli avant exec pour simuler Ctrl-C.
  "${GOENV[@]}" REH_MARQUE="$OUT/marque" "$@" perl -e 'use POSIX qw(setsid); setsid(); $SIG{INT} = "DEFAULT"; exec @ARGV or die' \
    python3 -I "$OUT/shims/tty.py" bash "$OPS/$script" > "$G" 2>&1 < /dev/null &
  GO_PID=$!
}
attendre() { # description commande... : jusqu'à ce que la commande réussisse, script toujours en cours
  local quoi=$1 end=$((SECONDS + 600))
  shift
  until "$@"; do
    [ "$SECONDS" -lt "$end" ] && kill -0 "$GO_PID" 2> /dev/null || { cat "$G"; die "$(basename "$G") : $quoi n'a pas eu lieu"; }
    sleep 0.5
  done
}
retour_en_cours() { # second Ctrl-C puis fermeture du terminal, pendant la commande de retour (ralentie)
  attendre "la commande de retour" test -f "$OUT/marque"
  kill -INT -- "-$GO_PID"
  sleep 1
  kill -HUP -- "-$GO_PID" 2> /dev/null
}
fin_lancement() {
  wait "$GO_PID"
  RC=$?
  GO_PID=""
  echo "----- $(basename "$G") (code $RC)" >> "$OUT/journal.txt"
  sed 's/^/    | /' "$G"
}
# ------------------------------------------------------------------ RB1 : T1 par ses scripts, portes et préparation
etape RB1 "T1 basculée par ses scripts, portes de T2, préparation (VAPID et sortie) et son retour"
gs go-notification-t2.sh DRY=1
refus "porte T2 sans T1 basculée" "amont attendu absent : NOTIFICATION_T1_UPSTREAM=notification:8080"
gs mesures-notification-n1-n7.sh
expect "mesures N1-N7, code" "$RC" 0
gs go-notification-t1.sh
expect "bascule T1, code" "$RC" 0
dit "T1 basculée" "T1 BASCULEE, contrôles à chaud verts"
env_vapid "$VPUB" "$VPRIV" "$VSUB"
gs prep-notification-t2.sh DRY=1
arret_t1 "préparation sans essai de T1" "essai de T1 non constaté depuis sa bascule"
essai_t1() { # titre : essai réel de T1 par l'API
  scenario "$1"
  liste="$(get_b /api/notifications)"
  expect "T1 : marquer lue" "$(code_b POST "/api/notifications/$(jq -r '.items[0].id' <<< "$liste")/read")" 200
  expect "T1 : supprimer" "$(code_b DELETE "/api/notifications/$(jq -r '.items[1].id' <<< "$liste")")" 204
  expect "T1 : tout lire" "$(code_b POST /api/notifications/read-all)" 200
}
essai_t1 "Essai T1"

rm -f "$OUT/prod/.env"
C0="$(cree)"
gs prep-notification-t2.sh DRY=1
refus "préparation sans VAPID" "VAPID non configuré"
dit "essai de T1 constaté par le script" "essai de T1 (réussites depuis T0) : marquer lu 1 ; tout lire 1 ; supprimer 1"
env_vapid "$VPUB" "$APRIV" "$VSUB"
gs prep-notification-t2.sh
refus "préparation avec une paire incohérente" "refuse la configuration VAPID"
env_vapid "$APUB" "$APRIV" "$VSUB"
gs prep-notification-t2.sh
refus "préparation avec une autre clé que Symfony" "diffère de celle de Symfony"
env_vapid "$VPUB" "$VPRIV" "mailto:autre@exemple.test"
gs prep-notification-t2.sh
refus "préparation avec un autre sujet" "VAPID_SUBJECT diffère"
env_vapid "$VPUB" "$VPRIV" "$VSUB"
gs prep-notification-t2.sh DRY=1
expect "préparation DRY, code" "$RC" 0
dit "portes de préparation vertes" "DRY : portes vertes"
dit "DRY : le point réseau est dit, sans question" "tout Internet"
dit "DRY : ce qui sera demandé" "DRY : aucune question posée"
absent "DRY : aucune invite" "Tapez OUI"
gs prep-notification-t2.sh
refus "préparation sans terminal" "il n'y a pas de terminal"
dit "sans terminal : le point réseau est dit" "tout Internet"
REP=non
gs prep-notification-t2.sh
refus "sortie réseau non acceptée" "sortie réseau non acceptée"
expect "aucune recréation par les refus et DRY" "$(cree)" "$C0"

# Préparation rouge : retour confirmé à l'état d'avant (ni sortie ni clés), T1 toujours servie.
retour_prep() { # libellé
  dit "$1 : retour déclenché" "== RETOUR A LA CONFIGURATION D'AVANT"
  dit "$1 : retour confirmé" "RETOUR CONFIRME"
  wait_healthy notification
  sleep 12 # nginx relit l'adresse du conteneur recréé en 10 s
  sur_egress && ko "$1 : sortie encore attachée" || ok "$1 : sortie détachée"
  cle_dans_conteneur && ko "$1 : clés encore dans le conteneur" || ok "$1 : conteneur sans clés"
  expect "$1 : amont T1" "$(amont NOTIFICATION_T1_UPSTREAM)" notification:8080
  expect "$1 : compteur servi par notification" "$(code_b GET /api/notifications/unread-count)" 200
}
REP=OUI
gs prep-notification-t2.sh REH_SORTIE=1
dit "état d'avant relevé" "avant : sortie réseau non, clés VAPID absentes"
refus "préparation sans sortie réseau" "aucune sortie vers fcm.googleapis.com:443"
retour_prep "préparation rouge"
lancer prep-interrompue prep-notification-t2.sh REH_LENT="--force-recreate" REH_REPONSES=OUI
attendre "le réseau de sortie" sur_egress
kill -INT -- "-$GO_PID"
retour_en_cours
fin_lancement
expect "préparation interrompue (double Ctrl-C et HUP), code" "$RC" 130
retour_prep "préparation interrompue"

REP=OUI
gs prep-notification-t2.sh
expect "préparation, code" "$RC" 0
dit "préparation faite" "PREPARATION T2 FAITE"
PREP_RETOUR="$(sed -n 's/^Retour arrière : //p' "$G" | tail -1)"
[ -n "$PREP_RETOUR" ] || die "commande de retour de préparation absente"
wait_healthy notification
sur_egress && ok "sortie attachée" || ko "sortie non attachée"
expect "amont T2 après préparation" "$(amont NOTIFICATION_T2_UPSTREAM)" api:80
expect "clés absentes de la sortie de préparation" "$(grep -cFf "$PRIVE/secrets" "$OUT"/logs/*-prep-notification-t2.log "$OUT"/logs/prep-interrompue.log | awk -F: '{s += $NF} END{print s + 0}')" 0

# Préparation relancée sur une pile préparée : rien n'est recréé.
C1="$(cree)"
gs prep-notification-t2.sh
expect "préparation relancée, code" "$RC" 0
dit "préparation déjà faite" "PREPARATION T2 DEJA FAITE"
expect "préparation relancée : aucune recréation" "$(cree)" "$C1"

# Portes de la bascule.
gs go-notification-t2.sh DRY=1
refus "porte sans compte rendu de T2" "aucun compte rendu de répétition de T2"
CR="$OUT/outils/docs/reviews/2000-01-01-repetition-notification-t2.md"
echo "# Compte rendu sans verdict" > "$CR"
gs go-notification-t2.sh DRY=1
refus "compte rendu sans verdict" "aucun compte rendu de répétition de T2"
echo "REPETITION_T2=REUSSIE" >> "$CR"
sql "REVOKE UPDATE (device) ON taskora.push_subscription FROM 'notification'@'%'"
gs go-notification-t2.sh DRY=1
refus "porte avec un droit manquant" "droits UPDATE sur push_subscription"
sql "GRANT UPDATE (device) ON taskora.push_subscription TO 'notification'@'%'"
"${GOENV[@]}" bash -c "$PREP_RETOUR" > "$OUT/logs/retour-prep.log" 2>&1 && ok "commande de retour de préparation jouée" || ko "commande de retour de préparation en échec"
wait_healthy notification
sleep 12
sur_egress && ko "retour manuel : sortie encore attachée" || ok "retour manuel : sortie détachée"
gs go-notification-t2.sh DRY=1
refus "porte sans sortie réseau" "réseau de sortie non attaché"
# Pile à moitié préparée (clés sans sortie) : le retour rétablit cet état-là, relevé sur le conteneur.
REP=OUI
gs prep-notification-t2.sh REH_SORTIE=1
dit "état partiel relevé" "avant : sortie réseau non, clés VAPID présentes"
dit "retour vers l'état partiel confirmé" "RETOUR CONFIRME"
wait_healthy notification
sleep 12
sur_egress && ko "état partiel : sortie encore attachée" || ok "état partiel : sortie détachée"
cle_dans_conteneur && ok "état partiel : clés toujours dans le conteneur" || ko "état partiel : clés perdues"
REP=OUI
gs prep-notification-t2.sh
expect "préparation rejouée, code" "$RC" 0
wait_healthy notification
sleep 12

# Porte « T1 conforme » : état présent seulement.
gs go-notification-t2.sh REH_LOGS=echec REH_LOGS_DE=web DRY=1
arret_t1 "porte avec docker logs de web en échec" "journal de web illisible"
gs go-notification-t2.sh REH_AJOUT='"GET /api/reh HTTP/1.1" 502 0' REH_AJOUT_DE=web DRY=1
arret_t1 "porte avec un 5xx dans la dernière heure" "1 réponses 5xx depuis"
gs go-notification-t2.sh REH_AJOUT='2026-01-01 ERROR reh' REH_AJOUT_DE=board DRY=1
arret_t1 "porte avec un ERROR de board dans la dernière heure" "lignes d'erreur depuis"
# Ligne de journal d'api telle que Symfony l'écrit : refus d'un utilisateur (400, 409, 422 : niveau 400), puis 500.
REFUS_4XX='{"message":"Uncaught PHP Exception Reh\\HttpException: \"refus\" at Reh.php line 1","context":{},"level":400,"level_name":"ERROR","channel":"request","datetime":"reh"}'
ERREUR_500='{"message":"Uncaught PHP Exception RuntimeException: \"panne\" at Reh.php line 1","context":{},"level":500,"level_name":"CRITICAL","channel":"request","datetime":"reh"}'
gs go-notification-t2.sh REH_AJOUT="$ERREUR_500" REH_AJOUT_DE=api DRY=1
arret_t1 "porte avec un 500 d'api dans la dernière heure" "lignes d'erreur depuis"
gs go-notification-t2.sh REH_AJOUT="$REFUS_4XX" REH_AJOUT_DE=api DRY=1
dit "porte : un refus 400 d'api n'est pas une erreur" "identity 0 api 0"
absent "porte : aucun arrêt pour ce refus" "lignes d'erreur depuis"
# Ligne du journal public de web : le refus « un autre import est en cours » d'import-service, et l'import abouti.
ligne_import() { printf '10.0.0.1 - - [%s] "POST /api/import/trello HTTP/1.1" %s 69 "-" "reh" rt=%s' "$(date -u '+%d/%b/%Y:%H:%M:%S +0000')" "$1" "$2"; }
gs go-notification-t2.sh REH_AJOUT="$(ligne_import 503 20.100)
$(ligne_import 201 0.200)" REH_AJOUT_DE=web DRY=1
dit "porte T1 : 503 d'import en cours retranché" "requêtes web, 5xx : 0 ;"
absent "porte T1 : aucun arrêt pour ce 503" "réponses 5xx depuis"
gs go-notification-t2.sh REH_AJOUT="$(ligne_import 503 20.100)" REH_AJOUT_DE=web DRY=1
arret_t1 "porte avec un 503 sans import abouti après lui" "import bloqué"
sql "UPDATE taskora.push_subscription SET endpoint_hash = REPEAT('0', 64) ORDER BY id LIMIT 1"
gs go-notification-t2.sh DRY=1
arret_t1 "porte avec une hausse de V-N3" "hausse d'un compteur autre que V-N4 et V-N5"
sql "UPDATE taskora.push_subscription SET endpoint_hash = SHA2(endpoint, 256)"

dc logs --no-color --timestamps web > "$PRIVE/web-avant.log" 2>&1
# Journal de web perdu (conteneur recréé) : les traces de l'essai de T1 ne sont plus là, confirmation demandée.
dc up -d --no-deps --no-build --force-recreate web > "$OUT/logs/web-recree.log" 2>&1 || die "recréation de web"
amonts_reh() {
  dc exec -T web taskora-upstream set IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 \
    BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board \
    NOTIFICATION_T1_UPSTREAM=notification:8080 > /dev/null
}
end=$((SECONDS + 120))
until amonts_reh && [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE/api/health")" = 200 ]; do
  [ "$SECONDS" -lt "$end" ] || die "web recréé ne répond pas"
  sleep 2
done
gs go-notification-t2.sh DRY=1
expect "journal perdu, DRY, code" "$RC" 0
dit "journal perdu : confirmation annoncée" "Le journal de web ne remonte plus jusqu'à la bascule de T1"
dit "journal perdu : aucune question en DRY" "DRY : aucune question posée"
gs prep-notification-t2.sh
refus "journal perdu, sans terminal" "il n'y a pas de terminal"
REP=non
gs prep-notification-t2.sh
arret_t1 "journal perdu, essai non confirmé" "essai de T1 non confirmé"
REP=OUI
gs prep-notification-t2.sh
expect "journal perdu, essai confirmé, code" "$RC" 0
dit "journal perdu, essai confirmé" "PREPARATION T2 DEJA FAITE"
essai_t1 "Essai T1 après recréation de web"

# COMPOSE_FILE dans le « .env racine » (jetable), sans variable dans le shell : ce que l'utilisateur vivra.
env_cf() { echo "COMPOSE_FILE=docker-compose.yml:docker-compose.reh.yml:docker-compose.notification-egress.yml" >> "$OUT/prod/.env"; }
GOENV_SHELL=("${GOENV[@]}")
GOENV_ENV=(env -u COMPOSE_FILE "${GOENV[@]:1}")
env_cf
GOENV=("${GOENV_ENV[@]}")
"${GOENV[@]}" bash -c 'cd "$TASKORA_CHECKOUT" && docker compose --profile notification up -d --no-deps --no-build --force-recreate notification' \
  > "$OUT/logs/compose-file-env.log" 2>&1 || ko "up avec COMPOSE_FILE du .env en échec"
wait_healthy notification
sleep 12
sur_egress && ok "COMPOSE_FILE du .env : une recréation simple garde la sortie" || ko "COMPOSE_FILE du .env : sortie perdue"
gs go-notification-t2.sh DRY=1
expect "porte avec COMPOSE_FILE dans le .env, code" "$RC" 0
gs prep-notification-t2.sh
dit "préparation avec COMPOSE_FILE dans le .env" "PREPARATION T2 DEJA FAITE"
GOENV=("${GOENV_SHELL[@]}")
env_vapid "$VPUB" "$VPRIV" "$VSUB"

# ------------------------------------------------------------------ RB2 : bascule
bascule() {
  gs go-notification-t2.sh DRY=1
  expect "bascule DRY, code" "$RC" 0
  dit "portes vertes" "DRY : portes vertes"
  expect "amont T2 après DRY" "$(amont NOTIFICATION_T2_UPSTREAM)" api:80
  t0="$(now)"
  REP=${REP_BASCULE:-}
  gs go-notification-t2.sh
  expect "bascule, code" "$RC" 0
  dit "bascule confirmée" "T2 BASCULEE, contrôles à chaud verts"
  dit "rappel du .env avec le retour" "remettre NOTIFICATION_T2_UPSTREAM=api:80 dans le .env"
  log "bascule complète (portes, sauvegarde, référence, contrôles) : $(elapsed "$t0") s"
  expect "amont T2" "$(amont NOTIFICATION_T2_UPSTREAM)" notification:8080
  expect "amont T1 inchangé" "$(amont NOTIFICATION_T1_UPSTREAM)" notification:8080
  RETOUR="$(sed -n 's/^Retour arrière : //p' "$G" | tail -1)"
  [ -n "$RETOUR" ] || die "commande de retour arrière absente"
}
CLE_AVANT="$(get_b /api/push | jq -r .publicKey | tr -d '\n' | openssl dgst -sha256 | awk '{print $NF}')"
etape RB2 "bascule T2 par go-notification-t2.sh, avec une hausse d'usage de V-N5 acceptée"
sql "CREATE TEMPORARY TABLE taskora.reh_dup SELECT * FROM taskora.notification ORDER BY id DESC LIMIT 1;
  UPDATE taskora.reh_dup SET id = 0; INSERT INTO taskora.notification SELECT * FROM taskora.reh_dup"
gs go-notification-t2.sh
refus "hausse de V-N5, sans terminal" "il n'y a pas de terminal"
dit "hausse de V-N5 affichée" "V-N5.doublons_5s 0 -> 1"
REP=non
gs go-notification-t2.sh
arret_t1 "hausse de V-N5 non acceptée" "hausse de V-N4 ou V-N5 non acceptée"
expect "amont T2 après refus" "$(amont NOTIFICATION_T2_UPSTREAM)" api:80
REP_BASCULE=OUI
bascule
REP_BASCULE=""
sql "DELETE FROM taskora.notification ORDER BY id DESC LIMIT 1"
ARGS=(essai)
gs check-notification-t2.sh
expect "contrôle avant tout essai, code" "$RC" 2
dit "essai exigé" "ESSAI INCOMPLET : finis l'essai et relance"
grep -qE "NON CONFORME|Retour arrière : " "$G" && ko "essai seul incomplet : retour arrière proposé" || ok "essai seul incomplet : ni NON CONFORME ni retour arrière"

# ------------------------------------------------------------------ RB3 : essai simulé
essai() { # suffixe : les gestes de l'essai réel du plan §5, par l'API
  local nav="navigateur$1" tel="second$1"
  expect "VAPID configuré" "$(get_b /api/push | jq -r .configured)" true
  expect "clé publique inchangée par la bascule" "$(get_b /api/push | jq -r .publicKey | tr -d '\n' | openssl dgst -sha256 | awk '{print $NF}')" "$CLE_AVANT"
  expect "appareil abonné par Symfony listé" "$(nb_appareils ancien)" 1
  expect "test sur l'appareil abonné avant la bascule" "$(par_point POST /api/push/test ancien)" 200
  expect "le service push simulé l'a reçu (aes128gcm, TTL 86400)" "$([ "$(recu_en ancien 1)" -ge 1 ] && echo oui || echo non)" oui
  expect "dernier succès enregistré" "$(get_b /api/push | jq -r '[.devices[] | select(.device == "ancien")][0].lastSuccessAt != null')" true
  appareil "$nav"
  appareil "$tel"
  expect "activer (ce navigateur)" "$(abonner "$nav")" 201
  expect "activer (second navigateur)" "$(abonner "$tel")" 201
  expect "activer deux fois : une seule ligne" "$(abonner "$nav")/$(nb_appareils "$nav")" 201/1
  expect "envoyer un test" "$(par_point POST /api/push/test "$nav")" 200
  expect "bannière reçue par le service push" "$(recu_en "$nav" 1)" 1
  expect "A ne teste pas l'appareil de B" "$(curl -s -m 30 -o /dev/null -w '%{http_code}' -H @"$PRIVE/h-a" -H 'Content-Type: application/json' --data @"$PRIVE/ep-$nav.json" "$BASE/api/push/test")" 404
  expect "A ne retire pas l'appareil de B" "$(code_a DELETE "/api/push/devices/$(id_de "$tel")")" 404
  expect "hôte non reconnu refusé" "$(code_b POST /api/push/subscriptions '{"endpoint":"https://evil.example/x","keys":{"p256dh":"aaaaaaaaaaaaaaaaaaaaaaaa","auth":"aaaaaaaaaaaa"}}')" 400
  expect "désactiver" "$(par_point DELETE /api/push/subscriptions "$nav")/$(nb_appareils "$nav")" 204/0
  expect "test après désactivation" "$(par_point POST /api/push/test "$nav")" 404
  expect "retirer l'autre appareil" "$(code_b DELETE "/api/push/devices/$(id_de "$tel")")/$(nb_appareils "$tel")" 204/0
  ARGS=(essai)
  gs check-notification-t2.sh
  expect "contrôle après essai, code" "$RC" 0
  dit "contrôle conforme" "CONTROLE essai : CONFORME"
}
etape RB3 "essai réel simulé par l'API, contrôle, puis refus du service push"
essai 1
ARGS=(essai)
gs check-notification-t2.sh REH_LOGS=echec REH_LOGS_DE=web
refus "contrôle avec docker logs de web en échec" "journal de web illisible"
dit "NON CONFORME donne le retour arrière" "Retour arrière : "
ARGS=(chaud)
gs check-notification-t2.sh REH_AJOUT="$REFUS_4XX" REH_AJOUT_DE=api
expect "contrôle avec un refus 400 d'api, code" "$RC" 0
ARGS=(chaud)
gs check-notification-t2.sh REH_AJOUT="$ERREUR_500" REH_AJOUT_DE=api
refus "contrôle avec un 500 d'api" "erreurs dans les journaux"
appareil parti parti
expect "abonnement à un point expiré" "$(abonner parti)" 201
expect "test : 410 du service push" "$(par_point POST /api/push/test parti)/$(nb_appareils parti)" 400/0
ARGS=(chaud)
gs check-notification-t2.sh REH_AJOUT="$(ligne_import 503 20.100)
$(ligne_import 201 0.200)" REH_AJOUT_DE=web
dit "T2 : 503 d'import en cours à part" "503 « import en cours » (à part) : 1"
dit "T2 : 503 retranché des 5xx" "; 5xx : 0 ;"
absent "T2 : aucun rouge de 5xx pour ce 503" "réponses 5xx"
ARGS=(chaud)
gs check-notification-t2.sh REH_AJOUT="$(ligne_import 503 20.100)" REH_AJOUT_DE=web
expect "T2 : 503 sans import abouti après lui, code" "$RC" 1
dit "T2 : import bloqué vu" "ROUGE : import bloqué"
ARGS=(chaud)
gs check-notification-t2.sh
expect "un abonnement expiré ne rend pas le contrôle rouge, code" "$RC" 0
appareil refuse refuse
expect "abonnement à un point refusé" "$(abonner refuse)" 201
expect "test : 403 du service push" "$(par_point POST /api/push/test refuse)/$(nb_appareils refuse)" 400/1
ARGS=(chaud)
gs check-notification-t2.sh
refus "403 du service push jugé rouge" "clé VAPID suspecte"
expect "retrait du point refusé" "$(par_point DELETE /api/push/subscriptions refuse)" 204
# Sortie perdue après la bascule : la commande du plan §6 la rend (surcouche de répétition ajoutée).
dc logs --no-color --timestamps notification > "$PRIVE/notification-avant.log" 2>&1
dc up -d --no-deps --no-build --force-recreate notification > "$OUT/logs/sortie-perdue.log" 2>&1 || die "recréation sans surcouche"
wait_healthy notification
sleep 12
ARGS=(chaud)
gs check-notification-t2.sh
refus "sortie perdue vue par le contrôle" "la rendre : plan T2 §6"
CMD="$(grep -E '^cd /Users/.* && COMPOSE_FILE=docker-compose.yml:docker-compose.notification-egress.yml docker compose ' "$OUT/outils/docs/ops/plan-deploiement-notification-T2.md")"
[ -n "$CMD" ] || die "commande de retour de la sortie absente du plan"
CMD="${CMD/\/Users\/macos\/Sites\/TrelloScoplan/$OUT/prod}"
CMD="${CMD/notification-egress.yml /notification-egress.yml:docker-compose.reh.yml }"
env -u COMPOSE_FILE bash -c "$CMD" > "$OUT/logs/sortie-rendue.log" 2>&1 && ok "commande du plan jouée" || ko "commande du plan en échec"
wait_healthy notification
sleep 12
sur_egress && ok "sortie rendue par la commande du plan" || ko "sortie toujours absente"
ARGS=(chaud)
gs check-notification-t2.sh
expect "contrôle après sortie rendue, code" "$RC" 0

# ------------------------------------------------------------------ RB4 : retour arrière
# Ce que Symfony doit relire : un appareil créé par notification-service, avec son dernier succès.
appareil reste
expect "appareil créé par notification-service" "$(abonner reste)/$(par_point POST /api/push/test reste)" 201/200
VU_NOTIF="$(get_b /api/push | jq -cS '.devices | sort_by(.id)')"
etape RB4 "retour arrière par la commande affichée"
t0="$(now)"
"${GOENV[@]}" bash -c "$RETOUR" > "$OUT/logs/retour-arriere.log" 2>&1 && ok "commande de retour jouée en $(elapsed "$t0") s" || ko "commande de retour en échec"
expect "amont T2" "$(amont NOTIFICATION_T2_UPSTREAM)" api:80
expect "amont T1 inchangé" "$(amont NOTIFICATION_T1_UPSTREAM)" notification:8080
expect "Symfony répond (chemin inconnu)" "$(nombre 'Ressource introuvable\.' curl -s -m 5 "$BASE/api/push/sonde/amont")" 0

# ------------------------------------------------------------------ RB5 : Symfony reprend
etape RB5 "lecture et écriture par Symfony des abonnements écrits par notification-service"
expect "mêmes appareils vus par Symfony (id, empreinte, nom, dates)" "$(get_b /api/push | jq -cS '.devices | sort_by(.id)')" "$VU_NOTIF"
expect "clé publique servie par Symfony" "$(get_b /api/push | jq -r .publicKey | tr -d '\n' | openssl dgst -sha256 | awk '{print $NF}')" "$CLE_AVANT"
expect "Symfony retire un appareil écrit par notification" "$(code_b DELETE "/api/push/devices/$(id_de reste)")" 204
appareil symfony
expect "Symfony abonne" "$(abonner symfony)" 201
scenario "Sous Symfony" # T3 non basculée : les notifications restent créées (et envoyées) par Symfony
ok "notifications toujours créées avec des appareils enregistrés"

# ------------------------------------------------------------------ RB6 : verify
etape RB6 "verify après retour"
"${GOENV[@]}" bash -c 'cd "$TASKORA_CHECKOUT" && docker compose --profile notification run --rm --no-deps -T -v "$1:/verify" notification --notification.verify=check --notification.verify.baseline-file=/verify/baseline.json' \
  sh "$D_NOTIF_DIR/verify-nt2" > "$OUT/logs/verify-notification-rb6.log" 2>&1
rc=$?
log "$(grep -E '^V-N' "$OUT/logs/verify-notification-rb6.log" | tr '\n' ' ')"
expect "V-N3 et V-N4 après retour" "$(grep -cE '^V-N(3\.hachage_faux|4\.endpoint_hors_liste|4\.cles_hors_motif)=0$' "$OUT/logs/verify-notification-rb6.log")" 3
log "verify=check de notification, code $rc (V-N5 peut monter avec les scénarios répétés)"

# ------------------------------------------------------------------ RB7 : seconde bascule
etape RB7 "seconde bascule (COMPOSE_FILE posé dans le .env), relecture des écritures de Symfony, essai"
env_cf
GOENV=("${GOENV_ENV[@]}")
bascule
expect "appareil abonné sous Symfony, présent sur notification" "$(nb_appareils symfony)" 1
expect "test sur cet appareil" "$(par_point POST /api/push/test symfony)" 200
essai 2
GOENV=("${GOENV_SHELL[@]}")
env_vapid "$VPUB" "$VPRIV" "$VSUB"

# ------------------------------------------------------------------ RB8 : journaux, puis pannes
etape RB8 "journaux"
dc logs --no-color web api board identity notification > "$PRIVE/services.log" 2>&1 || ko "journaux des services illisibles"
grep -hE "^(notification|web)-1 " "$PRIVE/web-avant.log" "$PRIVE/notification-avant.log" "$PRIVE/services.log" > "$PRIVE/nw.log"
expect "secrets, clés et points d'accès dans les journaux de notification et web" "$(grep -cFf "$PRIVE/secrets" "$PRIVE/nw.log")" 0
expect "jetons et en-têtes VAPID" "$(grep -cE 'eyJ[A-Za-z0-9_-]{10,}\.eyJ|vapid t=' "$PRIVE/nw.log")" 0
expect "adresses e-mail dans les journaux de notification et web" "$(grep -c '@exemple\.test' "$PRIVE/nw.log")" 0
expect "clés et points d'accès dans la sortie des scripts" "$(cat "$OUT"/logs/[0-9]*.log | grep -cFf "$PRIVE/secrets")" 0
expect "ERROR de notification" "$(nombre ' ERROR ' docker logs "$(cid notification)")" 0
expect "5xx de web" "$(nombre '" 5[0-9][0-9] ' docker logs "$(cid web)")" 0

etape PANNES "notification arrêtée et bascule interrompue : T2 ne reste pas sur notification-service"
"${GOENV[@]}" bash -c "$RETOUR" > "$OUT/logs/retour-avant-pannes.log" 2>&1 || die "retour avant les pannes"
expect "amont T2 avant les pannes" "$(amont NOTIFICATION_T2_UPSTREAM)" api:80

docker stop "$(cid notification)" > /dev/null
gs go-notification-t2.sh
refus "P1 notification arrêtée avant la bascule" "pré-contrôle rouge"
expect "P1 amont T2" "$(amont NOTIFICATION_T2_UPSTREAM)" api:80
docker start "$(cid notification)" > /dev/null
wait_healthy notification

commutee() { [ "$(amont NOTIFICATION_T2_UPSTREAM)" = notification:8080 ]; }
fenetre() { # nom [VAR=val...] : lance la bascule et attend la commutation
  local nom=$1
  shift
  lancer "$nom" go-notification-t2.sh "$@"
  attendre "la ligne T0" grep -q '^T0=' "$G"
  attendre "la commutation" commutee
  sleep 10
}
fin_fenetre() {
  fin_lancement
  dit "retour arrière déclenché" "== RETOUR ARRIERE"
  dit "retour confirmé" "T2 de nouveau servie par Symfony."
  expect "amont T2" "$(amont NOTIFICATION_T2_UPSTREAM)" api:80
  expect "amont T1 inchangé" "$(amont NOTIFICATION_T1_UPSTREAM)" notification:8080
  expect "appareils servis par Symfony" "$(code_b GET /api/push)" 200
}
fenetre P2-interruption
kill -INT -- "-$GO_PID"
fin_fenetre
expect "P2 bascule interrompue (Ctrl-C), code" "$RC" 130

fenetre P4-double-interruption REH_LENT="set NOTIFICATION_T2_UPSTREAM=api:80"
kill -INT -- "-$GO_PID"
retour_en_cours
fin_fenetre
expect "P4 second Ctrl-C et fermeture du terminal pendant le retour, code" "$RC" 130

# En dernier : les 502 de cette panne fermeraient ensuite la porte « 0 × 5xx ».
fenetre P3-arret-pendant-la-fenetre
t0="$(now)"
docker stop "$(cid notification)" > /dev/null
fin_fenetre
expect "P3 notification arrêtée pendant la fenêtre, code" "$RC" 1
log "P3 : de l'arrêt du service au retour sur Symfony : $(elapsed "$t0") s (attente de fin de fenêtre comprise)"
dit "P3 rouge vu par les contrôles" "ROUGE : "
docker start "$(cid notification)" > /dev/null
wait_healthy notification
exit 0
