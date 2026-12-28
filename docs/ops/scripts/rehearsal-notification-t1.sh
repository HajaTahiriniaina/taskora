#!/bin/bash
# Répétition RB0-RB9 de la bascule T1 de notification (lecture et marquage) sur PILE JETABLE, jamais
# « taskora ». Joue les VRAIS scripts de go (mesures-notification-n1-n7, go-notification-n2,
# go-notification-t1, check-notification, et par eux session, precontrole, check-t2), depuis une copie du
# dépôt, contre la pile jetable (TASKORA_PROJECT, TASKORA_CHECKOUT, TASKORA_URL).
# Plan : docs/ops/plan-deploiement-notification-T1.md. Jouée en CI : .github/workflows/rehearsal-notification-t1.yml
#
# Etat de départ : celui de la production. web, api, identity, board et le compose du commit a2b018a,
# image de notification de T0 (e800cc2), IDENTITY et BOARD_T1..T5 basculées, NOTIFICATION_T1..T3 sur api:80.
#
# Variables facultatives : OUT (dossier des journaux), REH_PROJECT (préfixe taskora-notif-t1-rehearsal
# obligatoire), REH_WEB_PORT, REH_API_PORT, REH_DB_PORT, KEEP=1 (ne pas détruire la pile à la fin).
# Secrets générés ici, jamais affichés ; aucun .env lu. Sous Linux, sysctl, date et df (syntaxe macOS des
# scripts de go) sont remplacés par des doublures : leur comportement sur macOS n'est pas éprouvé ici.
# Code de sortie : 0 tous les critères tenus, 1 sinon.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
# shellcheck disable=SC2015 # « test && ok || ko » : ok et ko réussissent toujours
set -u -o pipefail

P="${REH_PROJECT:-taskora-notif-t1-rehearsal}"
W_PORT="${REH_WEB_PORT:-19680}"
A_PORT="${REH_API_PORT:-19681}"
D_PORT="${REH_DB_PORT:-19607}"
PROD_SHA=a2b018a # checkout de production
T0_SHA=e800cc2   # commit de l'image de notification en service (T0, 15/12/2026)

refuse() { echo "REFUS : $*" >&2; exit 1; }
# ------------------------------------------------------------------ gardes, avant toute commande Docker
case "$P" in
  taskora-notif-t1-rehearsal | taskora-notif-t1-rehearsal-*) ;;
  *) refuse "projet « $P » : seul un projet taskora-notif-t1-rehearsal est admis (jamais « taskora »)" ;;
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
OUT="${OUT:-$(mktemp -d "${TMPDIR:-/tmp}/rehearsal-notification-t1.XXXXXX")}"
mkdir -p "$OUT/logs" "$OUT/home" "$OUT/shims" "$OUT/prod" "$OUT/t0"
chmod 700 "$OUT/home"
PRIVE="$(mktemp -d "${TMPDIR:-/tmp}/reh-t1-prive.XXXXXX")" # jetons et secrets : jamais publié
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
export COMPOSE_PROJECT_NAME="$P" COMPOSE_FILE="$OUT/prod/docker-compose.yml"
unset COMPOSE_PROFILES
PROFILS=(--profile identity --profile board --profile notification)
dc() { (cd "$OUT/prod" && docker compose "${PROFILS[@]}" "$@"); }
sql() { dc exec -T database sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -uroot -N -B -e "$1"' sh "$1"; }
cid() { echo "$P-$1-1"; }
image_de() { docker inspect "$(cid "$1")" --format '{{.Image}}'; }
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
# nombre MOTIF COMMANDE... : lignes de la sortie de COMMANDE qui répondent au motif ; « illisible » si elle
# échoue (un 0 obtenu d'une commande en échec serait un faux vert).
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
git -C "$REPO" archive "$T0_SHA" services | tar -x -C "$OUT/t0" || die "archive de $T0_SHA"
log "frontend/ entre $T0_SHA et $PROD_SHA : $(git -C "$REPO" diff --name-only "$T0_SHA" "$PROD_SHA" -- frontend | wc -l | tr -d ' ') fichier(s) modifié(s)"
# Copie des scripts à jouer : le dépôt lui-même reste intact (la porte « répétition » y est éprouvée avec de
# faux comptes rendus).
git clone -q "$REPO" "$OUT/outils" || die "copie du dépôt"
git -C "$OUT/outils" checkout -q --detach "$(git -C "$REPO" rev-parse HEAD)" || die "copie du dépôt : commit"
git -C "$OUT/outils" remote set-url origin "$(git -C "$REPO" remote get-url origin)"
git -C "$OUT/outils" fetch -q origin main || die "git fetch origin main"
rm -f "$OUT"/outils/docs/reviews/*repetition-notification-t1*.md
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
      [ "$REH_LOGS" = vide ] && exit 0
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
if [ -n "${REH_ROUGE:-}" ] && [[ "$*" == "compose exec -T web curl "*"http://notification:8080/api/notifications" ]]; then
  printf 500
  exit 0
fi
if [ -n "${REH_LENT:-}" ] && [[ "$*" == *"$REH_LENT"* ]]; then
  # Comme le vrai docker compose (Go), SIGINT, SIGTERM et SIGHUP sont réarmés même hérités ignorés : la
  # commande ne survit à un second Ctrl-C que si elle est hors du groupe du terminal.
  perl -e '$SIG{INT} = $SIG{TERM} = $SIG{HUP} = "DEFAULT"; open(F, ">", $ENV{REH_MARQUE}) or die; close F; sleep 8' || exit 130
fi
exec "$REEL" "$@"
EOF
chmod +x "$OUT/shims/"*

SECRETS=(APP_SECRET JWT_PASSPHRASE INTERNAL_API_SECRET INTERNAL_SECRET_IDENTITY_TO_BOARD INTERNAL_SECRET_BOARD_TO_SYMFONY INTERNAL_SECRET_BOARD_TO_ATTACHMENT INTERNAL_SECRET_BOARD_TO_NOTIFICATION DB_PASSWORD DB_ROOT_PASSWORD IDENTITY_DB_PASSWORD BOARD_DB_PASSWORD ATTACHMENT_DB_PASSWORD NOTIFICATION_DB_PASSWORD)
for n in "${SECRETS[@]}"; do
  export "$n=$(openssl rand -hex 32)"
  [ -z "${GITHUB_ACTIONS:-}" ] || echo "::add-mask::${!n}"
  printf '%s\n' "${!n}" >> "$PRIVE/secrets"
done
export WEB_PORT="$W_PORT" API_PORT="$A_PORT" DB_PORT="$D_PORT" WEB_BIND=127.0.0.1 API_BIND=127.0.0.1 DB_BIND=127.0.0.1
export BOARD_GRANT_COMMENT_FILES=on
export TASKORA_PROJECT="$P" TASKORA_CHECKOUT="$OUT/prod" TASKORA_URL="http://127.0.0.1:$W_PORT" PRECONTROLE_MIN_H=0
export IMPORT_ATTENTE_S=2 # attente d'un import en cours, bornée court en répétition
BASE="$TASKORA_URL"
DCONF="${DOCKER_CONFIG:-$HOME/.docker}"
# Les scripts de go écrivent sous $HOME/taskora-backups : HOME isolé.
GOENV=(env HOME="$OUT/home" DOCKER_CONFIG="$DCONF" PATH="$OUT/shims:$PATH")
D_NOTIF_DIR="$OUT/home/taskora-backups/bascule-notification"
D_BOARD_DIR="$OUT/home/taskora-backups/bascule-board-2026-12"
mkdir -p "$D_NOTIF_DIR" "$D_BOARD_DIR"
chmod 700 "$D_NOTIF_DIR" "$D_BOARD_DIR"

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

t0="$(now)"
dc build api web identity board jwt-public > "$OUT/logs/build-prod.log" 2>&1 || { tail -40 "$OUT/logs/build-prod.log"; die "construction des images de $PROD_SHA"; }
docker build ${MAVEN_MIRROR_URL:+--build-arg MAVEN_MIRROR_URL="$MAVEN_MIRROR_URL"} -f "$OUT/t0/services/notification-service/Dockerfile" \
  -t "$P-notification:latest" "$OUT/t0/services" > "$OUT/logs/build-t0.log" 2>&1 || { tail -40 "$OUT/logs/build-t0.log"; die "construction de l'image T0"; }
ok "images construites en $(elapsed "$t0") s"
STARTED=1
dc up -d --no-build database api converter web identity board notification > "$OUT/logs/up.log" 2>&1 || { tail -30 "$OUT/logs/up.log"; die "up -d"; }
wait_healthy database api identity board notification
T0_IMAGE="$(image_de notification)"
dc exec -T web taskora-upstream set IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 \
  BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board > /dev/null || die "amonts de départ"
end=$((SECONDS + 300))
until [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE/api/health")" = 200 ]; do
  [ "$SECONDS" -lt "$end" ] || die "web ne répond pas"
  sleep 1
done

# ------------------------------------------------------------------ jeu de référence (API publique)
password="reh-$(openssl rand -hex 16)"
register() { curl -fsS -m 30 -H 'Content-Type: application/json' \
  --data "$(jq -nc --arg n "$1" --arg e "$2" --arg p "$password" '{name:$n,email:$e,password:$p}')" "$BASE/api/auth/register"; }
owner="$(register Alice alice-t1@exemple.test)" || die "inscription A"
bob="$(register Bruno bruno-t1@exemple.test)" || die "inscription B"
(umask 077; echo "Authorization: Bearer $(jq -r .token <<< "$owner")" > "$PRIVE/h-a"; echo "Authorization: Bearer $(jq -r .token <<< "$bob")" > "$PRIVE/h-b")
BOB="$(jq -r .user.id <<< "$bob")"
as_a() { curl -fsS -m 30 -H @"$PRIVE/h-a" -H 'Content-Type: application/json' --data "$2" "$BASE$1"; }
get_b() { curl -fsS -m 30 -H @"$PRIVE/h-b" "$BASE$1"; }
code_b() { curl -s -m 30 -o /dev/null -w '%{http_code}' -X "$1" -H @"$PRIVE/h-b" "$BASE$2"; }
unread() { get_b /api/notifications/unread-count | jq -r .unread; }
attendre_non_lues() { # minimum attendu, en 15 s au plus
  end=$((SECONDS + 15))
  while [ "$SECONDS" -lt "$end" ]; do
    [ "$(unread)" -ge "$1" ] && return 0
    sleep 0.5
  done
  return 1
}
# Trois notifications pour B : ajout au tableau (sans carte), assignation, commentaire.
scenario() { # titre du tableau ; pose BOARD_ID et CARD_ID
  local base_nl list
  base_nl="$(unread)"
  BOARD_ID="$(as_a /api/boards "{\"title\":\"$1\"}" | jq -er .id)" || die "tableau $1"
  list="$(as_a "/api/boards/$BOARD_ID/lists" '{"title":"Liste"}' | jq -er .id)" || die "liste"
  CARD_ID="$(as_a "/api/lists/$list/cards" '{"title":"Carte"}' | jq -er .id)" || die "carte"
  as_a "/api/boards/$BOARD_ID/members" '{"email":"bruno-t1@exemple.test"}' > /dev/null || die "ajout de B au tableau"
  attendre_non_lues $((base_nl + 1)) || die "notification d'ajout au tableau absente après 15 s"
  sleep 1 # dates distinctes : ordre de la liste
  as_a "/api/cards/$CARD_ID/assignees" "{\"userId\":$BOB}" > /dev/null || die "assignation"
  attendre_non_lues $((base_nl + 2)) || die "notification d'assignation absente après 15 s"
  sleep 1 # dates distinctes : ordre de la liste
  as_a "/api/cards/$CARD_ID/comments" '{"content":"Commentaire de répétition"}' > /dev/null || die "commentaire"
  attendre_non_lues $((base_nl + 3)) || die "notification de commentaire absente après 15 s"
}
scenario Reference
# Appareil synthétique de B (mesures N5, N6) : hôte de la liste blanche, jamais appelé avec de vraies clés.
curl -fsS -m 30 -H @"$PRIVE/h-b" -H 'Content-Type: application/json' "$BASE/api/push/subscriptions" \
  --data "$(jq -nc --arg e "https://fcm.googleapis.com/fcm/send/reh-$(openssl rand -hex 12)" --arg k "$(openssl rand -hex 40)" --arg a "$(openssl rand -hex 11)" '{endpoint:$e,keys:{p256dh:$k,auth:$a},device:"repetition"}')" > /dev/null || die "abonnement push"
# Référence verify de board (porte « tranche précédente » de la bascule), par la fonction de session.sh.
"${GOENV[@]}" D="$D_BOARD_DIR" bash -c '. "$1/session.sh" && verify_baseline t5' sh "$OPS" > "$OUT/logs/board-baseline.log" 2>&1
grep -qx 'exit=0' "$OUT/logs/board-baseline.log" && [ -s "$D_BOARD_DIR/verify-t5/baseline.json" ] && ok "référence verify de board" || { tail -20 "$OUT/logs/board-baseline.log"; die "référence verify de board"; }
for k in NOTIFICATION_T1_UPSTREAM NOTIFICATION_T2_UPSTREAM NOTIFICATION_T3_UPSTREAM; do expect "$k au départ" "$(amont "$k")" api:80; done

latence() { # libellé : 200 lectures de unread-count l'une après l'autre
  for _ in $(seq 20); do get_b /api/notifications/unread-count > /dev/null; done
  for _ in $(seq 200); do curl -s -m 5 -o /dev/null -w '%{time_total}\n' -H @"$PRIVE/h-b" "$BASE/api/notifications/unread-count"; done |
    sort -n | awk -v l="$1" '{v[NR]=$1*1000} END{printf "latence unread-count %s : n=%d p50=%.1f ms p95=%.1f ms max=%.1f ms\n", l, NR, v[int(NR*0.5)], v[int(NR*0.95)], v[NR]}' |
    while read -r l; do log "$l"; done
}

lancer() { # nom script [VAR=val...] : joue un script de go dans son propre groupe de processus, en arrière-plan
  G="$OUT/logs/$1.log"
  local script=$2
  shift 2
  rm -f "$OUT/marque"
  # INT est ignoré dans un travail d'arrière-plan : rétabli avant exec pour simuler Ctrl-C.
  "${GOENV[@]}" REH_MARQUE="$OUT/marque" "$@" perl -e 'use POSIX qw(setsid); setsid(); $SIG{INT} = "DEFAULT"; exec @ARGV or die' bash "$OPS/$script" > "$G" 2>&1 &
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
image_changee() { local i; i="$(image_de notification 2> /dev/null)" && [ -n "$i" ] && [ "$i" != "$T0_IMAGE" ]; }
retour_image() { # libellé : le retour automatique de GO-N2 a remis l'image de T0
  dit "$1 : retour à l'image déclenché" "== RETOUR A L'IMAGE D'AVANT"
  dit "$1 : retour confirmé" "RETOUR CONFIRME"
  expect "$1 : image après retour" "$(image_de notification)" "$T0_IMAGE"
}

# ------------------------------------------------------------------ RB1 : mesures, portes, image T1
etape RB1 "mesures N1-N7, portes de la bascule, GO-N2 avec retour d'image"
latence "avant (Symfony)"
gs go-notification-t1.sh DRY=1
expect "porte sans mesures, code" "$RC" 1
dit "refus faute de mesures" "mesures N1-N7 absentes ou rouges"

un="$(sql "SELECT MIN(id) FROM taskora.notification")"
type_avant="$(sql "SELECT type FROM taskora.notification WHERE id=$un")"
sql "UPDATE taskora.notification SET type='inconnu' WHERE id=$un"
gs mesures-notification-n1-n7.sh
expect "mesures avec un type inconnu, code" "$RC" 1
dit "verdict rouge" "VERDICT_T1=ROUGE"
sql "UPDATE taskora.notification SET type='$type_avant' WHERE id=$un"
gs mesures-notification-n1-n7.sh
expect "mesures, code" "$RC" 0
dit "verdict N1-N7" "VERDICT_T1=OK"
for m in N1 N2 N3 N4 N5 N6 N7; do grep -q "^$m " "$G" && ok "relevé $m présent" || ko "relevé $m absent"; done

gs go-notification-t1.sh DRY=1
expect "porte sans compte rendu, code" "$RC" 1
dit "refus faute de compte rendu" "aucun compte rendu de répétition"
CR="$OUT/outils/docs/reviews/2000-01-01-repetition-notification-t1.md"
echo "# Compte rendu sans verdict" > "$CR"
gs go-notification-t1.sh DRY=1
dit "compte rendu sans verdict refusé" "aucun compte rendu de répétition"
echo "REPETITION_T1=REUSSIE" >> "$CR"
gs go-notification-t1.sh DRY=1
expect "porte avec image T0, code" "$RC" 1
dit "compte rendu réussi reconnu" "répétition T1 : réussie"
grep -q "image sans T1\|au lieu de 401" "$G" && ok "image de T0 refusée par la porte" || ko "image de T0 non refusée"

echo "<!-- ecart de repetition -->" >> "$OUT/outils/services/pom.xml"
gs go-notification-n2.sh DRY=1
expect "GO-N2 avec services/ différent de main, code" "$RC" 1
dit "commande de mise à jour du worktree affichée" "fetch origin main && git -C "
dit "détachement sur origin/main proposé" "checkout --detach origin/main"
git -C "$OUT/outils" checkout -q -- services/pom.xml || die "remise de services/pom.xml"
gs go-notification-n2.sh DRY=1
expect "GO-N2 DRY, code" "$RC" 0
expect "image de notification après DRY" "$(image_de notification)" "$T0_IMAGE"
gs go-notification-n2.sh
expect "GO-N2, code" "$RC" 0
dit "image T1 déployée" "IMAGE T1 DEPLOYEE"
T1_IMAGE="$(image_de notification)"
[ "$T1_IMAGE" != "$T0_IMAGE" ] && ok "notification recréée sur une autre image" || ko "l'image n'a pas changé"
retour="$(sed -n 's/^Retour arrière : //p' "$G")"
[ -n "$retour" ] || die "commande de retour d'image absente"
"${GOENV[@]}" bash -c "$retour" > "$OUT/logs/retour-image.log" 2>&1 && ok "commande de retour d'image jouée" || ko "commande de retour d'image en échec"
wait_healthy notification
expect "image après retour" "$(image_de notification)" "$T0_IMAGE"
gs go-notification-t1.sh DRY=1
grep -q "image sans T1\|au lieu de 401" "$G" && ok "après retour d'image, la bascule est refusée" || ko "bascule non refusée après retour d'image"

# GO-N2 : contrôle rouge, journal en échec ou vide, puis Ctrl-C après le changement d'image.
gs go-notification-n2.sh REH_ROUGE=1
expect "GO-N2 contrôle rouge, code" "$RC" 1
dit "rouge provoqué vu" "401 attendu sans jeton, reçu 500"
retour_image "GO-N2 contrôle rouge"
for cas in echec vide; do
  gs go-notification-n2.sh REH_LOGS="$cas" REH_LOGS_DE=notification
  expect "GO-N2 docker logs en $cas, code" "$RC" 1
  dit "journal $cas jugé rouge" "journal de notification illisible ou vide"
  retour_image "GO-N2 docker logs en $cas"
done
lancer N2-interruption go-notification-n2.sh REH_LENT="tag $P-notification:avant-t1 $P-notification:latest"
attendre "le changement d'image" image_changee
kill -INT -- "-$GO_PID"
retour_en_cours
fin_lancement
expect "GO-N2 interrompu après le changement d'image, code" "$RC" 130
retour_image "GO-N2 interrompu (double Ctrl-C et HUP)"
gs go-notification-n2.sh
expect "GO-N2 rejoué, code" "$RC" 0
wait_healthy notification

# Portes (T1 encore sur api:80) : un journal illisible les ferme.
for svc in web board; do
  gs go-notification-t1.sh REH_LOGS=echec REH_LOGS_DE="$svc" DRY=1
  expect "porte avec docker logs de $svc en échec, code" "$RC" 1
  dit "porte fermée sur journal de $svc illisible" "état non conforme"
  case "$svc" in web) manque="ou journal de web illisible" ;; *) manque="lignes ERROR dans board" ;; esac
  dit "porte de $svc : manque nommé en clair" "$manque"
done

# ------------------------------------------------------------------ RB2 : bascule
bascule() { # portes puis bascule réelle
  gs go-notification-t1.sh DRY=1
  expect "bascule DRY, code" "$RC" 0
  dit "portes vertes" "DRY : portes vertes"
  t0="$(now)"
  gs go-notification-t1.sh
  expect "bascule, code" "$RC" 0
  dit "bascule confirmée" "T1 BASCULEE, contrôles à chaud verts"
  dit "rappel du .env avec le retour" "remettre NOTIFICATION_T1_UPSTREAM=api:80 dans le .env"
  log "bascule complète (portes, sauvegarde, référence, contrôles) : $(elapsed "$t0") s"
  expect "amont T1" "$(amont NOTIFICATION_T1_UPSTREAM)" notification:8080
  RETOUR="$(sed -n 's/^Retour arrière : //p' "$G" | tail -1)"
  [ -n "$RETOUR" ] || die "commande de retour arrière absente"
}
etape RB2 "bascule T1 par go-notification-t1.sh"
bascule
ARGS=(essai)
gs check-notification.sh
expect "contrôle avant tout essai, code" "$RC" 2
dit "essai exigé" "ESSAI INCOMPLET : finis l'essai et relance"
grep -qE "NON CONFORME|Retour arrière : " "$G" && ko "essai seul incomplet : retour arrière proposé" || ok "essai seul incomplet : ni NON CONFORME ni retour arrière"
ARGS=(essai)
gs check-notification.sh REH_LOGS=echec REH_LOGS_DE=notification
expect "essai incomplet et vraie erreur, code" "$RC" 1
dit "l'essai incomplet reste signalé" "essai incomplet"
dit "vraie erreur : NON CONFORME" "CONTROLE essai : NON CONFORME"
dit "vraie erreur : commande de retour" "Retour arrière : "

# ------------------------------------------------------------------ RB3 : essai simulé
essai() { # titre du tableau : les neuf gestes de l'essai réel du plan §4, par l'API
  scenario "$1"
  local n0 liste invit assign comm
  n0="$(unread)"
  liste="$(get_b /api/notifications)"
  expect "les trois plus récentes (la plus récente en haut)" "$(jq -r '[.items[0:3][].type] | join(",")' <<< "$liste")" "card_comment,card_assigned,board_invite"
  comm="$(jq -r '.items[0].id' <<< "$liste")"
  assign="$(jq -r '.items[1].id' <<< "$liste")"
  invit="$(jq -r '.items[2].id' <<< "$liste")"
  expect "marquer lue l'ajout au tableau (sans carte)" "$(code_b POST "/api/notifications/$invit/read")" 200
  expect "ouvrir le tableau" "$(code_b GET "/api/boards/$BOARD_ID")" 200
  expect "non lues après lecture" "$(unread)" $((n0 - 1))
  expect "supprimer une notification" "$(code_b DELETE "/api/notifications/$assign")" 204
  expect "A ne lit pas la notification de B" "$(curl -s -m 5 -o /dev/null -w '%{http_code}' -X POST -H @"$PRIVE/h-a" "$BASE/api/notifications/$comm/read")" 404
  expect "tout lire" "$(code_b POST /api/notifications/read-all)" 200
  liste="$(get_b /api/notifications)"
  expect "non lues après rechargement" "$(jq -r .unread <<< "$liste")" 0
  expect "éléments non lus dans la liste" "$(jq -r '[.items[] | select(.read == false)] | length' <<< "$liste")" 0
  expect "la notification supprimée ne revient pas" "$(jq -r --argjson i "$assign" '[.items[] | select(.id == $i)] | length' <<< "$liste")" 0
  SUPPRIMEE="$assign"
  GARDEE="$comm"
  ARGS=(essai)
  gs check-notification.sh
  expect "contrôle après essai, code" "$RC" 0
  dit "contrôle conforme" "CONTROLE essai : CONFORME"
}
etape RB3 "essai réel simulé par l'API, puis contrôle"
essai "Essai 1"
ARGS=(essai)
gs check-notification.sh REH_LOGS=echec REH_LOGS_DE=web
expect "contrôle avec docker logs de web en échec, code" "$RC" 1
dit "journal illisible jugé rouge" "journal de web illisible"
dit "NON CONFORME donne le retour arrière" "Retour arrière : "
ARGS=(essai)
gs check-notification.sh REH_LOGS=echec REH_LOGS_DE=notification
expect "contrôle avec docker logs de notification en échec, code" "$RC" 1
dit "journal de service illisible jugé rouge" "notification illisible"
# Ligne de journal d'api telle que Symfony l'écrit : refus d'un utilisateur (400, 409, 422 : niveau 400), puis 500.
REFUS_4XX='{"message":"Uncaught PHP Exception Reh\\HttpException: \"refus\" at Reh.php line 1","context":{},"level":400,"level_name":"ERROR","channel":"request","datetime":"reh"}'
ERREUR_500='{"message":"Uncaught PHP Exception RuntimeException: \"panne\" at Reh.php line 1","context":{},"level":500,"level_name":"CRITICAL","channel":"request","datetime":"reh"}'
ARGS=(essai)
gs check-notification.sh REH_AJOUT="$REFUS_4XX" REH_AJOUT_DE=api
expect "contrôle avec un refus 400 d'api, code" "$RC" 0
ARGS=(essai)
gs check-notification.sh REH_AJOUT="$ERREUR_500" REH_AJOUT_DE=api
expect "contrôle avec un 500 d'api, code" "$RC" 1
dit "500 d'api compté" "api (Uncaught, CRITICAL) 1"
# Ligne du journal public de web : le refus « un autre import est en cours » d'import-service, et l'import abouti.
ligne_import() { printf '10.0.0.1 - - [%s] "POST /api/import/trello HTTP/1.1" %s 69 "-" "reh" rt=%s' "$(date -u '+%d/%b/%Y:%H:%M:%S +0000')" "$1" "$2"; }
ARGS=(essai)
gs check-notification.sh REH_AJOUT="$(ligne_import 503 20.100)
$(ligne_import 201 0.200)" REH_AJOUT_DE=web
expect "contrôle avec un 503 d'import en cours suivi d'un 201, code" "$RC" 0
dit "503 d'import en cours à part" "503 « import en cours » (à part) : 1"
dit "503 retranché des 5xx" "; 5xx : 0 ;"
ARGS=(essai)
gs check-notification.sh REH_AJOUT="$(ligne_import 503 20.100)" REH_AJOUT_DE=web
expect "contrôle avec un 503 sans import abouti après lui, code" "$RC" 1
dit "import bloqué vu" "ROUGE : import bloqué"
ARGS=(t5 "$(date -u -d '1 hour ago' +%Y-%m-%dT%H:%M:%SZ 2> /dev/null || date -u -v-1H +%Y-%m-%dT%H:%M:%SZ)")
gs check-t2.sh D="$D_BOARD_DIR" REH_AJOUT="$(ligne_import 503 20.100)
$(ligne_import 201 0.200)" REH_AJOUT_DE=web
dit "check-t2 : 503 d'import en cours retranché" "5xx hors EN1 des notifications: 0"
ARGS=(t5 "$(date -u -d '1 hour ago' +%Y-%m-%dT%H:%M:%SZ 2> /dev/null || date -u -v-1H +%Y-%m-%dT%H:%M:%SZ)")
gs check-t2.sh D="$D_BOARD_DIR" REH_AJOUT="$(ligne_import 503 20.100)" REH_AJOUT_DE=web
dit "check-t2 : import bloqué non retranché" "5xx hors EN1 des notifications: 1"
dit "check-t2 : import bloqué dit" "import bloqué"
expect "répondant" "$(nombre 'Ressource introuvable\.' curl -s -m 5 "$BASE/api/notifications/sonde/amont")" 1
latence "après (notification-service)"

# ------------------------------------------------------------------ RB4 : retour arrière
etape RB4 "retour arrière par la commande affichée"
t0="$(now)"
"${GOENV[@]}" bash -c "$RETOUR" > "$OUT/logs/retour-arriere.log" 2>&1 && ok "commande de retour jouée en $(elapsed "$t0") s" || ko "commande de retour en échec"
expect "amont T1" "$(amont NOTIFICATION_T1_UPSTREAM)" api:80
expect "Symfony répond (chemin inconnu)" "$(nombre 'Ressource introuvable\.' curl -s -m 5 "$BASE/api/notifications/sonde/amont")" 0
expect "compteur servi" "$(code_b GET /api/notifications/unread-count)" 200

# ------------------------------------------------------------------ RB5 : Symfony reprend
etape RB5 "lecture et écriture par Symfony des données créées sur notification-service"
liste="$(get_b /api/notifications)"
expect "supprimée sur notification : absente chez Symfony" "$(jq -r --argjson i "$SUPPRIMEE" '[.items[] | select(.id == $i)] | length' <<< "$liste")" 0
expect "non lues vues par Symfony" "$(jq -r .unread <<< "$liste")" 0
expect "notification lue conservée" "$(jq -r --argjson i "$GARDEE" '[.items[] | select(.id == $i)] | length' <<< "$liste")" 1
scenario "Sous Symfony"
liste="$(get_b /api/notifications)"
comm="$(jq -r '.items[0].id' <<< "$liste")"
assign="$(jq -r '.items[1].id' <<< "$liste")"
invit="$(jq -r '.items[2].id' <<< "$liste")"
expect "Symfony marque lue (avec carte)" "$(code_b POST "/api/notifications/$comm/read")" 200
expect "Symfony supprime (avec carte)" "$(code_b DELETE "/api/notifications/$assign")" 204
expect "EN1 attendu au retour : marquer lue sans carte" "$(code_b POST "/api/notifications/$invit/read")" 500
SYM_LUE="$comm"
SYM_SUPPRIMEE="$assign"
SYM_SANS_CARTE="$invit"

# ------------------------------------------------------------------ RB6 : verify
etape RB6 "verify après retour (notification et board)"
"${GOENV[@]}" bash -c 'cd "$TASKORA_CHECKOUT" && docker compose --profile notification run --rm --no-deps -T -v "$1:/verify" notification --notification.verify=check --notification.verify.baseline-file=/verify/baseline.json' \
  sh "$D_NOTIF_DIR/verify-n1" > "$OUT/logs/verify-notification-rb6.log" 2>&1
expect "verify=check de notification, code" "$?" 0
log "$(grep -E '^V-N' "$OUT/logs/verify-notification-rb6.log" | tr '\n' ' ')"
ARGS=(t5 "$(date -u -d '1 hour ago' +%Y-%m-%dT%H:%M:%SZ 2> /dev/null || date -u -v-1H +%Y-%m-%dT%H:%M:%SZ)")
gs check-t2.sh D="$D_BOARD_DIR"
dit "verify=check de board" "verify=check exit=0"

# ------------------------------------------------------------------ RB7 : seconde bascule
etape RB7 "seconde bascule (après un 500 EN1 de Symfony dans l'heure), essai et contrôle"
bascule
grep -qE '; 5xx: [1-9]' "$G" && grep -qF '5xx hors EN1 des notifications: 0' "$G" && ok "le 500 EN1 est vu et ne bloque pas la porte" || ko "cas du 500 EN1 non observé"
dit "nombre exclu affiché, Symfony servant T1" "5xx EN1 exclus: 1 (Symfony sert T1)"
ARGS=(t5 "$(date -u -d '1 hour ago' +%Y-%m-%dT%H:%M:%SZ 2> /dev/null || date -u -v-1H +%Y-%m-%dT%H:%M:%SZ)")
gs check-t2.sh D="$D_BOARD_DIR"
dit "après la bascule, aucune exclusion" "5xx EN1 exclus: 0 (pas api:80, aucune exclusion)"
dit "après la bascule, le même 500 compte" "5xx hors EN1 des notifications: 1"
liste="$(get_b /api/notifications)"
expect "lue sous Symfony, présente sur notification" "$(jq -r --argjson i "$SYM_LUE" '[.items[] | select(.id == $i)] | length' <<< "$liste")" 1
expect "supprimée sous Symfony, absente" "$(jq -r --argjson i "$SYM_SUPPRIMEE" '[.items[] | select(.id == $i)] | length' <<< "$liste")" 0
expect "EN1 corrigé : la même notification sans carte se marque" "$(code_b POST "/api/notifications/$SYM_SANS_CARTE/read")" 200
essai "Essai 2"

# ------------------------------------------------------------------ RB8 : journaux, puis pannes
etape RB8 "journaux"
dc logs --no-color web api board identity notification > "$PRIVE/services.log" 2>&1 || ko "journaux des services illisibles"
expect "secrets dans les journaux" "$(grep -cFf "$PRIVE/secrets" "$PRIVE/services.log")" 0
expect "jetons dans les journaux" "$(grep -cE 'eyJ[A-Za-z0-9_-]{10,}\.eyJ' "$PRIVE/services.log")" 0
expect "adresses e-mail dans les journaux de notification et web" "$(grep -E "^(notification|web)-1 " "$PRIVE/services.log" | grep -c '@exemple\.test')" 0
expect "ERROR de notification" "$(nombre ' ERROR ' docker logs "$(cid notification)")" 0
if W="$(docker logs "$(cid web)" 2>&1)"; then
  hors_en1="$(printf '%s\n' "$W" | grep -E '" 5[0-9]{2} ' | grep -cvE '"(POST /api/notifications/[0-9]+/read|DELETE /api/notifications/[0-9]+) HTTP/[^"]*" 500 ')"
else hors_en1=illisible; fi
expect "5xx de web hors EN1" "$hors_en1" 0

etape PANNES "notification arrêtée et bascule interrompue : rien ne reste sur notification-service"
"${GOENV[@]}" bash -c "$RETOUR" > "$OUT/logs/retour-avant-pannes.log" 2>&1 || die "retour avant les pannes"
expect "amont T1 avant les pannes" "$(amont NOTIFICATION_T1_UPSTREAM)" api:80

docker stop "$(cid notification)" > /dev/null
gs go-notification-t1.sh
expect "P1 notification arrêtée avant la bascule, code" "$RC" 1
dit "P1 refus au pré-contrôle" "pré-contrôle rouge"
expect "P1 amont T1" "$(amont NOTIFICATION_T1_UPSTREAM)" api:80
docker start "$(cid notification)" > /dev/null
wait_healthy notification

fenetre() { # nom [VAR=val...] : lance la bascule et attend la commutation
  local nom=$1
  shift
  lancer "$nom" go-notification-t1.sh "$@"
  attendre "la ligne T0" grep -q '^T0=' "$G"
  attendre "la commutation" commutee
  sleep 10
}
commutee() { [ "$(amont NOTIFICATION_T1_UPSTREAM)" = notification:8080 ]; }
fin_fenetre() {
  fin_lancement
  dit "retour arrière déclenché" "== RETOUR ARRIERE"
  dit "retour confirmé" "T1 de nouveau servie par Symfony."
  expect "amont T1" "$(amont NOTIFICATION_T1_UPSTREAM)" api:80
  expect "compteur servi par Symfony" "$(code_b GET /api/notifications/unread-count)" 200
}
fenetre P2-interruption
kill -INT -- "-$GO_PID"
fin_fenetre
expect "P2 bascule interrompue (Ctrl-C), code" "$RC" 130

fenetre P4-double-interruption REH_LENT="set NOTIFICATION_T1_UPSTREAM=api:80"
kill -INT -- "-$GO_PID"
retour_en_cours
fin_fenetre
expect "P4 second Ctrl-C et fermeture du terminal pendant le retour, code" "$RC" 130

fenetre P3-arret-pendant-la-fenetre
t0="$(now)"
docker stop "$(cid notification)" > /dev/null
fin_fenetre
expect "P3 notification arrêtée pendant la fenêtre, code" "$RC" 1
log "P3 : de l'arrêt du service au retour sur Symfony : $(elapsed "$t0") s (attente de fin de fenêtre comprise)"
dit "P3 rouge vu par les contrôles" "ROUGE : "
docker start "$(cid notification)" > /dev/null
wait_healthy notification

# Retour manuel affiché par GO-N2, joué alors que T1 est routée : l'amont revient d'abord.
dc exec -T web taskora-upstream set NOTIFICATION_T1_UPSTREAM=notification:8080 > /dev/null || die "routage de T1"
"${GOENV[@]}" bash -c "$retour" > "$OUT/logs/retour-image-route.log" 2>&1 && ok "retour d'image joué avec T1 routée" || ko "retour d'image en échec"
wait_healthy notification
expect "amont T1 après le retour d'image" "$(amont NOTIFICATION_T1_UPSTREAM)" api:80
expect "image après le retour d'image" "$(image_de notification)" "$T0_IMAGE"
expect "compteur servi après le retour d'image" "$(code_b GET /api/notifications/unread-count)" 200
exit 0
