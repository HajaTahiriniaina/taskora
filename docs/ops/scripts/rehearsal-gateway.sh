#!/bin/bash
# Répétition RB0-RB9 de la bascule de la gateway (cadrage §8, workorder G1 §8.2) sur PILE JETABLE, jamais
# « taskora ». Joue les VRAIS scripts (go-gateway, check-gateway, retour-gateway) depuis une copie du dépôt.
# Plan : docs/ops/plan-deploiement-gateway.md. CI : .github/workflows/rehearsal-gateway.yml
# Couvre SC-GW-010 (retour sans effet), SC-GW-027 (arrêt propre), « service recréé » de SC-GW-021, les cas de
# §8.2 (gateway arrêtée, web redémarré, commutations pendant un envoi de 100 Mio et d'une tranche, fichier
# d'amonts illisible au démarrage, E9) et la gateway figée.
#
# Etat de départ : images du commit joué, toutes les tranches sur leurs services (IMPORT_T2 sur api:80).
# Variables facultatives : OUT, REH_PROJECT (préfixe taskora-gw-rehearsal obligatoire), REH_WEB_PORT,
# REH_API_PORT, REH_DB_PORT, KEEP=1. Secrets générés ici, jamais affichés ; aucun .env existant lu. Sous
# Linux, sysctl, date et df (syntaxe macOS des scripts de go) sont remplacés par des doublures.
# Code de sortie : 0 tous les critères tenus, 1 sinon.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
# shellcheck disable=SC2015 # « test && ok || ko » : ok et ko réussissent toujours
set -u -o pipefail

P="${REH_PROJECT:-taskora-gw-rehearsal}"
W_PORT="${REH_WEB_PORT:-19790}"
A_PORT="${REH_API_PORT:-19791}"
D_PORT="${REH_DB_PORT:-19708}"

refuse() { echo "REFUS : $*" >&2; exit 1; }
# ------------------------------------------------------------------ gardes, avant toute commande Docker
case "$P" in
  taskora-gw-rehearsal | taskora-gw-rehearsal-*) ;;
  *) refuse "projet « $P » : seul un projet taskora-gw-rehearsal est admis (jamais « taskora »)" ;;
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
OUT="${OUT:-$(mktemp -d "${TMPDIR:-/tmp}/rehearsal-gateway.XXXXXX")}"
mkdir -p "$OUT/logs" "$OUT/home" "$OUT/shims" "$OUT/prod"
chmod 700 "$OUT/home"
PRIVE="$(mktemp -d "${TMPDIR:-/tmp}/reh-gw-prive.XXXXXX")" # jetons et secrets : jamais publié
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
au_plus() { if awk -v a="$2" -v b="$3" 'BEGIN{exit !(a <= b)}'; then ok "$1 : $2 s (au plus $3)"; else ko "$1 : $2 s, au plus $3 attendu"; fi; }
fin_etape() { echo "$RB $([ "$RB_FAILS" = 0 ] && echo REUSSIE || echo "ECHEC ($RB_FAILS)")" >> "$OUT/resultats.txt"; }
etape() { fin_etape; RB=$1; RB_FAILS=0; shift; log "=== $*"; }
now() { perl -MTime::HiRes=time -e 'printf "%.3f", time'; }
elapsed() { awk -v a="$1" -v b="$(now)" 'BEGIN{printf "%.2f", b - a}'; }
utc() { date -u +%Y-%m-%dT%H:%M:%SZ; }

# ------------------------------------------------------------------ pile
export COMPOSE_PROJECT_NAME="$P" COMPOSE_FILE="$OUT/prod/docker-compose.yml:$OUT/prod/docker-compose.attachment-local.yml"
unset COMPOSE_PROFILES
PROFILS=(--profile identity --profile board --profile attachment --profile notification --profile import --profile gateway)
dc() { (cd "$OUT/prod" && docker compose "${PROFILS[@]}" "$@"); }
sql() { dc exec -T database sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -uroot -N -B -e "$1"' sh "$1" < /dev/null; }
cid() { echo "$P-$1-1"; }
health() { docker inspect -f '{{.State.Health.Status}}' "$(cid "$1")" 2> /dev/null; }
wait_healthy() {
  local end=$((SECONDS + 600)) svc
  for svc in "$@"; do
    until [ "$(health "$svc")" = healthy ]; do
      [ "$SECONDS" -lt "$end" ] || die "$svc pas « healthy » après 10 min"
      sleep 1
    done
  done
}
show() { dc exec -T web taskora-upstream show < /dev/null; }
amont() { local a; a="$(show)" || { echo illisible; return; }; printf '%s\n' "$a" | sed -n "s/^$1=//p"; }
commuter() { dc exec -T web taskora-upstream set "$@" < /dev/null > /dev/null 2>&1; }
nombre() {
  local motif=$1 l
  shift
  l="$("$@" 2>&1)" || { echo illisible; return; }
  grep -c -- "$motif" <<< "$l"
}
gwlog() { docker logs "$(cid gateway)" 2>&1; }
garder_gwlog() { gwlog >> "$PRIVE/gateway.log" 2> /dev/null || true; }

cleanup() {
  status=$?
  trap - EXIT INT TERM
  [ -z "$GO_PID" ] || kill -TERM -- "-$GO_PID" 2> /dev/null
  # shellcheck disable=SC2046 # liste de numéros de processus à découper
  kill $(jobs -p) 2> /dev/null
  fin_etape
  if [ "$STARTED" = 1 ]; then
    for s in gateway attachment board; do docker unpause "$(cid "$s")" > /dev/null 2>&1; done
    docker rm -f "$P-bouchon" > /dev/null 2>&1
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

# ------------------------------------------------------------------ RB0 : pile avant la gateway
log "=== pile neuve $P (ports $W_PORT, $A_PORT, $D_PORT)"
[ "$(nombre . docker ps -aq --filter "label=com.docker.compose.project=$P")" = 0 ] || die "des conteneurs du projet $P existent déjà (ou docker illisible)"
git clone -q "$REPO" "$OUT/prod" || die "copie du dépôt"
git -C "$OUT/prod" checkout -q --detach "$(git -C "$REPO" rev-parse HEAD)" || die "copie du dépôt : commit"
rm -f "$OUT"/prod/docs/reviews/*repetition-gateway*.md
OPS="$OUT/prod/docs/ops/scripts"
log "scripts joués : commit $(git -C "$OUT/prod" rev-parse --short HEAD)"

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
    *-"$REH_LOGS"-1)
      echo "panne simulée de docker logs" >&2
      exit 1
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

SECRETS=(APP_SECRET JWT_PASSPHRASE INTERNAL_API_SECRET INTERNAL_SECRET_IDENTITY_TO_BOARD INTERNAL_SECRET_BOARD_TO_SYMFONY INTERNAL_SECRET_BOARD_TO_ATTACHMENT INTERNAL_SECRET_BOARD_TO_NOTIFICATION INTERNAL_SECRET_IMPORT_TO_BOARD INTERNAL_SECRET_IMPORT_TO_ATTACHMENT DB_PASSWORD DB_ROOT_PASSWORD IDENTITY_DB_PASSWORD BOARD_DB_PASSWORD ATTACHMENT_DB_PASSWORD NOTIFICATION_DB_PASSWORD IMPORT_DB_PASSWORD)
for n in "${SECRETS[@]}"; do
  export "$n=$(openssl rand -hex 32)"
  [ -z "${GITHUB_ACTIONS:-}" ] || echo "::add-mask::${!n}"
  printf '%s\n' "${!n}" >> "$PRIVE/secrets"
done
# Paire VAPID jetable (aucun envoi : seul l'abonnement d'un appareil est joué).
b64u() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
openssl ecparam -name prime256v1 -genkey -noout -out "$PRIVE/k.pem" || die "génération de clé"
PUB="$(openssl ec -in "$PRIVE/k.pem" -pubout -outform DER 2> /dev/null | tail -c 65 | b64u)"
PRIV="$(openssl ec -in "$PRIVE/k.pem" -outform DER 2> /dev/null | dd bs=1 skip=7 count=32 2> /dev/null | b64u)"
[ "${#PUB}" = 87 ] && [ "${#PRIV}" = 43 ] || die "clé générée de taille inattendue"
[ -z "${GITHUB_ACTIONS:-}" ] || echo "::add-mask::$PRIV"
export NOTIFICATION_VAPID_PUBLIC_KEY="$PUB" NOTIFICATION_VAPID_PRIVATE_KEY="$PRIV" NOTIFICATION_VAPID_SUBJECT=mailto:repetition@exemple.test

export WEB_PORT="$W_PORT" API_PORT="$A_PORT" DB_PORT="$D_PORT" WEB_BIND=127.0.0.1 API_BIND=127.0.0.1 DB_BIND=127.0.0.1
export BOARD_GRANT_COMMENT_FILES=on BOARD_GRANT_TRELLO_IMPORT=on
export NOTIFICATION_INTERNAL_URL=http://web:8088 STORAGE_INTERNAL_URL=http://web:8088
export TASKORA_PROJECT="$P" TASKORA_CHECKOUT="$OUT/prod" TASKORA_URL="http://127.0.0.1:$W_PORT" PRECONTROLE_MIN_H=0
BASE="$TASKORA_URL"
DCONF="${DOCKER_CONFIG:-$HOME/.docker}"
GOENV=(env HOME="$OUT/home" DOCKER_CONFIG="$DCONF" PATH="$OUT/shims:$PATH")
DGW="$OUT/home/taskora-backups/bascule-gateway"
# Le « .env racine » de la pile jetable, que l'utilisateur remplit en production : écrit ici, jamais lu.
env_profils() { (umask 077; printf 'COMPOSE_PROFILES=%s\n' "$1" > "$OUT/prod/.env"); }
TOUS=identity,board,notification,attachment,import,gateway

t0="$(now)"
dc build > "$OUT/logs/build.log" 2>&1 || { tail -40 "$OUT/logs/build.log"; die "construction des images"; }
ok "images construites en $(elapsed "$t0") s"
STARTED=1
dc up -d --no-build --wait --wait-timeout 900 database api converter web identity board notification attachment import > "$OUT/logs/up.log" 2>&1 || { tail -30 "$OUT/logs/up.log"; die "up -d"; }
TRANCHES=(IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080
  BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board
  NOTIFICATION_T1_UPSTREAM=notification:8080 NOTIFICATION_T2_UPSTREAM=notification:8080
  NOTIFICATION_T3_UPSTREAM=notification:8080 ATTACHMENT_T1_UPSTREAM=attachment:8080
  ATTACHMENT_T2_UPSTREAM=attachment:8080 ATTACHMENT_T3_UPSTREAM=attachment:8080
  ATTACHMENT_T4_UPSTREAM=attachment:8080 IMPORT_T1_UPSTREAM=import:8080)
commuter "${TRANCHES[@]}" || die "amonts de départ"
end=$((SECONDS + 300))
until [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE/api/health")" = 200 ]; do
  [ "$SECONDS" -lt "$end" ] || die "web ne répond pas"
  sleep 1
done
sql 'ALTER TABLE identity.user_account AUTO_INCREMENT = 1000000' || die "ids d'identity"

# ------------------------------------------------------------------ jeu de référence (API publique)
password="reh-$(openssl rand -hex 16)"
register() { curl -fsS -m 30 -H 'Content-Type: application/json' \
  --data "$(jq -nc --arg n "$1" --arg e "$2" --arg p "$password" '{name:$n,email:$e,password:$p}')" "$BASE/api/auth/register"; }
a="$(register Alice alice-gw@exemple.test)" || die "inscription A"
b="$(register Bruno bruno-gw@exemple.test)" || die "inscription B"
(umask 077; echo "Authorization: Bearer $(jq -r .token <<< "$a")" > "$PRIVE/h-a"; echo "Authorization: Bearer $(jq -r .token <<< "$b")" > "$PRIVE/h-b")
as_a() { curl -fsS -m 30 -H @"$PRIVE/h-a" -H 'Content-Type: application/json' --data "$2" "$BASE$1"; }
get_a() { curl -fsS -m 30 -H @"$PRIVE/h-a" "$BASE$1"; }
BOARD_ID="$(as_a /api/boards '{"title":"Reference"}' | jq -er .id)" || die "tableau"
LIST_ID="$(as_a "/api/boards/$BOARD_ID/lists" '{"title":"Liste"}' | jq -er .id)" || die "liste"
CARD_ID="$(as_a "/api/lists/$LIST_ID/cards" '{"title":"Carte"}' | jq -er .id)" || die "carte"
as_a "/api/boards/$BOARD_ID/members" '{"email":"bruno-gw@exemple.test"}' > /dev/null || die "ajout de B"
EXPORT="$OUT/prod/services/import-service/src/test/resources/php-oracle/exports/reference.json"
[ -s "$EXPORT" ] || die "export Trello de référence absent"
printf '{\\rtf1 Essai de la gateway}\n' > "$OUT/essai.rtf"
head -c 104857600 /dev/urandom > "$PRIVE/gros.bin"

# code COMPTE MÉTHODE CHEMIN [options curl...] : code HTTP, corps dans $PRIVE/corps
code() {
  local h=$1 m=$2 c=$3
  shift 3
  curl -s -m 150 -o "$PRIVE/corps" -w '%{http_code}' -X "$m" -H @"$PRIVE/h-$h" "$@" "$BASE$c"
}
json=(-H 'Content-Type: application/json' --data)

# Les gestes de l'essai écran par écran (plan §4), par l'API ; codes attendus.
essai() { # suffixe
  local card att
  expect "connexion" "$(curl -s -m 30 -o /dev/null -w '%{http_code}' "${json[@]}" "$(jq -nc --arg p "$password" '{email:"alice-gw@exemple.test",password:$p}')" "$BASE/api/auth/login")" 200
  expect "profil" "$(code a PATCH /api/me "${json[@]}" '{"name":"Alice"}')" 200
  expect "accueil" "$(code a GET /api/boards)" 200
  expect "créer une carte" "$(code a POST "/api/lists/$LIST_ID/cards" "${json[@]}" "{\"title\":\"Essai $1\"}")" 201
  card="$(jq -r .id "$PRIVE/corps")"
  expect "créer une étiquette" "$(code a POST "/api/boards/$BOARD_ID/labels" "${json[@]}" "{\"name\":\"Essai $1\",\"color\":\"#61bd4f\"}")" 201
  expect "commenter" "$(code a POST "/api/cards/$card/comments" "${json[@]}" '{"content":"Essai"}')" 201
  expect "joindre un document" "$(code a POST "/api/cards/$CARD_ID/attachments" -F "file=@$OUT/essai.rtf;type=application/rtf")" 201
  att="$(jq -r .id "$PRIVE/corps")"
  expect "télécharger la pièce" "$(code a GET "/api/attachments/$att/content")" 200
  expect "aperçu du document" "$(code a GET "/api/attachments/$att/preview")" 200
  expect "envoyer la carte à la corbeille" "$(code a DELETE "/api/cards/$card" | sed 's/^200$/204/')" 204
  expect "supprimer définitivement" "$(code a DELETE "/api/trash/cards/$card" | sed 's/^200$/204/')" 204
  expect "notifications : tout lire" "$(code b POST /api/notifications/read-all)" 200
  local point="https://fcm.googleapis.com/fcm/send/reh-$1"
  expect "activer un appareil" "$(code b POST /api/push/subscriptions "${json[@]}" "$(jq -nc --arg e "$point" --arg k "$PUB" --arg a "$(openssl rand 16 | b64u)" '{endpoint:$e,keys:{p256dh:$k,auth:$a},device:"essai"}')")" 201
  # Désactivé aussitôt : la pile n'a aucune sortie, une bannière envoyée resterait en échec.
  expect "désactiver l'appareil" "$(code b DELETE /api/push/subscriptions "${json[@]}" "{\"endpoint\":\"$point\"}")" 204
  expect "importer un export Trello" "$(code a POST /api/import/trello -F "file=@$EXPORT;type=application/json")" 201
}

# Sondes authentifiées 10/s, une par famille lue ; toute réponse hors 200 et hors « sans réponse » est une faute.
SONDES_A=""
sondes_start() { # étiquette
  local k=0 u
  rm -f "$PRIVE"/sonde-"$1"-*
  for u in /api/health /api/me /api/boards "/api/cards/$CARD_ID/attachments" /api/notifications/unread-count \
    /api/push "/api/boards/$BOARD_ID/trello-files"; do
    k=$((k + 1))
    (while :; do curl -s -m 5 -o /dev/null -w '%{http_code}\n' -H @"$PRIVE/h-a" "$BASE$u"; sleep 0.1; done > "$PRIVE/sonde-$1-$k") &
    SONDES_A="$SONDES_A $!"
  done
}
sondes_bilan() { # étiquette libellé
  local f t z autre
  kill $SONDES_A 2> /dev/null
  wait $SONDES_A 2> /dev/null
  SONDES_A=""
  for f in "$PRIVE"/sonde-"$1"-*; do
    t=$(grep -c . "$f")
    z=$(grep -c '^000$' "$f")
    autre=$(grep -cvE '^(200|000)$' "$f")
    if [ "$t" -gt 0 ] && [ "$z" -le 5 ] && [ "$autre" = 0 ]; then ok "$2, sonde ${f##*-} : $t requêtes, $z sans réponse"
    else ko "$2, sonde ${f##*-} : $t requêtes, $z sans réponse, $autre hors 200"; fi
  done
}

gs() { # script [VAR=val...] : joue un script ; sortie dans $G et $OUT/logs ; code dans $RC
  local script=$1
  shift
  N=$((${N:-0} + 1))
  G="$OUT/logs/$(printf '%02d' "$N")-${script%.sh}.log"
  "${GOENV[@]}" "$@" bash "$OPS/$script" ${ARGS[@]+"${ARGS[@]}"} > "$G" 2>&1 < /dev/null
  RC=$?
  ARGS=()
  echo "----- $script (code $RC) : $(basename "$G")" >> "$OUT/journal.txt"
  sed 's/^/    | /' "$G"
}
ARGS=()
absent() { grep -qF -- "$2" "$G" && ko "$1 : « $2 » présent dans $(basename "$G")" || ok "$1"; }
dit() { grep -qF -- "$2" "$G" && ok "$1" || ko "$1 : « $2 » absent de $(basename "$G")"; }
refus() { expect "$1, code" "$RC" 1; dit "$1" "$2"; }

lancer() { # nom script [VAR=val...] : joue un script dans son propre groupe de processus, en arrière-plan
  G="$OUT/logs/$1.log"
  local script=$2
  shift 2
  rm -f "$OUT/marque"
  # INT est ignoré dans un travail d'arrière-plan : rétabli avant exec pour simuler Ctrl-C.
  "${GOENV[@]}" REH_MARQUE="$OUT/marque" "$@" perl -e 'use POSIX qw(setsid); setsid(); $SIG{INT} = "DEFAULT"; exec @ARGV or die' \
    bash "$OPS/$script" > "$G" 2>&1 < /dev/null &
  GO_PID=$!
}
attendre() { # description commande... : jusqu'à ce que la commande réussisse, script toujours en cours
  local quoi=$1 end=$((SECONDS + 900))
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
routee() { [ "$(amont API_GATEWAY_UPSTREAM)" = gateway:8080 ]; }
statut() { curl -s -m "${2:-5}" -o /dev/null -w '%{http_code}' "$BASE$1"; }
releve() { "${GOENV[@]}" OPS="$OPS" bash -c '. "$OPS/session.sh" && . "$OPS/commun-gateway.sh" && releve_401'; }
porte_neuve() { sleep 2; GW_PORTE_DEPUIS="$(utc)"; export GW_PORTE_DEPUIS; sleep 1; }

# ------------------------------------------------------------------ RB1 : portes et préparation
etape RB1 "portes, DRY et PREPARE"
porte_neuve
env_profils identity,board,notification,attachment,import
gs go-gateway.sh DRY=1
refus "profil gateway absent du .env" "profil absent de COMPOSE_PROFILES dans le .env racine : gateway"
env_profils "$TOUS"
gs go-gateway.sh DRY=1
refus "sans compte rendu de répétition" "aucun compte rendu de répétition"
echo "REPETITION_GATEWAY=REUSSIE" > "$OUT/prod/docs/reviews/2000-01-01-repetition-gateway.md"
commuter IMPORT_T1_UPSTREAM=api:80
gs go-gateway.sh DRY=1
refus "tranche non basculée" "amont attendu absent : IMPORT_T1_UPSTREAM=import:8080"
commuter IMPORT_T1_UPSTREAM=import:8080
commuter GATEWAY_LOGIN_LIMIT=on
gs go-gateway.sh DRY=1
refus "E9 déjà activé" "amont attendu absent : GATEWAY_LOGIN_LIMIT=off"
commuter GATEWAY_LOGIN_LIMIT=off
porte_neuve
gs go-gateway.sh DRY=1
expect "DRY, code" "$RC" 0
dit "portes vertes" "DRY : portes vertes"
expect "DRY : gateway non créée" "$(nombre . docker ps -aq --filter "name=$(cid gateway)")" 0
gs go-gateway.sh PREPARE=1
expect "PREPARE, code" "$RC" 0
dit "gateway prête, non routée" "PREPARE : gateway démarrée et non routée"
expect "amont après PREPARE" "$(amont API_GATEWAY_UPSTREAM)" legacy

# ------------------------------------------------------------------ RB2 : bascule
bascule() {
  porte_neuve
  garder_gwlog
  t0="$(now)"
  gs go-gateway.sh FENETRE=30
  expect "bascule, code" "$RC" 0
  dit "bascule confirmée" "GATEWAY BASCULEE, contrôles à chaud verts"
  log "bascule complète (portes, construction en cache, références, contrôles) : $(elapsed "$t0") s"
  expect "amont" "$(amont API_GATEWAY_UPSTREAM)" gateway:8080
}
etape RB2 "bascule par go-gateway.sh, sondes authentifiées"
sondes_start aller
bascule
sondes_bilan aller "commutation aller"
ARGS=(sonde)
gs check-gateway.sh
expect "sonde, code" "$RC" 0

# ------------------------------------------------------------------ RB3 : essai
etape RB3 "essai écran par écran à travers la gateway"
ARGS=(essai)
gs check-gateway.sh
expect "contrôle avant tout essai, code" "$RC" 2
dit "essai exigé" "ESSAI INCOMPLET"
expect "essai seul incomplet : aucun retour" "$(amont API_GATEWAY_UPSTREAM)" gateway:8080
essai 1
ARGS=(essai)
gs check-gateway.sh
expect "contrôle après essai, code" "$RC" 0
dit "contrôle conforme" "CONTROLE essai : CONFORME"
garder_gwlog

# ------------------------------------------------------------------ RB4 : retour (SC-GW-010)
etape RB4 "retour par retour-gateway.sh (SC-GW-010)"
cartes="$(sql 'select count(*) from taskora.card')"
boards="$(get_a /api/boards | jq -cS 'map(.id) | sort')"
sondes_start retour
sleep 2
t0="$(now)"
gs retour-gateway.sh
au_plus "retour" "$(elapsed "$t0")" 10
sleep 3
sondes_bilan retour "commutation retour"
expect "retour, code" "$RC" 0
expect "amont" "$(amont API_GATEWAY_UPSTREAM)" legacy
expect "tranches inchangées" "$(amont BOARD_T1_UPSTREAM) $(amont IMPORT_T1_UPSTREAM)" "board:8080 import:8080"
expect "données écrites par la gateway relues en direct : cartes" "$(sql 'select count(*) from taskora.card')" "$cartes"
expect "données écrites par la gateway relues en direct : tableaux" "$(get_a /api/boards | jq -cS 'map(.id) | sort')" "$boards"
R="$(releve)" && diff "$DGW/gw-401-avant.txt" <(printf '%s\n' "$R") && ok "401 anonymes identiques à la référence" || ko "401 anonymes différents de la référence"

# ------------------------------------------------------------------ RB5 : écritures sans la gateway
etape RB5 "les mêmes gestes, relayés directement"
essai 2

etape RB6 "verify des quatre services après retour (référence prise par le go)"
for s in board attachment notification import; do
  "${GOENV[@]}" OPS="$OPS" D="$DGW" S="$s" bash -c '. "$OPS/session.sh" && . "$OPS/commun-gateway.sh" && { verif check "$S" "$D/verify-gw-$S" "$D/rb6-$S.log"; rc=$?; grep -E "^V-" "$D/rb6-$S.log" | tr "\n" " "; echo; [ "$rc" = 0 ] || { [ "$S" = notification ] && [ "$rc" = 2 ] && usage_normal "$D/rb6-$S.log" "$D/verify-gw-$S"; }; }' \
    > "$OUT/logs/verify-rb6-$s.log" 2>&1
  rc=$?
  sed 's/^/    | /' "$OUT/logs/verify-rb6-$s.log"
  expect "verify=check de $s" "$rc" 0
done

# ------------------------------------------------------------------ RB7 : seconde bascule et cas en coupure
etape RB7 "seconde bascule, puis cas en coupure (§8.2, SC-GW-021, 027, 028, E9)"
bascule

log "--- commutation d'une tranche pendant la coupure (SC-GW-028)"
commuter NOTIFICATION_T2_UPSTREAM=api:80 || ko "commutation de NOTIFICATION_T2"
sleep 6
expect "ligne d'amont changé" "$(nombre 'Amont NOTIFICATION_T2_UPSTREAM notification:8080 → api:80' gwlog)" 1
expect "/api/push après commutation" "$(code a GET /api/push)" 200
commuter NOTIFICATION_T2_UPSTREAM=notification:8080 || ko "retour de NOTIFICATION_T2"
sleep 6

# en_vol LIBELLÉ ACTION : un envoi de 100 Mio et une création de carte sont retenus en cours (services gelés),
# ACTION est jouée, les services repartent : chaque écriture doit réussir, et une seule fois.
en_vol() {
  local quoi=$1 action=$2 titre="vol-$RANDOM$RANDOM" pieces u c
  pieces="$(sql 'select count(*) from taskora.attachment')"
  docker pause "$(cid attachment)" "$(cid board)" > /dev/null || die "gel des services"
  curl -s -m 150 -o /dev/null -w '%{http_code}' -H @"$PRIVE/h-a" -F "file=@$PRIVE/gros.bin;type=application/octet-stream" \
    "$BASE/api/cards/$CARD_ID/attachments" > "$PRIVE/vol-envoi" &
  u=$!
  curl -s -m 150 -o /dev/null -w '%{http_code}' -H @"$PRIVE/h-a" "${json[@]}" "{\"title\":\"$titre\"}" \
    "$BASE/api/lists/$LIST_ID/cards" > "$PRIVE/vol-carte" &
  c=$!
  sleep 6
  $action
  sleep 3
  docker unpause "$(cid attachment)" "$(cid board)" > /dev/null || die "dégel des services"
  wait "$u" "$c"
  expect "$quoi : envoi de 100 Mio" "$(cat "$PRIVE/vol-envoi")" 201
  expect "$quoi : création de carte" "$(cat "$PRIVE/vol-carte")" 201
  expect "$quoi : une seule pièce créée" "$(($(sql 'select count(*) from taskora.attachment') - pieces))" 1
  expect "$quoi : une seule carte créée" "$(sql "select count(*) from taskora.card where title='$titre'")" 1
  wait_healthy attachment board
}
log "--- commutation pendant un envoi de 100 Mio"
vers_legacy() { commuter API_GATEWAY_UPSTREAM=legacy || ko "commutation legacy en vol"; }
en_vol "commutation" vers_legacy
commuter API_GATEWAY_UPSTREAM=gateway:8080 || ko "retour sur la gateway"
log "--- rechargement de web pendant des requêtes (SC-GW-027)"
recharger() { commuter IMPORT_T2_UPSTREAM=import:8080 && commuter IMPORT_T2_UPSTREAM=api:80 || ko "rechargement de web"; }
en_vol "rechargement de web" recharger
log "--- arrêt de la gateway pendant des requêtes (SC-GW-027)"
arreter() {
  dc stop gateway > "$OUT/logs/stop-gateway.log" 2>&1 &
  STOP_PID=$!
  sleep 2
  local c
  c="$(code a GET /api/me)"
  case "$c" in 502 | 503 | 504 | 000) ok "nouvelle requête pendant l'arrêt refusée ($c)" ;; *) ko "nouvelle requête pendant l'arrêt : $c" ;; esac
}
t0="$(now)"
en_vol "arrêt de la gateway" arreter
wait "$STOP_PID" || ko "docker compose stop gateway"
au_plus "arrêt de la gateway, requêtes en cours comprises" "$(elapsed "$t0")" 45
expect "gateway arrêtée proprement (code de sortie)" "$(docker inspect -f '{{.State.ExitCode}}' "$(cid gateway)" | sed 's/^143$/0/')" 0
dc start gateway > /dev/null 2>&1 || die "redémarrage de la gateway"
wait_healthy gateway
sleep 12 # nginx relit l'adresse en 10 s

log "--- board recréé avec une autre adresse (SC-GW-021)"
adresse() { docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$(cid "$1")"; }
avant="$(adresse board)"
dc rm -sf board > /dev/null 2>&1 || die "retrait de board"
docker run -d --name "$P-bouchon" --network "${P}_backend" --entrypoint sleep "$P-web" 600 > /dev/null || die "conteneur bouchon"
dc up -d --no-deps --no-build board > "$OUT/logs/board-recree.log" 2>&1 || die "recréation de board"
wait_healthy board
apres="$(adresse board)"
[ "$avant" != "$apres" ] && ok "adresse de board changée" || ko "adresse de board inchangée : le cas n'est pas joué"
t0="$(now)"
until [ "$(code a GET /api/boards)" = 200 ]; do
  awk -v d="$(elapsed "$t0")" 'BEGIN{exit !(d < 60)}' || break
  sleep 0.5
done
au_plus "board recréé joint par la gateway" "$(elapsed "$t0")" 15
docker rm -f "$P-bouchon" > /dev/null 2>&1

log "--- E9 : activation puis arrêt"
tenter() { curl -s -m 30 -o /dev/null -w '%{http_code}' "${json[@]}" '{"email":"e9-gw@exemple.test","password":"mauvais-mot-de-passe"}' "$BASE/api/auth/login"; }
commuter GATEWAY_LOGIN_LIMIT=on || ko "activation d'E9"
sleep 6
codes=""
for _ in 1 2 3 4 5 6 7 8 9 10 11; do codes="$codes $(tenter)"; done
expect "E9 actif : 10 fois 401 puis 429" "$codes" " 401 401 401 401 401 401 401 401 401 401 429"
commuter GATEWAY_LOGIN_LIMIT=off || ko "arrêt d'E9"
sleep 6
expect "E9 arrêté" "$(tenter)" 401
log "mémoire : pic de la gateway $(($(docker exec "$(cid gateway)" cat /sys/fs/cgroup/memory.peak) / 1048576)) Mio (mem_limit 512 Mio ; charge : voir le job gateway-memory)"

# ------------------------------------------------------------------ RB8 : journaux
etape RB8 "journaux de la gateway (SC-GW-011)"
garder_gwlog
[ -s "$PRIVE/gateway.log" ] && ok "journal de la gateway relevé" || ko "journal de la gateway vide"
expect "secrets dans le journal de la gateway" "$(grep -cFf "$PRIVE/secrets" "$PRIVE/gateway.log")" 0
expect "jetons" "$(grep -cE 'eyJ[A-Za-z0-9_-]{10,}\.eyJ' "$PRIVE/gateway.log")" 0
expect "adresses e-mail" "$(grep -c '@exemple\.test' "$PRIVE/gateway.log")" 0
expect "lignes ERROR" "$(grep -c ' ERROR ' "$PRIVE/gateway.log")" 0
expect "secrets dans la sortie des scripts" "$(cat "$OUT"/logs/[0-9]*.log | grep -cFf "$PRIVE/secrets")" 0

# ------------------------------------------------------------------ PANNES : jamais figé sur la gateway
etape PANNES "gateway figée, arrêtée, illisible ; script interrompu"
expect "départ : en coupure" "$(amont API_GATEWAY_UPSTREAM)" gateway:8080

log "--- P1 gateway figée sans être arrêtée"
docker pause "$(cid gateway)" > /dev/null || die "gel de la gateway"
expect "P1 /api/ attend sans répondre" "$(statut /api/boards)" 000
t0="$(now)"
ARGS=(sonde)
gs check-gateway.sh
au_plus "P1 détection et retour" "$(elapsed "$t0")" 30
expect "P1 code" "$RC" 1
dit "P1 cause" "la gateway ne répond pas en 3 s"
dit "P1 retour" "de nouveau relayé aux tranches"
dit "P1 libération proposée" "docker compose kill gateway"
expect "P1 amont" "$(amont API_GATEWAY_UPSTREAM)" legacy
expect "P1 /api/ répond" "$(statut /api/boards)" 401
docker unpause "$(cid gateway)" > /dev/null
wait_healthy gateway

log "--- P2 gateway arrêtée en coupure, web redémarré"
commuter API_GATEWAY_UPSTREAM=gateway:8080 || die "P2 commutation"
dc stop gateway > /dev/null 2>&1 || die "P2 arrêt"
dc restart web > /dev/null 2>&1 || die "P2 redémarrage de web"
sleep 3
case "$(statut /api/health 15)" in 502 | 504) ok "P2 /api/ en 502 ou 504" ;; *) ko "P2 /api/ sans gateway" ;; esac
expect "P2 page d'accueil servie" "$(statut /)" 200
t0="$(now)"
gs retour-gateway.sh
au_plus "P2 retour, gateway arrêtée" "$(elapsed "$t0")" 10
expect "P2 code" "$RC" 0
expect "P2 /api/ répond" "$(statut /api/health)" 200
dc start gateway > /dev/null 2>&1 || die "P2 redémarrage"
wait_healthy gateway
sleep 12

log "--- P3 journal illisible : rouge et retour"
commuter API_GATEWAY_UPSTREAM=gateway:8080 || die "P3 commutation"
ARGS=(chaud)
gs check-gateway.sh REH_LOGS=gateway
expect "P3 code" "$RC" 1
dit "P3 lecture en échec = rouge" "journal de la gateway illisible"
dit "P3 retour" "de nouveau relayé aux tranches"
expect "P3 amont" "$(amont API_GATEWAY_UPSTREAM)" legacy

log "--- P4 fichier d'amonts illisible au démarrage de la gateway (SC-GW-019)"
commuter API_GATEWAY_UPSTREAM=gateway:8080 || die "P4 commutation"
dans_volume() { docker run --rm -u 0 -v "${P}_web_upstreams:/u" --entrypoint sh "$P-web" -c "$1"; }
dans_volume 'mv /u/upstreams.conf /u/upstreams.conf.ecarte' || die "P4 fichier écarté"
dc up -d --no-deps --no-build --force-recreate gateway > /dev/null 2>&1 || die "P4 recréation"
sleep 45
expect "P4 gateway jamais UP" "$(dc exec -T web curl -s -m 3 -o /dev/null -w '%{http_code}' http://gateway:8080/actuator/health < /dev/null)" 503
expect "P4 /api/ en 503, aucun amont appelé" "$(statut /api/health 15)" 503
demarre="$(docker inspect -f '{{.State.StartedAt}}' "$(cid gateway)")"
dans_volume 'mv /u/upstreams.conf.ecarte /u/upstreams.conf' || die "P4 fichier remis"
wait_healthy gateway
expect "P4 UP sans redémarrage" "$(docker inspect -f '{{.State.StartedAt}}' "$(cid gateway)")" "$demarre"
expect "P4 /api/ répond" "$(statut /api/health 15)" 200
gs retour-gateway.sh
expect "P4 retour, code" "$RC" 0

fenetre() { # nom [VAR=val...] : lance la bascule et attend la commutation
  local nom=$1
  shift
  porte_neuve
  lancer "$nom" go-gateway.sh FENETRE=60 "$@"
  attendre "la ligne T0" grep -q '^T0=' "$G"
  attendre "la commutation" routee
  sleep 5
}
fin_fenetre() {
  fin_lancement
  dit "retour arrière déclenché" "== RETOUR ARRIERE"
  dit "retour confirmé" "de nouveau relayé aux tranches"
  expect "amont" "$(amont API_GATEWAY_UPSTREAM)" legacy
  expect "tranches inchangées" "$(amont BOARD_T1_UPSTREAM)" board:8080
  expect "/api/ répond" "$(statut /api/boards)" 401
}
log "--- P5 gateway figée pendant la fenêtre de bascule"
fenetre P5-figee
docker pause "$(cid gateway)" > /dev/null || die "P5 gel"
t0="$(now)"
fin_fenetre
au_plus "P5 du gel à la fin du go" "$(elapsed "$t0")" 30
expect "P5 code" "$RC" 1
dit "P5 cause" "ROUGE : gateway figée ou arrêtée"
docker unpause "$(cid gateway)" > /dev/null
wait_healthy gateway

log "--- P6 bascule interrompue (Ctrl-C)"
fenetre P6-interruption
kill -INT -- "-$GO_PID"
fin_fenetre
expect "P6 code" "$RC" 130

log "--- P7 double Ctrl-C puis fermeture du terminal pendant le retour"
fenetre P7-double REH_LENT="set API_GATEWAY_UPSTREAM=legacy"
kill -INT -- "-$GO_PID"
attendre "la commande de retour" test -f "$OUT/marque"
kill -INT -- "-$GO_PID"
sleep 1
kill -HUP -- "-$GO_PID" 2> /dev/null
fin_fenetre
expect "P7 code" "$RC" 130

log "--- P8 retour seul, deux Ctrl-C"
commuter API_GATEWAY_UPSTREAM=gateway:8080 || die "P8 commutation"
lancer P8-retour retour-gateway.sh REH_LENT="set API_GATEWAY_UPSTREAM=legacy"
attendre "la commande de retour" test -f "$OUT/marque"
kill -INT -- "-$GO_PID"
sleep 1
kill -INT -- "-$GO_PID" 2> /dev/null
fin_lancement
expect "P8 code" "$RC" 0
expect "P8 amont" "$(amont API_GATEWAY_UPSTREAM)" legacy
exit 0
