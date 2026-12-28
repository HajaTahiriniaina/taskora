#!/bin/bash
# Répétition SC-NOTIF-039 (T3 de notification) sur PILE JETABLE, jamais « taskora » : étapes du §8 de
# docs/specs/phase-5-notification-workorder-t3.md (ce que fera le déploiement commun), puis les VRAIS scripts
# go-notification-t3.sh et check-notification-t3.sh, depuis une copie du dépôt, avec une action de board par
# seconde. Plan : docs/ops/plan-deploiement-notification-T3.md. CI : .github/workflows/rehearsal-notification-t3.yml
#
#   RB0 pile d'avant T3 (images du commit joué, T1 et T2 basculées)   RB1 essai de T2, portes fermées avant DC
#   RB2 déploiement commun                                           RB3 bascule et essai
#   RB4 panne du service push, retour arrière                        RB5 seconde bascule
#   RB6 bascule interrompue et notification arrêtée (retour auto)    RB7 rejeu de tous les événements
#   RB8 comptes, journaux                                            RB9 nettoyage
#
# Service push : SIMULÉ (nginx sous le nom fcm.googleapis.com sur le réseau push_egress rendu interne, 503 à
# la demande). Aucun appel à un vrai service push, clés VAPID et secrets jetables, aucun .env lu.
# Variables facultatives : OUT, REH_PROJECT (préfixe taskora-notif-t3-rehearsal obligatoire), REH_WEB_PORT,
# REH_API_PORT, REH_DB_PORT, KEEP=1. Sous Linux, sysctl, date et df (syntaxe macOS des scripts de go) sont
# remplacés par des doublures. Code de sortie : 0 tous les critères tenus, 1 sinon.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
# shellcheck disable=SC2015 # « test && ok || ko » : ok et ko réussissent toujours
set -u -o pipefail

P="${REH_PROJECT:-taskora-notif-t3-rehearsal}"
W_PORT="${REH_WEB_PORT:-19480}"
A_PORT="${REH_API_PORT:-19481}"
D_PORT="${REH_DB_PORT:-19307}"

refuse() { echo "REFUS : $*" >&2; exit 1; }
# ------------------------------------------------------------------ gardes, avant toute commande Docker
case "$P" in
  taskora-notif-t3-rehearsal | taskora-notif-t3-rehearsal-*) ;;
  *) refuse "projet « $P » : seul un projet taskora-notif-t3-rehearsal est admis (jamais « taskora »)" ;;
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
OUT="${OUT:-$(mktemp -d "${TMPDIR:-/tmp}/rehearsal-notification-t3.XXXXXX")}"
mkdir -p "$OUT/logs" "$OUT/home" "$OUT/shims" "$OUT/prod" "$OUT/tls" "$OUT/mesures"
chmod 700 "$OUT/home"
PRIVE="$(mktemp -d "${TMPDIR:-/tmp}/reh-t3-prive.XXXXXX")" # jetons et secrets : jamais publié
M="$OUT/mesures"
: > "$OUT/journal.txt"
: > "$OUT/resultats.txt"
for f in actions delays probe-board probe-notif windows; do : > "$M/$f.txt"; done
FAILS=0
STARTED=0
RB=RB0
RB_FAILS=0
GO_PID=""
PIDS=""

log() { echo "$(date -u +%H:%M:%S) [$RB] $*" | tee -a "$OUT/journal.txt"; }
ok() { log "OK    $*"; }
ko() { log "ECHEC $*"; FAILS=$((FAILS + 1)); RB_FAILS=$((RB_FAILS + 1)); }
die() { ko "$* (arrêt)"; exit 1; }
expect() { if [ "$2" = "$3" ]; then ok "$1 = $2"; else ko "$1 = $2, attendu $3"; fi; }
fin_etape() { echo "$RB $([ "$RB_FAILS" = 0 ] && echo REUSSIE || echo "ECHEC ($RB_FAILS)")" >> "$OUT/resultats.txt"; }
etape() { fin_etape; RB=$1; RB_FAILS=0; shift; log "=== $*"; }
now() { perl -MTime::HiRes=time -e 'printf "%.3f", time'; }
elapsed() { awk -v a="$1" -v b="$(now)" 'BEGIN{printf "%.2f", b - a}'; }

at_most() { # libellé obtenu maximum
  if awk -v a="$2" -v b="$3" 'BEGIN{exit !(a != "" && a + 0 <= b + 0)}'; then ok "$1 = $2 (max $3)"; else ko "$1 = $2, maximum $3"; fi
}

# ------------------------------------------------------------------ pile
export COMPOSE_PROJECT_NAME="$P"
export COMPOSE_FILE="$OUT/prod/docker-compose.yml:$OUT/prod/docker-compose.notification-egress.yml:$OUT/prod/docs/ops/scripts/rehearsal-notification-t3.override.yml:$OUT/prod/docker-compose.reh.yml"
unset COMPOSE_PROFILES
PROFILS=(--profile identity --profile board --profile notification)
dc() { (cd "$OUT/prod" && docker compose "${PROFILS[@]}" "$@"); }
sql() { dc exec -T database sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -uroot -N -B -e "$1"' sh "$1"; }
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
  rm -f "${OUT:?}/run"
  # Seulement les groupes et boucles lancés par ce script.
  [ -z "$GO_PID" ] || kill -TERM -- "-$GO_PID" 2> /dev/null
  for pid in $PIDS; do kill "$pid" 2> /dev/null; done
  fin_etape
  if [ "$STARTED" = 1 ]; then
    dc logs --no-color --timestamps > "$OUT/logs/compose.log" 2>&1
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
  rm -rf "${PRIVE:?}"
  echo "===== RESULTATS" | tee -a "$OUT/journal.txt"
  tee -a "$OUT/journal.txt" < "$OUT/resultats.txt"
  echo "échecs : $FAILS ; journaux : $OUT" | tee -a "$OUT/journal.txt"
  [ "$status" -ne 0 ] || [ "$FAILS" = 0 ] || status=1
  exit "$status"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

# ------------------------------------------------------------------ RB0 : pile d'avant T3
log "=== pile neuve $P (ports $W_PORT, $A_PORT, $D_PORT)"
[ "$(nombre . docker ps -aq --filter "label=com.docker.compose.project=$P")" = 0 ] || die "des conteneurs du projet $P existent déjà (ou docker illisible)"
git -C "$REPO" archive HEAD | tar -x -C "$OUT/prod" || die "archive du commit joué"
git clone -q "$REPO" "$OUT/outils" || die "copie du dépôt"
git -C "$OUT/outils" checkout -q --detach "$(git -C "$REPO" rev-parse HEAD)" || die "copie du dépôt : commit"
# Le compte rendu présent dans la copie jetable est retiré : la porte est d'abord jouée sans lui.
rm -f "${OUT:?}"/outils/docs/reviews/*repetition-notification-t3*.md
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
VSUB="mailto:repetition@exemple.test"
paire
export NOTIFICATION_VAPID_PUBLIC_KEY="$PUB" NOTIFICATION_VAPID_PRIVATE_KEY="$PRIV" NOTIFICATION_VAPID_SUBJECT="$VSUB"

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
  log_format push '$request_method $status';
  access_log /dev/stdout push;
  server {
    listen 443 ssl;
    server_name fcm.googleapis.com;
    ssl_certificate /reh/srv.crt;
    ssl_certificate_key /reh/srv.key;
    location / {
      if (-f /reh/panne) { return 503; }
      return 201;
    }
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
    environment:
      VAPID_PUBLIC_KEY: \${NOTIFICATION_VAPID_PUBLIC_KEY}
      VAPID_PRIVATE_KEY: \${NOTIFICATION_VAPID_PRIVATE_KEY}
      VAPID_SUBJECT: \${NOTIFICATION_VAPID_SUBJECT}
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
        - subnet: 11.213.9.0/24
EOF

export WEB_PORT="$W_PORT" API_PORT="$A_PORT" DB_PORT="$D_PORT" WEB_BIND=127.0.0.1 API_BIND=127.0.0.1 DB_BIND=127.0.0.1
export BOARD_GRANT_COMMENT_FILES=on
# État d'avant le déploiement commun : board appelle Symfony, api ne connaît pas le second secret.
export NOTIFICATION_INTERNAL_URL="" REH_API_T3_SECRET=""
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

PLAN="$OUT/outils/docs/ops/plan-deploiement-notification-T3.md"
# Blocs « bash » du plan : ils se collent dans un zsh interactif, où « # » n'est pas un commentaire et « [!… »
# rappelle l'historique.
blocs="$(awk '/^```bash/{b=1; next} /^```/{b=0} b' "$PLAN")"
expect "plan : lignes à « # » dans les blocs à coller" "$(grep -cE '(^|[[:space:]])#([[:space:]]|$)' <<< "$blocs")" 0
expect "plan : motif « [! » dans les blocs à coller" "$(grep -cF '[!' <<< "$blocs")" 0
# documentee FONCTION ARGS... : fonction écrite dans le plan, jouée telle quelle depuis la copie jetable.
# SUBST : script sed facultatif appliqué au texte (panne simulée). Fonction absente du plan : code 127.
documentee() {
  local f m src=""
  for f in notification_prete sondes_dc sqlo outbox_failed outbox_rejouer; do
    m="/^$f() {/,/^}/p" # à part : bash 3.2 développe les accolades dans "$(...)"
    src="$src
$(sed -n "$m" "$PLAN" | sed "${SUBST:-}")"
  done
  (cd "$OUT/prod" && dcn() { dc "$@"; } && eval "$src" && "$@")
}
joue() { # fichier FONCTION ARGS... : sortie dans $G, code dans $RC
  G="$OUT/logs/$1.log"
  shift
  documentee "$@" > "$G" 2>&1
  RC=$?
  echo "----- $* (code $RC) : $(basename "$G")" >> "$OUT/journal.txt"
  sed 's/^/    | /' "$G"
}

t0="$(now)"
dc build api web identity board notification jwt-public > "$OUT/logs/build.log" 2>&1 || { tail -40 "$OUT/logs/build.log"; die "construction des images"; }
docker run --rm -u 0 --entrypoint keytool -v "$OUT/tls:/w" "$P-notification:latest" -importcert -noprompt -alias reh \
  -file /w/ca.crt -keystore /w/truststore.p12 -storetype PKCS12 -storepass changeit > "$OUT/logs/keytool.log" 2>&1 || { cat "$OUT/logs/keytool.log"; die "magasin de confiance de test"; }
ok "images construites en $(elapsed "$t0") s"
STARTED=1
dc up -d --no-build database api converter web identity board notification push-sim > "$OUT/logs/up.log" 2>&1 || { tail -30 "$OUT/logs/up.log"; die "up -d"; }
wait_healthy database api identity board notification
dc exec -T web taskora-upstream set IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 \
  BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board \
  NOTIFICATION_T1_UPSTREAM=notification:8080 NOTIFICATION_T2_UPSTREAM=notification:8080 > /dev/null || die "amonts de départ"
wait_route() { # chemin : cinq réponses 200 de suite par web (nginx peut garder l'ancienne adresse)
  end=$((SECONDS + 300))
  good=0
  auth=()
  [ -f "$PRIVE/h-b" ] && auth=(-H @"$PRIVE/h-b")
  while [ "$good" -lt 5 ]; do
    [ "$SECONDS" -lt "$end" ] || die "web ne répond pas en 200 sur $1"
    if [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' ${auth[@]+"${auth[@]}"} "$BASE$1")" = 200 ]; then good=$((good + 1)); else good=0; fi
    sleep 0.5
  done
}
wait_route /api/health

# ------------------------------------------------------------------ jeu de référence (API publique)
password="reh-$(openssl rand -hex 16)"
register() { curl -fsS -m 30 -H 'Content-Type: application/json' \
  --data "$(jq -nc --arg n "$1" --arg e "$2" --arg p "$password" '{name:$n,email:$e,password:$p}')" "$BASE/api/auth/register"; }
owner="$(register Alice alice-t3@exemple.test)" || die "inscription A"
bob="$(register Bruno bruno-t3@exemple.test)" || die "inscription B"
(umask 077; echo "Authorization: Bearer $(jq -r .token <<< "$owner")" > "$PRIVE/h-a"; echo "Authorization: Bearer $(jq -r .token <<< "$bob")" > "$PRIVE/h-b")
BOB="$(jq -r .user.id <<< "$bob")"
as_a() { curl -fsS -m 30 -H @"$PRIVE/h-a" -H 'Content-Type: application/json' --data "$2" "$BASE$1"; }
code_b() { # méthode chemin [fichier_corps] : code HTTP
  if [ "$#" = 3 ]; then curl -s -m 30 -o /dev/null -w '%{http_code}' -X "$1" -H @"$PRIVE/h-b" -H 'Content-Type: application/json' --data @"$3" "$BASE$2"
  else curl -s -m 30 -o /dev/null -w '%{http_code}' -X "$1" -H @"$PRIVE/h-b" "$BASE$2"; fi
}
board="$(as_a /api/boards '{"title":"Repetition"}' | jq -er .id)" || die "tableau non créé"
list="$(as_a "/api/boards/$board/lists" '{"title":"Liste"}' | jq -er .id)" || die "liste non créée"
list2="$(as_a "/api/boards/$board/lists" '{"title":"Suite"}' | jq -er .id)" || die "seconde liste non créée"
CARD="$(as_a "/api/lists/$list/cards" '{"title":"Carte"}' | jq -er .id)" || die "carte non créée"
as_a "/api/boards/$board/members" '{"email":"bruno-t3@exemple.test"}' > /dev/null || die "membre non ajouté"
as_a "/api/cards/$CARD/assignees" "{\"userId\":$BOB}" > /dev/null || die "membre non assigné"
appareil() { # nom : abonnement synthétique, hôte de la liste blanche (le simulateur)
  paire
  local e a
  e="https://fcm.googleapis.com/fcm/send/reh-$1-$(openssl rand -hex 12)"
  a="$(openssl rand 16 | b64u)"
  printf '%s\n' "${e##*/}" "$a" >> "$PRIVE/secrets"
  (umask 077
    jq -nc --arg e "$e" --arg k "$PUB" --arg a "$a" --arg d "$1" '{endpoint:$e,keys:{p256dh:$k,auth:$a},device:$d}' > "$PRIVE/sub-$1.json"
    jq -nc --arg e "$e" '{endpoint:$e}' > "$PRIVE/ep-$1.json")
}
id_de() { curl -fsS -m 30 -H @"$PRIVE/h-b" "$BASE/api/push" | jq -r --arg d "$1" '[.devices[] | select(.device == $d)][0].id // empty'; }
pending() { sql "SELECT COUNT(*) FROM notification.push_delivery WHERE status = 'PENDING'"; }
outbox_n() { sql "SELECT COUNT(*) FROM board.outbox_message WHERE destination = 'symfony-notifications' AND status = '$1'"; }
# relayed PORT DEPUIS : appels internes servis en 200 par cet amont.
relayed() { dc logs --no-color --since "$2" web 2> /dev/null | grep -cE "\"POST /internal/notifications HTTP/1\.1\" 200 [0-9]+ upstream=[0-9.]+:$1/200"; }
attendre_zero() { # libellé secondes commande...
  local quoi=$1 end=$((SECONDS + $2)) t=$SECONDS
  shift 2
  until [ "$("$@")" = 0 ]; do
    [ "$SECONDS" -lt "$end" ] || break
    sleep 3
  done
  expect "$quoi (après $((SECONDS - t)) s)" "$("$@")" 0
}

# ------------------------------------------------------------------ RB1 : essai de T2, portes avant DC
etape RB1 "essai de T2 par l'API, portes de T3 fermées avant le déploiement commun"
date -u +%Y-%m-%dT%H:%M:%SZ > "$D_NOTIF_DIR/nt2-T0.txt"
for d in premier second reste; do appareil "$d"; done
expect "T2 : activer (deux appareils)" "$(code_b POST /api/push/subscriptions "$PRIVE/sub-premier.json")/$(code_b POST /api/push/subscriptions "$PRIVE/sub-second.json")" 201/201
expect "T2 : envoyer un test" "$(code_b POST /api/push/test "$PRIVE/ep-premier.json")" 200
expect "T2 : désactiver" "$(code_b DELETE /api/push/subscriptions "$PRIVE/ep-premier.json")" 204
expect "T2 : retirer un autre appareil" "$(code_b DELETE "/api/push/devices/$(id_de second)")" 204
expect "appareil de B pour les bannières" "$(code_b POST /api/push/subscriptions "$PRIVE/sub-reste.json")" 201
"${GOENV[@]}" D="$D_BOARD_DIR" bash -c '. "$1/session.sh" && verify_baseline t5' sh "$OPS" > "$OUT/logs/board-baseline.log" 2>&1
grep -qx 'exit=0' "$OUT/logs/board-baseline.log" && [ -s "$D_BOARD_DIR/verify-t5/baseline.json" ] && ok "référence verify de board" || { tail -20 "$OUT/logs/board-baseline.log"; die "référence verify de board"; }

# Une action par seconde (commentaire de A sur la carte assignée à B) et deux sondes, jusqu'à RB7.
follow() { # numéro début : délai action → notification visible par le destinataire
  end=$((SECONDS + 15))
  while [ "$SECONDS" -lt "$end" ]; do
    if [[ "$(curl -s -m 2 -H @"$PRIVE/h-b" "$BASE/api/notifications")" == *"reh-$1-fin"* ]]; then
      echo "$1 $2 $(awk -v a="$2" -v b="$(now)" 'BEGIN{printf "%d", (b - a) * 1000}')" >> "$M/delays.txt"
      return
    fi
    sleep 0.1
  done
  echo "$1 $2 15000" >> "$M/delays.txt"
}
actions_loop() {
  n=0
  while [ -f "$OUT/run" ]; do
    n=$((n + 1))
    s="$(now)"
    code="$(curl -s -m 10 -o /dev/null -w '%{http_code}' -H @"$PRIVE/h-a" -H 'Content-Type: application/json' \
      --data "{\"content\":\"reh-$n-fin\"}" "$BASE/api/cards/$CARD/comments")"
    echo "$n $s $code" >> "$M/actions.txt"
    [ "$code" = 201 ] && follow "$n" "$s" &
    sleep "$(awk -v a="$s" -v b="$(now)" 'BEGIN{d = 1 - (b - a); if (d < 0) d = 0; printf "%.3f", d}')"
  done
  wait
}
read_loop() { # chemin fichier : environ 5 requêtes par seconde
  while [ -f "$OUT/run" ]; do
    s="$(now)"
    echo "$s $(curl -s -m 2 -o /dev/null -w '%{http_code}' -H @"$PRIVE/h-b" "$BASE$1")" >> "$2"
    sleep 0.2
  done
}
touch "$OUT/run"
actions_loop &
ACTIONS_PID=$!
read_loop /api/boards "$M/probe-board.txt" &
PIDS="$ACTIONS_PID $!"
read_loop /api/notifications/unread-count "$M/probe-notif.txt" &
PIDS="$PIDS $!"
sleep 30
[ "$(sql "SELECT COUNT(*) FROM board.outbox_message")" -gt 0 ] || die "les actions ne passent pas par board (outbox vide)"

gs go-notification-t3.sh DRY=1
refus "porte sans compte rendu de répétition" "aucun compte rendu de répétition de T3"
CR="$OUT/outils/docs/reviews/2000-01-01-repetition-notification-t3.md"
echo "REPETITION_T3=REUSSIE" > "$CR"
gs go-notification-t3.sh DRY=1
refus "porte avant le déploiement commun" "api n'a pas INTERNAL_SECRET_BOARD_TO_NOTIFICATION"
expect "amont T3 après les refus" "$(amont NOTIFICATION_T3_UPSTREAM)" api:80

# ------------------------------------------------------------------ RB2 : déploiement commun
recreate() { # service : recréation chronométrée, fenêtre notée « recreate-<service> »
  svc="$1"
  s="$(now)"
  dc up -d --wait --no-deps --no-build --force-recreate "$svc" > "$OUT/logs/recreate-$svc.log" 2>&1 || die "recréation de $svc en échec"
  case "$svc" in
    board) wait_healthy board; wait_route /api/boards ;;
    notification) wait_healthy notification; wait_route /api/notifications/unread-count ;;
    api) wait_healthy api; wait_route /api/health ;;
    web) wait_route /api/health ;;
  esac
  e="$(now)"
  echo "recreate-$svc $s $e" >> "$M/windows.txt"
  log "recréation de $svc (jusqu'au retour par web) : $(awk -v a="$s" -v b="$e" 'BEGIN{printf "%.1f", b - a}') s"
}
probe() { # base secret : POST {} depuis api ; « statut corps »
  dc exec -T -e S="$2" api sh -c \
    'curl -s -m 10 -o /tmp/reh-probe -w "%{http_code}" -H "Content-Type: application/json" -H "X-Internal-Secret: $S" -d "{}" "$1/internal/notifications"; printf " "; cat /tmp/reh-probe' sh "$1"
}
etape RB2 "déploiement commun : notification, api (second secret), web, sondes, board (amont T3 à api:80)"
expect "secret passé en argument de curl (script de go, plan)" \
  "$(cat "$OPS/go-notification-t3.sh" "$PLAN" | grep -c -- '-H "X-Internal-Secret')" 0
joue P0-prete notification_prete
expect "DC, contrôle avant notification : egress et clés VAPID, code" "$RC" 0
(export NOTIFICATION_VAPID_PRIVATE_KEY=; joue P0-sans-cle notification_prete; exit "$RC")
expect "DC, clé VAPID absente : contrôle rouge, code" "$?" 1
(export COMPOSE_FILE="${COMPOSE_FILE/:$OUT\/prod\/docker-compose.notification-egress.yml/}"; joue P0-sans-egress notification_prete; exit "$RC")
expect "DC, surcouche egress absente : contrôle rouge, code" "$?" 1
expect "DC, contrôle : aucune clé affichée" "$(cat "$OUT"/logs/P0-*.log | grep -cFf "$PRIVE/secrets")" 0
recreate notification
joue P0-sondes-sans-secret sondes_dc
refus "DC, sondes avec api sans le second secret" "ARRET : sonde http://api:80 : 401"
expect "contre-épreuve : api sans le second secret" "$(probe http://api:80 "$INTERNAL_SECRET_BOARD_TO_NOTIFICATION" | cut -d' ' -f1)" 401
export REH_API_T3_SECRET="$INTERNAL_SECRET_BOARD_TO_NOTIFICATION"
recreate api
recreate web
expect "amont T3 après recréation de web" "$(amont NOTIFICATION_T3_UPSTREAM)" api:80
for base in http://api:80 http://notification:8080 http://web:8088; do
  answer="$(probe "$base" "$INTERNAL_SECRET_BOARD_TO_NOTIFICATION")"
  case "$answer" in
    400\ *eventId*obligatoire*) ok "sonde $base : 400 eventId obligatoire" ;;
    *) die "sonde $base : statut ${answer%% *}" ;;
  esac
done
joue P0-sondes sondes_dc
expect "DC, sondes documentées, code" "$RC" 0
expect "DC, sondes documentées : trois 400" "$(grep -c ' : 400$' "$G")" 3
SUBST='s#http://notification:8080#http://absent.invalid:8080#'
joue P0-sondes-000 sondes_dc
SUBST=""
refus "DC, adresse injoignable" "ARRET : sonde http://absent.invalid:8080 : 000"
absent "DC : arrêt à la première sonde rouge" "sonde http://web:8088"
export NOTIFICATION_INTERNAL_URL=http://web:8088
recreate board
sleep 12
date -u +%Y-%m-%dT%H:%M:%SZ > "$D_NOTIF_DIR/dc-fin.txt"
since="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
sleep 30
[ "$(relayed 80 "$since")" -gt 0 ] && ok "board → web:8088 → api:80 en 200" || ko "aucun appel interne servi par api"
expect "outbox FAILED" "$(outbox_n FAILED)" 0

# ------------------------------------------------------------------ RB3 : bascule et essai
dans_la_fenetre() { # libellé début : actions acceptées depuis cet instant
  local n
  n=$(awk -v a="$2" '$2 >= a && $3 == 201' "$M/actions.txt" | wc -l | tr -d ' ')
  [ "$n" -gt 0 ] && ok "$1 : $n actions acceptées pendant ce temps" || ko "$1 : aucune action acceptée"
}
bascule() {
  gs go-notification-t3.sh DRY=1
  expect "bascule DRY, code" "$RC" 0
  dit "portes vertes" "DRY : portes vertes"
  expect "amont T3 après DRY" "$(amont NOTIFICATION_T3_UPSTREAM)" api:80
  s="$(now)"
  # web a été recréé par le déploiement commun : les traces de l'essai de T2 sont à confirmer (OUI).
  REP=OUI
  gs go-notification-t3.sh
  expect "bascule, code" "$RC" 0
  dit "essai de T2 : confirmation demandée" "Le journal de web ne remonte plus"
  dit "bascule confirmée" "T3 BASCULEE, contrôles à chaud verts"
  dit "rappel du .env avec le retour" "remettre NOTIFICATION_T3_UPSTREAM=api:80 dans le .env"
  log "bascule complète (portes, sauvegarde, référence, contrôles) : $(elapsed "$s") s"
  dans_la_fenetre "bascule" "$s"
  expect "amont T3" "$(amont NOTIFICATION_T3_UPSTREAM)" notification:8080
  RETOUR="$(sed -n 's/^Retour arrière : //p' "$G" | tail -1)"
  [ -n "$RETOUR" ] || die "commande de retour arrière absente"
}
gestes() { # les trois gestes de l'essai, sur une carte neuve
  local c
  c="$(as_a "/api/lists/$list/cards" '{"title":"Essai"}' | jq -er .id)" || die "carte d'essai"
  as_a "/api/cards/$c/assignees" "{\"userId\":$BOB}" > /dev/null || die "essai : assigner"
  as_a "/api/cards/$c/comments" '{"content":"Essai"}' > /dev/null || die "essai : commenter"
  as_a "/api/cards/$c/move" "{\"listId\":$list2,\"position\":0}" > /dev/null || die "essai : déplacer"
  sleep 8
}
essai() {
  ARGS=(essai)
  gs check-notification-t3.sh
  expect "contrôle avant les gestes, code" "$RC" 2
  dit "gestes exigés" "ESSAI INCOMPLET : finis l'essai et relance"
  absent "essai seul incomplet : aucun retour proposé" "Retour arrière : "
  gestes
  ARGS=(essai)
  gs check-notification-t3.sh
  expect "contrôle après les gestes, code" "$RC" 0
  dit "contrôle conforme" "CONTROLE essai : CONFORME"
  absent "aucun doublon signalé" "ATTENTION : doublons"
}
etape RB3 "bascule T3 par go-notification-t3.sh sous charge, puis essai"
gs go-notification-t3.sh
refus "sans terminal : essai de T2 à confirmer" "il n'y a pas de terminal"
expect "amont T3 après ce refus" "$(amont NOTIFICATION_T3_UPSTREAM)" api:80
# Seule la sonde {} refusée par InternalNotificationController, dans le journal d'api, n'est pas une erreur.
sonde_de() { printf '%s' '{"message":"Uncaught PHP Exception Symfony\\Component\\HttpKernel\\Exception\\BadRequestHttpException: \"Le champ \"eventId\" est obligatoire.\" at '"$1"' line 65","level_name":"ERROR"}'; }
L_SONDE="$(sonde_de InternalNotificationController.php)"
L_AUTRE="$(sonde_de BoardController.php)"
gs go-notification-t3.sh DRY=1 REH_AJOUT_DE=api REH_AJOUT="$L_AUTRE"
refus "porte : même refus venu d'un autre contrôleur" "lignes d'erreur depuis"
gs go-notification-t3.sh DRY=1 REH_AJOUT_DE=api REH_AJOUT="$L_SONDE"
expect "porte : sonde d'api écartée, code" "$RC" 0
gs go-notification-t3.sh DRY=1 REH_AJOUT_DE=board REH_AJOUT=" ERROR $L_SONDE"
refus "porte : la même ligne chez board" "lignes d'erreur depuis"
# Ligne de journal d'api telle que Symfony l'écrit : refus d'un utilisateur (400, 409, 422 : niveau 400), puis 500.
REFUS_4XX='{"message":"Uncaught PHP Exception Reh\\HttpException: \"refus\" at Reh.php line 1","context":{},"level":400,"level_name":"ERROR","channel":"request","datetime":"reh"}'
ERREUR_500='{"message":"Uncaught PHP Exception RuntimeException: \"panne\" at Reh.php line 1","context":{},"level":500,"level_name":"CRITICAL","channel":"request","datetime":"reh"}'
ligne_web() { # requête statut octets secondes : ligne du journal public de web
  printf '10.0.0.1 - - [%s] "%s HTTP/1.1" %s %s "-" "reh" rt=%s' "$(date -u '+%d/%b/%Y:%H:%M:%S +0000')" "$1" "$2" "$3" "$4"
}
OCCUPE="$(ligne_web 'POST /api/import/trello' 503 69 20.100)"
ABOUTI="$(ligne_web 'POST /api/import/trello' 201 500 0.200)"
gs go-notification-t3.sh DRY=1 REH_AJOUT_DE=api REH_AJOUT="$ERREUR_500"
refus "porte : un 500 d'api" "lignes d'erreur depuis"
gs go-notification-t3.sh DRY=1 REH_AJOUT_DE=api REH_AJOUT="$REFUS_4XX"
expect "porte : un refus 400 d'api n'est pas une erreur, code" "$RC" 0
gs go-notification-t3.sh DRY=1 REH_AJOUT_DE=web REH_AJOUT="$OCCUPE
$ABOUTI"
expect "porte : 503 d'import en cours suivi d'un 201, code" "$RC" 0
dit "porte : 503 compté à part" "503 « import en cours » (à part) : 1"
gs go-notification-t3.sh DRY=1 REH_AJOUT_DE=web REH_AJOUT="$OCCUPE"
refus "porte : 503 sans import abouti après lui" "import bloqué"
gs go-notification-t3.sh DRY=1 REH_AJOUT_DE=web REH_AJOUT="$(ligne_web 'POST /api/import/trello' 503 69 0.004)"
refus "porte : 503 rendu tout de suite" "1 réponses 5xx depuis"
bascule
essai
controle() { # mode [VAR=val...] : joue check-notification-t3.sh
  ARGS=("$1")
  shift
  gs check-notification-t3.sh "$@"
}
controle chaud REH_AJOUT_DE=api REH_AJOUT="$L_AUTRE"
refus "contrôle : même refus venu d'un autre contrôleur" "erreurs dans les journaux"
controle chaud REH_AJOUT_DE=api REH_AJOUT="$L_SONDE"
expect "contrôle : sonde d'api écartée, code" "$RC" 0
controle chaud REH_AJOUT_DE=board REH_AJOUT=" ERROR $L_SONDE"
refus "contrôle : la même ligne chez board" "erreurs dans les journaux"
controle chaud REH_AJOUT_DE=api REH_AJOUT="$ERREUR_500"
refus "contrôle : un 500 d'api" "erreurs dans les journaux"
controle chaud REH_AJOUT_DE=api REH_AJOUT="$REFUS_4XX"
expect "contrôle : un refus 400 d'api n'est pas une erreur, code" "$RC" 0
controle chaud REH_AJOUT_DE=web REH_AJOUT="$OCCUPE
$ABOUTI"
expect "contrôle : 503 d'import en cours suivi d'un 201, code" "$RC" 0
dit "contrôle : 503 compté à part" "503 « import en cours » (à part) : 1"
controle chaud REH_AJOUT_DE=web REH_AJOUT="$OCCUPE"
refus "contrôle : 503 sans import abouti après lui" "ROUGE : import bloqué"
controle chaud REH_AJOUT_DE=web REH_AJOUT="$OCCUPE
$OCCUPE
$OCCUPE
$OCCUPE
$ABOUTI"
refus "contrôle : quatre 503 d'import en cours" "ROUGE : import bloqué"
# Le même geste deux fois à moins de 5 s : V-N5 monte.
for _ in 1 2; do as_a "/api/cards/$CARD/comments" '{"content":"Double"}' > /dev/null || die "double commentaire"; done
sleep 8
controle essai
expect "contrôle d'essai avec doublons, code" "$RC" 0
dit "doublons : avertissement explicite" "ATTENTION : doublons de notifications en hausse (V-N5"
controle chaud
refus "contrôle à chaud avec doublons" "doublons de notifications en hausse"

# ------------------------------------------------------------------ RB4 : panne du service push et retour
etape RB4 "service push en panne (503), bannières en attente, retour arrière par la commande affichée"
s="$(now)"
touch "$OUT/tls/panne"
sleep 20
n="$(pending)"
[ "$n" -gt 0 ] && ok "bannières en attente pendant la panne : $n" || ko "aucune bannière en attente : mesure sans objet"
dans_la_fenetre "panne du service push" "$s"
r0="$(now)"
"${GOENV[@]}" bash -c "$RETOUR" > "$OUT/logs/retour-arriere.log" 2>&1 && ok "commande de retour jouée en $(elapsed "$r0") s" || ko "commande de retour en échec"
expect "amont T3" "$(amont NOTIFICATION_T3_UPSTREAM)" api:80
since="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
sleep 10
rm -f "${OUT:?}/tls/panne"
attendre_zero "bannières en attente au retour arrière, toutes reprises" 450 pending
expect "file push FAILED" "$(sql "SELECT COUNT(*) FROM notification.push_delivery WHERE status = 'FAILED'")" 0
[ "$(relayed 80 "$since")" -gt 0 ] && ok "appels internes de nouveau servis par api" || ko "aucun appel interne servi par api après le retour"

# ------------------------------------------------------------------ RB5 : seconde bascule
etape RB5 "seconde bascule et essai"
bascule
essai

# ------------------------------------------------------------------ RB6 : interruptions et notification arrêtée
etape RB6 "bascule interrompue (Ctrl-C, double Ctrl-C et HUP), puis notification arrêtée pendant la fenêtre"
"${GOENV[@]}" bash -c "$RETOUR" > "$OUT/logs/retour-avant-pannes.log" 2>&1 || die "retour avant les pannes"
expect "amont T3 avant les pannes" "$(amont NOTIFICATION_T3_UPSTREAM)" api:80
lancer() { # nom script [VAR=val...] : joue un script de go dans son propre groupe de processus, en arrière-plan
  G="$OUT/logs/$1.log"
  local script=$2
  shift 2
  rm -f "${OUT:?}/marque"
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
commutee() { [ "$(amont NOTIFICATION_T3_UPSTREAM)" = notification:8080 ]; }
fenetre() { # nom [VAR=val...] : lance la bascule et attend la commutation
  local nom=$1
  shift
  lancer "$nom" go-notification-t3.sh REH_REPONSES=OUI "$@"
  attendre "la ligne T0" grep -q '^T0=' "$G"
  attendre "la commutation" commutee
  sleep 10
}
fin_fenetre() {
  fin_lancement
  dit "retour arrière déclenché" "== RETOUR ARRIERE"
  dit "retour confirmé" "T3 de nouveau servie par Symfony."
  dit "retour : un message FAILED n'est pas rejoué, dit" "n'est pas rejoué par le retour"
  expect "amont T3" "$(amont NOTIFICATION_T3_UPSTREAM)" api:80
  expect "amont T2 inchangé" "$(amont NOTIFICATION_T2_UPSTREAM)" notification:8080
}
fenetre P2-interruption
kill -INT -- "-$GO_PID"
fin_fenetre
expect "bascule interrompue (Ctrl-C), code" "$RC" 130

fenetre P4-double-interruption REH_LENT="set NOTIFICATION_T3_UPSTREAM=api:80"
kill -INT -- "-$GO_PID"
retour_en_cours
fin_fenetre
expect "second Ctrl-C et fermeture du terminal pendant le retour, code" "$RC" 130

# En dernier : les 502 de cette panne fermeraient ensuite la porte « 0 × 5xx ».
fenetre P3-arret-pendant-la-fenetre
s="$(now)"
docker stop "$(cid notification)" > /dev/null
fin_fenetre
expect "notification arrêtée pendant la fenêtre, code" "$RC" 1
dit "rouge vu par les contrôles" "ROUGE : "
dans_la_fenetre "notification arrêtée" "$s"
docker start "$(cid notification)" > /dev/null
wait_healthy notification
wait_route /api/notifications/unread-count
echo "panne $s $(now)" >> "$M/windows.txt"

# ------------------------------------------------------------------ RB7 : rejeu
etape RB7 "arrêt des actions, puis rejeu de tous les événements livrés, sur Symfony et sur notification-service"
rm -f "${OUT:?}/run"
wait "$ACTIONS_PID" 2> /dev/null
sleep 2
attendre_zero "outbox PENDING après les actions" 360 outbox_n PENDING
expect "outbox FAILED" "$(outbox_n FAILED)" 0
compte_notifications() { sql "SELECT COUNT(*) FROM taskora.notification"; }
rejeu() { # amont port
  local n0 p0 m since r
  dc exec -T web taskora-upstream set NOTIFICATION_T3_UPSTREAM="$1" > /dev/null || die "amont $1"
  sleep 3
  n0="$(compte_notifications)"
  p0="$(sql "SELECT COUNT(*) FROM notification.push_delivery")"
  m="$(outbox_n DELIVERED)"
  since="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  sql "UPDATE board.outbox_message SET status = 'PENDING', attempts = 0, available_at = UTC_TIMESTAMP(6), delivered_at = NULL WHERE destination = 'symfony-notifications' AND status = 'DELIVERED'"
  attendre_zero "rejeu vers $1 : outbox PENDING" 600 outbox_n PENDING
  sleep 3
  r="$(relayed "$2" "$since")"
  [ "$m" -gt 200 ] && [ "$r" -ge "$m" ] && ok "rejeu vers $1 : $m événements acceptés à nouveau" || ko "rejeu vers $1 : $r acceptés sur $m"
  expect "rejeu vers $1 : notifications créées en plus" "$(($(compte_notifications) - n0))" 0
  expect "rejeu vers $1 : bannières ajoutées" "$(($(sql "SELECT COUNT(*) FROM notification.push_delivery") - p0))" 0
  expect "rejeu vers $1 : outbox FAILED" "$(outbox_n FAILED)" 0
}
rejeu api:80 80
rejeu notification:8080 8080
# Rejeu d'un message FAILED par les commandes du plan (ligne livrée mise en échec à la main).
id="$(sql "SELECT MIN(id) FROM board.outbox_message WHERE destination = 'symfony-notifications' AND status = 'DELIVERED'")"
n0="$(compte_notifications)"
sql "UPDATE board.outbox_message SET status = 'FAILED', delivered_at = NULL, last_error = 'PERMANENT_FAILURE' WHERE id = $id"
joue P9-failed outbox_failed
expect "plan : liste des FAILED, code" "$RC" 0
expect "plan : liste des FAILED, ligne attendue" "$(awk -v i="$id" '$1 == i' "$G" | wc -l | tr -d ' ')" 1
joue P9-refus outbox_rejouer "$id OR 1=1"
expect "plan : rejeu sans liste d'identifiants refusé, code" "$RC" 1
for mauvais in "" "$id;1" "a"; do
  joue P9-refus-bis outbox_rejouer "$mauvais"
  expect "plan : rejeu de « $mauvais » refusé, code" "$RC" 1
done
joue P9-rejeu outbox_rejouer "$id"
expect "plan : rejeu du message FAILED, code" "$RC" 0
attendre_zero "plan : outbox PENDING après le rejeu" 360 outbox_n PENDING
expect "plan : message rejoué" "$(sql "SELECT status FROM board.outbox_message WHERE id = $id")" DELIVERED
expect "plan : notifications créées en plus" "$(($(compte_notifications) - n0))" 0
dc exec -T web taskora-upstream set NOTIFICATION_T3_UPSTREAM=api:80 > /dev/null || die "amont final"

# ------------------------------------------------------------------ RB8 : comptes et journaux
etape RB8 "aucune notification perdue ni en double, coupures, délais, journaux"
sql "SELECT SUBSTRING(message, LOCATE('reh-', message)), COUNT(*) FROM taskora.notification WHERE recipient_id = $BOB AND message LIKE '%reh-%-fin' GROUP BY 1" > "$M/notifications.txt"
read -r sent accepted lost dup <<< "$(awk '
  FNR == NR { split($1, m, "-"); count[m[2]] = $2; next }
  { sent++; c = count[$1] + 0; if ($3 == 201) { ok++; if (c == 0) lost++ } if (c > 1) dup++ }
  END { print sent + 0, ok + 0, lost + 0, dup + 0 }' "$M/notifications.txt" "$M/actions.txt")"
log "actions envoyées=$sent acceptées=$accepted"
[ "$accepted" -ge 300 ] && ok "au moins 300 actions acceptées" || ko "seulement $accepted actions acceptées (300 attendues)"
expect "notifications perdues (action acceptée sans notification)" "$lost" 0
expect "notifications en double" "$dup" 0
expect "notifications hors destinataire" "$(sql "SELECT COUNT(*) FROM taskora.notification WHERE recipient_id <> $BOB AND message LIKE '%reh-%-fin'")" 0

# Erreurs vues par le client, rangées par fenêtre : recréation, panne, ou hors de toute fenêtre.
classify() { # fichier colonne_temps colonne_code
  awk -v tc="$2" -v cc="$3" '
    FNR == NR { n++; w[n] = $1; a[n] = $2 - 1; b[n] = $3; next }
    $cc ~ /^(5|000)/ { k = "hors-fenetre"; for (i = 1; i <= n; i++) if ($tc >= a[i] && $tc <= b[i]) { k = w[i]; break } print k }
  ' "$M/windows.txt" "$1"
}
{ classify "$M/actions.txt" 2 3; classify "$M/probe-board.txt" 1 2; classify "$M/probe-notif.txt" 1 2; } | sort | uniq -c > "$M/errors-by-window.txt"
log "erreurs (5xx ou sans réponse) par fenêtre : $(tr -s ' \n' ' ' < "$M/errors-by-window.txt")"
expect "erreurs hors recréations et panne" "$(awk '$2 == "hors-fenetre" {n += $1} END{print n + 0}' "$M/errors-by-window.txt")" 0
cut_board="$(cat "$M/actions.txt" "$M/probe-board.txt" | awk -v w="$(awk '$1 == "recreate-board" {print $2, $3}' "$M/windows.txt")" '
  BEGIN { split(w, x, " ") }
  { t = (NF == 3) ? $2 : $1; c = (NF == 3) ? $3 : $2 }
  t >= x[1] - 1 && t <= x[2] && c !~ /^2/ { if (!min || t < min) min = t; if (t > max) max = t }
  END { printf "%.1f", min ? max - min : 0 }')"
at_most "coupure de board vue par le client (s)" "$cut_board" 30
awk 'FNR == NR { n++; a[n] = $2 - 5; b[n] = $3 + 5; next }
  { for (i = 1; i <= n; i++) if ($2 >= a[i] && $2 <= b[i]) next; print $3 }' "$M/windows.txt" "$M/delays.txt" | sort -n > "$M/delays-sorted.txt"
read -r nd p50 p95 max <<< "$(awk '{v[NR] = $1} END {if (NR) print NR, v[int((NR + 1) * 0.5)], v[int(NR * 0.95)], v[NR]; else print 0, 0, 0, 0}' "$M/delays-sorted.txt")"
log "délai action → notification : n=$nd p50=$p50 ms p95=$p95 ms max=$max ms"
[ "$nd" -gt 0 ] && at_most "délai action → notification p95 (ms)" "$p95" 2000 || ko "aucun délai mesuré"

dc run --rm --no-deps -T notification --notification.push-drain=send --notification.push-drain.timeout=PT30S > "$OUT/logs/drain-send.log" 2>&1
expect "push-drain=send (file vide), code" "$?" 0
expect "lignes PENDING à la fin" "$(pending)" 0
dc logs --no-color web notification > "$PRIVE/nw.log" 2>&1 || ko "journaux illisibles"
expect "secrets, clés et points d'accès dans les journaux de notification et web" "$(grep -cFf "$PRIVE/secrets" "$PRIVE/nw.log")" 0
expect "secrets, clés et points d'accès dans la sortie des scripts" "$(cat "$OUT"/logs/[0-9]*.log "$OUT"/logs/P*.log | grep -cFf "$PRIVE/secrets")" 0
expect "jetons et en-têtes VAPID" "$(grep -cE 'eyJ[A-Za-z0-9_-]{10,}\.eyJ|vapid t=' "$PRIVE/nw.log")" 0
exit 0
