#!/bin/bash
# Répétition RB0-RB9 de la bascule T2 d'import-service (SC-IMPORT-023, 024, 066) sur PILE JETABLE, jamais
# « taskora ». Joue les VRAIS go-import-t2 et check-import-t2 depuis une copie du dépôt.
# Plan : docs/ops/plan-deploiement-import-T2.md. CI : .github/workflows/rehearsal-import-t2.yml
#
# Etat de départ : code du commit joué partout, identity, board, attachment T1-T4 et import T1 basculés,
# import T2 sur Symfony. Les marques des tranches précédentes sont posées par la répétition.
# Trello : SIMULÉ, réseau interne (aucune route vers Internet) sur une plage que le service juge publique.
# Variables facultatives : OUT, REH_PROJECT (préfixe taskora-import-t2-rehearsal), REH_*_PORT, KEEP=1.
# REH_GATEWAY=1 : la même bascule derrière la gateway (rehearsal-import-t2-gateway.sh, qui remplace RB1 à
# RB8), avec REH_PROD_COMMIT (code et images de production) et REH_OPS_COMMIT (scripts lancés par
# l'utilisateur).
# Code de sortie : 0 tous les critères tenus, 1 sinon.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
# shellcheck disable=SC2015 # « test && ok || ko » : ok et ko réussissent toujours
set -u -o pipefail

P="${REH_PROJECT:-taskora-import-t2-rehearsal}"
W_PORT="${REH_WEB_PORT:-19800}"
A_PORT="${REH_API_PORT:-19801}"
D_PORT="${REH_DB_PORT:-19809}"

refuse() { echo "REFUS : $*" >&2; exit 1; }
# ------------------------------------------------------------------ gardes, avant toute commande Docker
case "$P" in
  taskora-import-t2-rehearsal | taskora-import-t2-rehearsal-*) ;;
  *) refuse "projet « $P » : seul un projet taskora-import-t2-rehearsal est admis (jamais « taskora »)" ;;
esac
for port in "$W_PORT" "$A_PORT" "$D_PORT"; do
  case "$port" in
    '' | *[!0-9]*) refuse "port non numérique" ;;
    8080 | 8081 | 8088 | 3307) refuse "port $port réservé à la pile d'exploitation" ;;
  esac
done
for tool in docker git jq curl openssl perl awk; do
  command -v "$tool" > /dev/null || refuse "outil absent : $tool"
done

REPO="$(cd "$(dirname "$0")/../../.." && pwd)"
OUT="${OUT:-$(mktemp -d "${TMPDIR:-/tmp}/rehearsal-import-t2.XXXXXX")}"
mkdir -p "$OUT/logs" "$OUT/home" "$OUT/shims" "$OUT/prod" "$OUT/tls" "$OUT/exports"
chmod 700 "$OUT/home"
# shellcheck source=memoire-import-t2.sh
. "$REPO/docs/ops/scripts/memoire-import-t2.sh" || refuse "memoire-import-t2.sh"
PRIVE="$(mktemp -d "${TMPDIR:-/tmp}/reh-i2-prive.XXXXXX")" # jetons et secrets : jamais publié
: > "$OUT/journal.txt"
: > "$OUT/resultats.txt"
FAILS=0
STARTED=0
RB=RB0
RB_FAILS=0
GO_PID=""
BOUCLE_PID=""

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
export COMPOSE_PROJECT_NAME="$P" COMPOSE_FILE="$OUT/prod/docker-compose.yml"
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
  [ -z "$GO_PID" ] || kill -TERM -- "-$GO_PID" 2> /dev/null
  [ -z "$BOUCLE_PID" ] || kill "$BOUCLE_PID" 2> /dev/null
  for p in ${RELEVE_PIDS[@]+"${RELEVE_PIDS[@]}"}; do kill "$p" 2> /dev/null; done
  fin_etape
  if [ "$STARTED" = 1 ]; then
    if [ "$GW" = 1 ]; then
      docker unpause "$(cid attachment)" "$(cid board)" > /dev/null 2>&1
      docker rm -f "$P-bouchon" > /dev/null 2>&1
    fi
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
  rm -rf "$PRIVE"
  echo "===== RESULTATS" | tee -a "$OUT/journal.txt"
  tee -a "$OUT/journal.txt" < "$OUT/resultats.txt"
  echo "échecs : $FAILS ; journaux : $OUT" | tee -a "$OUT/journal.txt"
  [ "$status" -ne 0 ] || [ "$FAILS" = 0 ] || status=1
  exit "$status"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

# ------------------------------------------------------------------ RB0 : pile
log "=== pile neuve $P"
[ "$(nombre . docker ps -aq --filter "label=com.docker.compose.project=$P")" = 0 ] || die "des conteneurs du projet $P existent déjà (ou docker illisible)"
GW="${REH_GATEWAY:-0}"
# HEAD_SHA : le code du checkout de production et de ses images ; OPS_SHA : les scripts.
HEAD_SHA="$(git -C "$REPO" rev-parse --verify "${REH_PROD_COMMIT:-HEAD}^{commit}")" || die "commit joué illisible"
OPS_SHA="$(git -C "$REPO" rev-parse --verify "${REH_OPS_COMMIT:-HEAD}^{commit}")" || die "commit des scripts illisible"
git clone -q "$REPO" "$OUT/prod" && git -C "$OUT/prod" checkout -q --detach "$HEAD_SHA" || die "checkout"
git clone -q "$REPO" "$OUT/outils" && git -C "$OUT/outils" checkout -q --detach "$OPS_SHA" || die "copie du dépôt"
[ "$GW" = 1 ] || rm -f "$OUT"/outils/docs/reviews/*repetition-import-t2*.md
OPS="$OUT/outils/docs/ops/scripts"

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
if [ -n "${REH_MEMOIRE:-}" ] && [ "${1:-}" = info ]; then
  echo "$REH_MEMOIRE"
  exit 0
fi
# Une image sans étiquette (web ou api construits hors du déploiement commun).
if [ -n "${REH_SANS:-}" ] && [ "${1:-}" = image ] && [ "${2:-}" = inspect ] && [ "${3:-}" = "$REH_SANS" ]; then
  echo ""
  exit 0
fi
# Les images construites ici n'ont pas l'étiquette de révision du déploiement commun.
if [ -n "${REH_REVISION:-}" ] && [ "${1:-}" = image ] && [ "${2:-}" = inspect ]; then
  case "$*" in *image.revision*) echo "$REH_REVISION"; exit 0 ;; esac
fi
if [ -n "${REH_LOGS:-}" ] && [ "${1:-}" = logs ]; then
  case "${!#}" in
    *-"$REH_LOGS_DE"-1)
      echo "panne simulée de docker logs" >&2
      exit 1
      ;;
  esac
fi
if [ -n "${REH_AJOUT:-}" ] && [ "${1:-}" = logs ]; then
  case "${!#}" in
    *-"$REH_AJOUT_DE"-1)
      "$REEL" "$@"
      rc=$?
      printf '%s\n' "$REH_AJOUT"
      # Une ligne de plus une fois le fichier REH_SUITE_SI créé : un import qui finit pendant le contrôle.
      [ -z "${REH_SUITE:-}" ] || [ ! -f "${REH_SUITE_SI:-/inexistant}" ] || printf '%s\n' "$REH_SUITE"
      exit "$rc"
      ;;
  esac
fi
if [ -n "${REH_LENT:-}" ] && [[ "$*" == *"$REH_LENT"* ]]; then
  # Comme le vrai docker compose (Go), SIGINT, SIGTERM et SIGHUP sont réarmés même hérités ignorés : la
  # commande ne survit à un second Ctrl-C que si elle est hors du groupe du terminal.
  perl -e '$SIG{INT} = $SIG{TERM} = $SIG{HUP} = "DEFAULT"; open(F, ">", $ENV{REH_MARQUE}) or die; close F; sleep 8' || exit 130
fi
exec "$REEL" "$@"
EOF
chmod +x "$OUT/shims/"*

secrets() { # NOM... : valeurs jetables, distinctes, jamais affichées
  local n
  for n in "$@"; do
    export "$n=$(openssl rand -hex 32)"
    [ -z "${GITHUB_ACTIONS:-}" ] || echo "::add-mask::${!n}"
    printf '%s\n' "${!n}" >> "$PRIVE/secrets"
  done
}
secrets APP_SECRET JWT_PASSPHRASE INTERNAL_API_SECRET INTERNAL_SECRET_IDENTITY_TO_BOARD INTERNAL_SECRET_BOARD_TO_SYMFONY \
  DB_PASSWORD DB_ROOT_PASSWORD IDENTITY_DB_PASSWORD BOARD_DB_PASSWORD NOTIFICATION_DB_PASSWORD ATTACHMENT_DB_PASSWORD \
  IMPORT_DB_PASSWORD INTERNAL_SECRET_BOARD_TO_ATTACHMENT INTERNAL_SECRET_BOARD_TO_NOTIFICATION \
  INTERNAL_SECRET_IMPORT_TO_BOARD INTERNAL_SECRET_IMPORT_TO_ATTACHMENT
export WEB_PORT="$W_PORT" API_PORT="$A_PORT" DB_PORT="$D_PORT" WEB_BIND=127.0.0.1 API_BIND=127.0.0.1 DB_BIND=127.0.0.1
export BOARD_GRANT_COMMENT_FILES=on BOARD_GRANT_TRELLO_IMPORT=on ATTACHMENT_GRANT_TRELLO_FILES=on
export STORAGE_INTERNAL_URL=http://web:8088 ATTACHMENT_CI_STORAGE_DRIVER=local IMPORT_ROUTING_MARKER=on
export TASKORA_PROJECT="$P" TASKORA_CHECKOUT="$OUT/prod" TASKORA_URL="http://127.0.0.1:$W_PORT" PRECONTROLE_MIN_H=0
export IMPORT_ATTENTE_S=2
BASE="$TASKORA_URL"
PROFILS=(--profile identity --profile board --profile notification --profile attachment --profile import)
if [ "${GW:-0}" = 1 ]; then
  PROFILS+=(--profile gateway)
  export NOTIFICATION_INTERNAL_URL=http://web:8088
fi
GOENV=(env HOME="$OUT/home" DOCKER_CONFIG="${DOCKER_CONFIG:-$HOME/.docker}" PATH="$OUT/shims:$PATH" REH_REVISION="$HEAD_SHA" TRELLO_REDIRECTION=verifiee)
D_IMPORT_DIR="$OUT/home/taskora-backups/bascule-import"
D_ATTACH_DIR="$OUT/home/taskora-backups/bascule-attachment"
mkdir -p "$D_IMPORT_DIR" "$D_ATTACH_DIR" "$OUT/home/taskora-backups/bascule-board-2026-12"
chmod 700 "$OUT/home/taskora-backups"/*

gs() { # script [VAR=val...] : joue un script de go ; sortie dans $G et $OUT/logs ; code dans $RC
  local script=$1
  shift
  N=$((${N:-0} + 1))
  G="$OUT/logs/$(printf '%02d' "$N")-${script%.sh}.log"
  "${GOENV[@]}" "$@" bash "$OPS/$script" ${ARGS[@]+"${ARGS[@]}"} > "$G" 2>&1
  RC=$?
  ARGS=()
  echo "----- $script (code $RC) : $(basename "$G")" >> "$OUT/journal.txt"
  sed 's/^/    | /' "$G"
}
ARGS=()
dit() { grep -qF -- "$2" "$G" && ok "$1" || ko "$1 : « $2 » absent de $(basename "$G")"; }
porte_rouge() { # libellé motif [VAR=val...] : la bascule en DRY refuse, pour ce motif
  local quoi=$1 motif=$2
  shift 2
  gs go-import-t2.sh DRY=1 "$@"
  expect "$quoi, code" "$RC" 1
  dit "$quoi, motif" "$motif"
}

password="reh-$(openssl rand -hex 16)"
jeton() { # register|login : pose l'en-tête de A
  local r
  r="$(curl -fsS -m 30 -H 'Content-Type: application/json' \
    --data "$(jq -nc --arg p "$password" '{name:"Alice", email:"alice-i1@exemple.test", password:$p}')" "$BASE/api/auth/$1")" || die "compte ($1)"
  (umask 077; echo "Authorization: Bearer $(jq -r .token <<< "$r")" > "$PRIVE/h-a")
}
# appel METHODE CHEMIN [options curl...] : CODE, SERVI (import | symfony, marqueur de recette) et corps dans $CORPS
CORPS="$PRIVE/corps"
appel() {
  local m=$1 u=$2
  shift 2
  CODE="$(curl -s -m 120 -D "$PRIVE/entetes" -o "$CORPS" -w '%{http_code}' -X "$m" -H @"$PRIVE/h-a" "$@" "$BASE$u")"
  SERVI="$(tr -d '\r' < "$PRIVE/entetes" | sed -nE 's/^[Xx]-[Tt]askora-[Bb]ackend: //p' | tail -1)"
  [ -n "$SERVI" ] || SERVI=symfony
}
lancer() { # nom script [VAR=val...] : joue un script de go dans son propre groupe de processus, en arrière-plan
  G="$OUT/logs/$1.log"
  local script=$2
  shift 2
  rm -f "$OUT/marque"
  # INT est ignoré dans un travail d'arrière-plan : rétabli avant exec pour simuler Ctrl-C.
  "${GOENV[@]}" REH_MARQUE="$OUT/marque" "$@" perl -e 'use POSIX qw(setsid); setsid(); $SIG{INT} = $SIG{HUP} = "DEFAULT"; exec @ARGV or die' bash "$OPS/$script" > "$G" 2>&1 &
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
fin_lancement() {
  wait "$GO_PID"
  RC=$?
  GO_PID=""
  echo "----- $(basename "$G") (code $RC)" >> "$OUT/journal.txt"
  sed 's/^/    | /' "$G"
}
retour_en_cours() { # second Ctrl-C puis fermeture du terminal, pendant la commande de retour (ralentie)
  attendre "la commande de retour" test -f "$OUT/marque"
  kill -INT -- "-$GO_PID"
  sleep 1
  kill -HUP -- "-$GO_PID" 2> /dev/null
}

TK="$(openssl rand -hex 16)"
TT="$(openssl rand -hex 32)"
CREDS="$PRIVE/creds.json"
(umask 077; jq -nc --arg k "$TK" --arg t "$TT" '{key:$k,token:$t}' > "$CREDS")
printf '%s\n%s\n' "$TK" "$TT" >> "$PRIVE/secrets"

# export_de NOM CARTES FICHIERS GENRE OCTETS : GENRE (petit | lent | gros) choisit la réponse du simulateur.
export_de() {
  jq -nc --arg n "$1" --argjson c "$2" --argjson f "$3" --arg g "$4" --argjson b "$5" '
    def h(x): ("00000000" + (x | tostring))[-8:];
    def carte(i): "65bcaf4c7d00c961" + h(i);
    def piece(i): "67c2daa0165be319" + h(i);
    def url(i): "https://trello.com/1/cards/\(carte(i % $c))/attachments/\(piece(i))/download/\($g)-\(i).bin";
    {name: $n, lists: [{id: "l1", name: "Liste"}],
     cards: [range($c) as $k | {id: carte($k), idList: "l1", idShort: ($k + 1), name: "Carte \($k)",
       desc: ("Voir " + url($k)),
       attachments: [range($f) as $i | select($i % $c == $k) | {id: piece($i), name: "f\($i).bin", fileName: "f\($i).bin",
         bytes: $b, isUpload: true, date: "2025-02-02T09:00:00.000Z", url: url($i)}]}]}' > "$OUT/exports/$1.json"
}
# importe NOM : pose B (tableau créé par import-service, T1 basculée)
importe() {
  appel POST /api/import/trello -F "file=@$OUT/exports/$1.json;type=application/json"
  [ "$CODE" = 201 ] || die "import de $1 : $CODE"
  B="$(jq -r .boardId "$CORPS")"
}
passe() { appel POST "/api/boards/$1/trello-files/transfer" -H 'Content-Type: application/json' --data-binary @"$CREDS"; }
# boucle TABLEAU : des passes jusqu'à pending 0, comme le front (60 au plus)
boucle() {
  local _
  for _ in $(seq 1 60); do
    passe "$1"
    [ "$CODE" = 200 ] || return 1
    [ "$(jq -r .pending "$CORPS")" != 0 ] || return 0
    [ "$(jq -r '.retryAfter // 0' "$CORPS")" = 0 ] || sleep 1
  done
  return 1
}
etat() { appel GET "/api/boards/$1/trello-files"; echo "$CODE $(jq -r '"\(.pending) \(.done) \(.failed) \(.total)"' "$CORPS")"; }
pj() { sql "SELECT COUNT(*) FROM taskora.attachment a JOIN taskora.card c ON c.id = a.card_id WHERE c.board_id = $1"; }
faits() { sql "SELECT COUNT(*) FROM taskora.trello_import_file WHERE board_id = $1 AND status = 'done'"; }
# image d'un tableau copié, sans identifiants : cartes, pièces jointes, couverture, description aux clés masquées
image() {
  sql "SELECT c.title, COALESCE(a.name,''), COALESCE(a.size,0), c.cover_attachment_id IS NOT NULL,
    REGEXP_REPLACE(c.description, '/uploads/[^[:space:]]+', '/uploads/X')
    FROM taskora.card c LEFT JOIN taskora.attachment a ON a.card_id = c.id WHERE c.board_id = $1 ORDER BY 1, 2"
}
routes() { # libellé service_des_4_routes_de_T2 (SC-IMPORT-066)
  local vu=""
  appel POST /api/import/trello; vu="$vu $CODE:$SERVI"
  appel POST /api/import/trello/check -H 'Content-Type: application/json' --data '{}'; vu="$vu $CODE:$SERVI"
  appel GET /api/boards/999999/trello-files; vu="$vu $CODE:$SERVI"
  appel DELETE /api/boards/999999/trello-files; vu="$vu $CODE:$SERVI"
  appel POST /api/boards/999999/trello-files/transfer -H 'Content-Type: application/json' --data-binary @"$CREDS"; vu="$vu $CODE:$SERVI"
  appel POST /api/boards/999999/trello-files/retry; vu="$vu $CODE:$SERVI"
  expect "$1 : 6 routes" "$vu" " 400:import 400:import 404:$2 404:$2 404:$2 404:$2"
}
vers() { dc exec -T web taskora-upstream set "IMPORT_T2_UPSTREAM=$1" > /dev/null || die "routage de T2 vers $1"; }

# ------------------------------------------------------------------ images, simulateur, pile
export COMPOSE_FILE="$OUT/prod/docker-compose.yml:$OUT/prod/docker-compose.attachment-ci.yml:$OUT/prod/docker-compose.attachment-local.yml:$OUT/prod/docker-compose.import-egress.yml"
dc build > "$OUT/logs/build.log" 2>&1 || { tail -40 "$OUT/logs/build.log"; die "construction des images"; }
STARTED=1
d="$OUT/tls"
openssl req -x509 -newkey rsa:2048 -nodes -keyout "$PRIVE/ca.key" -out "$d/ca.crt" -days 2 -subj /CN=reh-ca 2> /dev/null &&
  openssl req -newkey rsa:2048 -nodes -keyout "$d/srv.key" -out "$PRIVE/srv.csr" -subj /CN=trello.com 2> /dev/null &&
  printf 'subjectAltName=DNS:api.trello.com,DNS:trello.com\n' > "$PRIVE/san" &&
  openssl x509 -req -in "$PRIVE/srv.csr" -CA "$d/ca.crt" -CAkey "$PRIVE/ca.key" -set_serial 1 -out "$d/srv.crt" -days 2 -extfile "$PRIVE/san" 2> /dev/null ||
  die "certificats du simulateur"
head -c 2097152 /dev/urandom > "$d/lent.bin" && head -c 104857600 /dev/urandom > "$d/gros.bin" && echo fichier-simule > "$d/petit.bin" || die "fichiers du simulateur"
chmod 755 "$d" && chmod 644 "$d"/*
docker run --rm -u 0 --entrypoint keytool -v "$d:/w" "$P-import:latest" -importcert -noprompt -alias reh \
  -file /w/ca.crt -keystore /w/truststore.p12 -storetype PKCS12 -storepass changeit > "$OUT/logs/keytool.log" 2>&1 || die "magasin de confiance"
chmod 644 "$d/truststore.p12"
sed "s/__CLE__/$TK/" > "$d/sim.conf" << 'EOF'
events {}
http {
  access_log off;
  default_type application/octet-stream;
  map $http_authorization $connu {
    default 0;
    "~oauth_consumer_key=\"__CLE__\"" 1;
  }
  server {
    listen 443 ssl;
    server_name api.trello.com trello.com;
    ssl_certificate /reh/srv.crt;
    ssl_certificate_key /reh/srv.key;
    location ~ /download/petit- { if ($connu = 0) { return 401; } root /reh; try_files /petit.bin =404; }
    location ~ /download/gros- { if ($connu = 0) { return 401; } root /reh; try_files /gros.bin =404; }
    location ~ /download/lent- { if ($connu = 0) { return 401; } limit_rate 256k; root /reh; try_files /lent.bin =404; }
    # Répétition derrière la gateway : environ 42 s pour 2 Mio ; absent puis présent ; limite de débit.
    location ~ /download/treslent- { if ($connu = 0) { return 401; } limit_rate 48k; root /reh; try_files /lent.bin =404; }
    location ~ /download/retard- { if ($connu = 0) { return 401; } root /reh; try_files /retard.bin =404; }
    location ~ /download/quota- { add_header Retry-After 30 always; return 429; }
    location / { return 404; }
  }
}
EOF
cat > "$OUT/prod/docker-compose.reh-sim.yml" << EOF
services:
  api:
    extra_hosts: ["api.trello.com:11.214.8.10", "trello.com:11.214.8.10"]
  import:
    environment:
      JAVA_TOOL_OPTIONS: -XX:MaxRAMPercentage=37 -XX:+ExitOnOutOfMemoryError -Djavax.net.ssl.trustStore=/reh/truststore.p12 -Djavax.net.ssl.trustStoreType=PKCS12 -Djavax.net.ssl.trustStorePassword=changeit
    volumes:
      - $d/truststore.p12:/reh/truststore.p12:ro
  trello-sim:
    image: $P-web
    entrypoint: ["nginx", "-c", "/reh/sim.conf", "-g", "daemon off;"]
    healthcheck:
      disable: true
    volumes:
      - $d:/reh:ro
    networks:
      import-egress:
        ipv4_address: 11.214.8.10
        aliases: [api.trello.com, trello.com]
networks:
  import-egress:
    internal: true
    ipam:
      config:
        - subnet: 11.214.8.0/24
EOF
export COMPOSE_FILE="$COMPOSE_FILE:$OUT/prod/docker-compose.reh-sim.yml"
dc up -d --no-build database api converter web identity board notification attachment import trello-sim > "$OUT/logs/up.log" 2>&1 || { tail -30 "$OUT/logs/up.log"; die "up -d"; }
wait_healthy database api identity board notification attachment import
expect "réseau de sortie interne" "$(docker network inspect -f '{{.Internal}}' "${P}_import-egress")" true
# Droits SQL de T2 posés par db-init (ATTACHMENT_GRANT_TRELLO_FILES=on), aucun GRANT à la main.
expect "droits des fichiers Trello posés par db-init" "$(nombre 'fichiers Trello : on' dc logs --no-color db-init)" 1
docker network connect "${P}_import-egress" "$(cid api)" && docker cp "$d/ca.crt" "$(cid api):/tmp/reh-ca.crt" > /dev/null &&
  docker exec -u 0 "$(cid api)" sh -c 'cat /tmp/reh-ca.crt >> /etc/ssl/certs/ca-certificates.crt' || die "api vers le simulateur"
dc exec -T web taskora-upstream set IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 \
  BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board \
  NOTIFICATION_T1_UPSTREAM=notification:8080 ATTACHMENT_T1_UPSTREAM=attachment:8080 ATTACHMENT_T2_UPSTREAM=attachment:8080 \
  ATTACHMENT_T3_UPSTREAM=attachment:8080 ATTACHMENT_T4_UPSTREAM=attachment:8080 IMPORT_T1_UPSTREAM=import:8080 > /dev/null || die "amonts de départ"
end=$((SECONDS + 300))
until [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE/api/health")" = 200 ]; do
  [ "$SECONDS" -lt "$end" ] || die "web ne répond pas"
  sleep 1
done
jeton register
# Référence verify de board, exigée par check-t2.sh (porte « tranches précédentes ») : en production, elle
# vient de la bascule de board T5.
D_BOARD_DIR="$OUT/home/taskora-backups/bascule-board-2026-12"
"${GOENV[@]}" D="$D_BOARD_DIR" bash -c '. "$1/session.sh" && verify_baseline t5' sh "$OPS" > "$OUT/logs/board-baseline.log" 2>&1
grep -qx 'exit=0' "$OUT/logs/board-baseline.log" && [ -s "$D_BOARD_DIR/verify-t5/baseline.json" ] && ok "référence verify de board" || { tail -20 "$OUT/logs/board-baseline.log"; die "référence verify de board"; }

if [ "$GW" = 1 ]; then
  # shellcheck source=rehearsal-import-t2-gateway.sh
  . "$REPO/docs/ops/scripts/rehearsal-import-t2-gateway.sh"
  exit 0
fi

# ------------------------------------------------------------------ RB1 : portes
etape RB1 "portes de la bascule"
porte_rouge "Q-T2-3 non attestée" "Q-T2-3 non attestée" TRELLO_REDIRECTION=non
porte_rouge "sans marque d'attachment" "attachment T2 non conforme"
for n in 2 4; do echo reh > "$D_ATTACH_DIR/at$n-T0.txt"; echo reh > "$D_ATTACH_DIR/at$n-conforme.txt"; done
porte_rouge "sans conformité d'import T1" "import T1 non conforme"
echo reh > "$D_IMPORT_DIR/i1-T0.txt"
echo "CONFORME import-T1 T0=reh repetition" >> "$OUT/outils/docs/ops/conformite-tranches.md"
porte_rouge "sans compte rendu" "aucun compte rendu de répétition"
printf 'REPETITION_IMPORT_T2=REUSSIE\nREPETITION_IMPORT_T2_COMMIT=%s\n' "$HEAD_SHA" > "$OUT/outils/docs/reviews/2000-01-01-repetition-import-t2.md"
sql "REVOKE UPDATE (content) ON taskora.comment FROM 'attachment'@'%'" || die "retrait du droit"
porte_rouge "sans un droit d'attachment" "droit manquant pour attachment : comment.content:UPDATE"
sql "GRANT UPDATE (content) ON taskora.comment TO 'attachment'@'%'" || die "droit"
porte_rouge "droits non persistants" "ATTACHMENT_GRANT_TRELLO_FILES" ATTACHMENT_GRANT_TRELLO_FILES=off
porte_rouge "image d'un autre code" "ne porte pas le code" REH_REVISION="$(git -C "$REPO" hash-object -t tree /dev/null)"
gs go-import-t2.sh DRY=1
expect "toutes les portes, code" "$RC" 0
expect "amont T2 après DRY" "$(amont IMPORT_T2_UPSTREAM)" api:80
for s in web api; do dit "révision de $s prouvée" "$s : image au commit $HEAD_SHA"; done
img="$(docker inspect -f '{{.Image}}' "$(cid web)")" || die "image de web"
gs go-import-t2.sh DRY=1 REH_SANS="$img"
expect "web sans étiquette, code" "$RC" 0
dit "web sans étiquette, dit" "web : image sans étiquette de révision"
routes "avant la bascule" symfony

# ------------------------------------------------------------------ RB2 : bascule
etape RB2 "bascule par go-import-t2.sh, puis les 6 routes (SC-IMPORT-066)"
gs go-import-t2.sh
expect "bascule, code" "$RC" 0
dit "bascule confirmée" "T2 D'IMPORT BASCULEE"
RETOUR="$(sed -n 's/^Retour arrière : //p' "$G" | tail -1)"
dit "consigne d'après retour annoncée" "ne pas recharger le tableau"
[ -n "$RETOUR" ] || die "commande de retour absente"
routes "après la bascule" import
ARGS=(essai)
gs check-import-t2.sh
expect "contrôle avant tout essai, code" "$RC" 2

# ------------------------------------------------------------------ RB3 : essai
etape RB3 "essai : transfert, « Laisser sur Trello », contrôle"
export_de essai 3 5 petit 15
export_de abandon 2 4 petit 15
importe essai
boucle "$B" && ok "transfert terminé" || ko "transfert : $CODE"
expect "essai : servi par import-service" "$SERVI" import
expect "essai : en attente, copiés, en échec, total" "$(etat "$B")" "200 0 5 0 5"
expect "essai : pièces jointes" "$(pj "$B")" 5
importe abandon
appel DELETE "/api/boards/$B/trello-files"
expect "essai : « Laisser sur Trello »" "$CODE $SERVI $(jq -r .pending "$CORPS")" "200 import 0"
ARGS=(essai)
gs check-import-t2.sh
expect "contrôle après essai, code" "$RC" 0

# ------------------------------------------------------------------ RB4 : retour pendant une copie
etape RB4 "retour arrière pendant une copie (SC-IMPORT-024)"
export_de retour 5 10 lent 2097152
importe retour
R4="$B"
(boucle "$R4"; echo $? > "$OUT/rb4.code") &
BOUCLE_PID=$!
end=$((SECONDS + 120))
until [ "$(faits "$R4")" -ge 2 ]; do [ "$SECONDS" -lt "$end" ] || die "aucune copie"; sleep 0.5; done
expect "des fichiers restent au retour" "$([ "$(faits "$R4")" -lt 10 ] && echo oui || echo non)" oui
"${GOENV[@]}" bash -c "$RETOUR" > "$OUT/logs/retour.log" 2>&1 && ok "commande de retour jouée" || ko "commande de retour en échec"
wait "$BOUCLE_PID"
BOUCLE_PID=""
expect "la boucle du front aboutit" "$(cat "$OUT/rb4.code")" 0
expect "en attente, copiés, en échec, total" "$(etat "$R4")" "200 0 10 0 10"
n="$(pj "$R4")"
log "pièces jointes : $n pour 10 fichiers"
# Pièce par pièce : chacune sur sa carte, avec sa taille ; les lignes en trop sont des doublons.
vu="$(sql "SELECT CONCAT_WS('|', c.title, a.name, a.size) FROM taskora.attachment a JOIN taskora.card c ON c.id = a.card_id WHERE c.board_id = $R4")" || vu=""
attendues="$(for i in 0 1 2 3 4 5 6 7 8 9; do echo "Carte $((i % 5))|f$i.bin|2097152"; done)"
expect "aucune perte : chaque pièce sur sa carte, entière" \
  "$([ "$(sort -u <<< "$vu")" = "$(sort <<< "$attendues")" ] && echo oui || echo non)" oui
expect "un doublon au plus" "$([ "$n" -ge 10 ] && [ "$n" -le 11 ] && echo oui || echo non)" oui
routes "après le retour" symfony

# ------------------------------------------------------------------ RB5 : écritures croisées
etape RB5 "file commencée d'un côté, finie de l'autre (SC-IMPORT-023)"
export_de croise 4 8 lent 2097152
importe croise
T_REF="$B"
boucle "$T_REF" && expect "référence entièrement Symfony" "$SERVI" symfony || ko "référence : $CODE"
ref="$(image "$T_REF")"
expect "référence : lignes (cartes et pièces jointes)" "$(grep -c . <<< "$ref")" 8
recus() { sql "SELECT COUNT(*) FROM attachment.import_file_receipt"; }
for sens in api:80 import:8080; do
  autre=import:8080
  [ "$sens" = api:80 ] || autre=api:80
  importe croise
  C="$B"
  r0="$(recus)"
  vers "$sens"
  (boucle "$C"; echo $? > "$OUT/rb5.code") &
  BOUCLE_PID=$!
  end=$((SECONDS + 120))
  until [ "$(faits "$C")" -ge 2 ]; do [ "$SECONDS" -lt "$end" ] || die "aucune copie"; sleep 0.5; done
  vers "$autre"
  wait "$BOUCLE_PID"
  BOUCLE_PID=""
  expect "départ $sens : boucle" "$(cat "$OUT/rb5.code")" 0
  expect "départ $sens : état" "$(etat "$C")" "200 0 8 0 8"
  # Seul import-service laisse un reçu : entre 1 et 7 sur 8, les DEUX côtés ont copié.
  d=$(($(recus) - r0))
  log "départ $sens : $d fichiers sur 8 copiés par import-service"
  expect "départ $sens : les deux côtés ont copié" "$([ "$d" -ge 1 ] && [ "$d" -le 7 ] && echo oui || echo non)" oui
  vu="$(image "$C")"
  # « 0 écart non nommé » (SC-IMPORT-023) : lignes comptées, un fichier copié deux fois est un écart.
  expect "départ $sens : lignes, doublons compris" "$(grep -c . <<< "$vu")" "$(grep -c . <<< "$ref")"
  expect "départ $sens : cartes, pièces jointes, couvertures et liens comme Symfony" \
    "$([ "$(sort <<< "$vu")" = "$(sort <<< "$ref")" ] && echo oui || echo non)" oui
done

# ------------------------------------------------------------------ RB6 : interruptions
etape RB6 "bascule interrompue : deux Ctrl-C, puis terminal fermé seul : retour confirmé"
vers api:80
jeton login
lancer double-interruption go-import-t2.sh REH_LENT="set IMPORT_T2_UPSTREAM=api:80"
commutee() { [ "$(amont IMPORT_T2_UPSTREAM)" = import:8080 ]; }
attendre "la commutation" commutee
kill -INT -- "-$GO_PID"
retour_en_cours
fin_lancement
expect "code" "$RC" 130
dit "retour confirmé" "T2 d'import de nouveau servie par Symfony."
expect "amont T2" "$(amont IMPORT_T2_UPSTREAM)" api:80
lancer terminal-ferme go-import-t2.sh
attendre "la commutation" commutee
kill -HUP -- "-$GO_PID"
fin_lancement
expect "terminal fermé, code" "$RC" 130
dit "terminal fermé : retour confirmé" "T2 d'import de nouveau servie par Symfony."
expect "terminal fermé : amont T2" "$(amont IMPORT_T2_UPSTREAM)" api:80

# ------------------------------------------------------------------ RB7 : porte rouge, puis seconde bascule
etape RB7 "erreur au journal d'attachment : refus avant, retour automatique après ; puis seconde bascule"
gs go-import-t2.sh REH_AJOUT=" ERROR simulee" REH_AJOUT_DE=attachment
expect "porte d'état rouge, code" "$RC" 1
expect "amont T2" "$(amont IMPORT_T2_UPSTREAM)" api:80
# L'erreur n'apparaît qu'une fois T0 écrit, juste avant la commutation : le contrôle à chaud est rouge.
rm -f "$D_IMPORT_DIR/i2-T0.txt"
gs go-import-t2.sh REH_AJOUT=" INFO neutre" REH_AJOUT_DE=attachment REH_SUITE=" ERROR simulee" REH_SUITE_SI="$D_IMPORT_DIR/i2-T0.txt"
expect "contrôle rouge après la commutation, code" "$RC" 1
dit "contrôle rouge" "ROUGE : erreurs dans le journal de attachment"
dit "retour automatique" "== RETOUR ARRIERE"
dit "retour automatique confirmé" "T2 d'import de nouveau servie par Symfony."
dit "retour automatique : consigne" "ne pas recharger le tableau"
expect "retour automatique : amont T2" "$(amont IMPORT_T2_UPSTREAM)" api:80
gs go-import-t2.sh
expect "seconde bascule, code" "$RC" 0

# ------------------------------------------------------------------ RB8 : mesures
etape RB8 "mémoire : 4 transferts de 100 Mio pendant un import de 20 Mio ; 1 200 fichiers laissés sur Trello"
export_de gros 1 2 gros 104857600
export_de mille 3 1200 petit 15
jq -nc '{name:"gros-export", lists:[{id:"l1",name:"Liste"}], cards:[range(3900) as $i | {id:"c\($i)", idList:"l1", idShort:($i+1), name:"Carte \($i)", desc:("abcde" * 1000)}]}' > "$OUT/exports/vingt.json" || die "export de 20 Mio"
# Mémoire (IT2-4, memoire-import-t2.sh) : relevée depuis l'hôte, rien n'est ajouté aux conteneurs.
cgroupe() { echo "/sys/fs/cgroup/system.slice/docker-$(docker inspect -f '{{.Id}}' "$(cid "$1")").scope"; }
RELEVE_PIDS=()
for svc in import attachment; do
  releve_memoire "$OUT/logs/$svc-memoire.txt" "$(cgroupe "$svc")" &
  RELEVE_PIDS+=($!)
done
G4=()
for _ in 1 2 3 4; do importe gros; G4+=("$B"); done
PIDS=()
for b in "${G4[@]}"; do
  (CORPS="$PRIVE/corps-$b"; boucle "$b"; echo $? > "$OUT/gros-$b.code") &
  PIDS+=($!)
done
importe vingt
ok "import de 20 Mio pendant les transferts"
wait "${PIDS[@]}"
for b in "${G4[@]}"; do
  expect "transfert $b" "$(cat "$OUT/gros-$b.code") $(etat "$b")" "0 200 0 2 0 2"
done
importe mille
t0="$(now)"
appel DELETE "/api/boards/$B/trello-files"
log "« Laisser sur Trello » sur 1 200 fichiers : $(elapsed "$t0") s, réponse $CODE"
expect "1 200 fichiers laissés en un appel" "$CODE $SERVI $(jq -r .pending "$CORPS")" "200 import 0"
expect "liens écrits, une fois chacun" "$(sql "SELECT SUM((CHAR_LENGTH(description) - CHAR_LENGTH(REPLACE(description, '- [f', ''))) DIV 4) FROM taskora.card WHERE board_id = $B")" 1200
kill "${RELEVE_PIDS[@]}" 2> /dev/null
wait "${RELEVE_PIDS[@]}" 2> /dev/null
RELEVE_PIDS=()
for s in import:1229 attachment:921; do
  svc=${s%:*}
  cg="$(cgroupe "$svc")"
  e="$(docker inspect -f '{{.RestartCount}} {{.State.OOMKilled}} {{.State.ExitCode}} {{.State.Running}}' "$(cid "$svc")")" || e=""
  if m="$(juger_memoire "$svc" "${s#*:}" "$OUT/logs/$svc-memoire.txt" "$cg" "$e")"; then ok "$m"; else ko "$m"; fi
  log "information, $svc : memory.events $(tr '\n' ' ' < "$cg/memory.events" 2> /dev/null || echo illisible)"
done

# ------------------------------------------------------------------ journaux (RB9 : nettoyage, dans cleanup)
etape JOURNAUX "aucun secret, jeton ni nom de fichier"
dc logs --no-color web api board identity notification attachment import > "$PRIVE/services.log" 2>&1 || ko "journaux illisibles"
expect "secrets, clé et jeton Trello" "$(grep -cFf "$PRIVE/secrets" "$PRIVE/services.log")" 0
expect "jetons" "$(grep -cE 'eyJ[A-Za-z0-9_-]{10,}\.eyJ' "$PRIVE/services.log")" 0
expect "noms de fichiers chez import et attachment" "$(grep -E '^(import|attachment)-1 ' "$PRIVE/services.log" | grep -cE '(petit|lent|gros)-[0-9]+\.bin')" 0
exit 0
