#!/bin/bash
# Répétition des bascules T1, T2, T3 puis T4 d'attachment-service sur PILE JETABLE, jamais « taskora ».
# Joue les VRAIS scripts mesures-, go- et check-attachment-t1, go- et check-attachment-t2 à t4,
# depuis une copie du dépôt : portes, retour automatique, essais, pannes (convertisseur et attachment
# arrêtés), outbox « symfony-storage » sans perte, puis retours dans l'ordre inverse.
# CI : .github/workflows/rehearsal-attachment-t24.yml. Usage : rehearsal-attachment-t24.sh s3|local
#
# Etat de départ : celui d'après le déploiement commun (toutes les images du commit joué, board sur l'adresse
# fixe, secrets posés, ATTACHMENT_T1..T4 à api:80), IDENTITY et BOARD_T1..T5 basculées. Stockage : émulateur
# S3 (s3) ou volume uploads partagé (local). Données synthétiques, secrets générés ici et jamais affichés,
# aucun .env lu. Sous Linux, date, sysctl et df (syntaxe macOS) sont remplacés par des doublures.
#
# Variables facultatives : OUT, REH_PROJECT (préfixe taskora-attach-t24-rehearsal obligatoire), REH_WEB_PORT,
# REH_API_PORT, REH_DB_PORT, KEEP=1. Code de sortie : 0 tous les critères tenus, 1 sinon.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
# shellcheck disable=SC2015 # « test && ok || ko » : ok et ko réussissent toujours
set -u -o pipefail

MODE="${1:-}"
P="${REH_PROJECT:-taskora-attach-t24-rehearsal}"
W_PORT="${REH_WEB_PORT:-19790}"
A_PORT="${REH_API_PORT:-19791}"
D_PORT="${REH_DB_PORT:-19708}"
refuse() { echo "REFUS : $*" >&2; exit 1; }
# ------------------------------------------------------------------ gardes, avant toute commande Docker
case "$MODE" in s3 | local) ;; *) refuse "usage : rehearsal-attachment-t24.sh s3|local" ;; esac
case "$P" in
  taskora-attach-t24-rehearsal | taskora-attach-t24-rehearsal-*) ;;
  *) refuse "projet « $P » : seul un projet taskora-attach-t24-rehearsal est admis (jamais « taskora »)" ;;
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
OUT="${OUT:-$(mktemp -d "${TMPDIR:-/tmp}/rehearsal-attachment-t24.XXXXXX")}"
mkdir -p "$OUT/logs" "$OUT/home" "$OUT/shims" "$OUT/prod" "$OUT/files"
chmod 700 "$OUT/home"
PRIVE="$(mktemp -d "${TMPDIR:-/tmp}/reh-att-prive.XXXXXX")" # jetons et secrets : jamais publié
: > "$OUT/journal.txt"
: > "$OUT/resultats.txt"
FAILS=0
STARTED=0
RB=RB0
RB_FAILS=0
N_LOG=0

log() { echo "$(date -u +%H:%M:%S) [$RB] $*" | tee -a "$OUT/journal.txt"; }
ok() { log "OK    $*"; }
ko() { log "ECHEC $*"; FAILS=$((FAILS + 1)); RB_FAILS=$((RB_FAILS + 1)); }
die() { ko "$* (arrêt)"; exit 1; }
expect() { if [ "$2" = "$3" ]; then ok "$1 = $2"; else ko "$1 = $2, attendu $3"; fi; }
fin_etape() { echo "$RB $([ "$RB_FAILS" = 0 ] && echo REUSSIE || echo "ECHEC ($RB_FAILS)")" >> "$OUT/resultats.txt"; }
etape() { fin_etape; RB=$1; RB_FAILS=0; shift; log "=== $*"; }

# ------------------------------------------------------------------ pile
export COMPOSE_PROJECT_NAME="$P"
unset COMPOSE_PROFILES
FICHIERS="$OUT/prod/docker-compose.yml:$OUT/prod/docker-compose.attachment-ci.yml"
if [ "$MODE" = s3 ]; then FICHIERS="$FICHIERS:$OUT/prod/docker-compose.attachment-s3.yml:$OUT/prod/docker-compose.reh.yml"
else FICHIERS="$FICHIERS:$OUT/prod/docker-compose.attachment-local.yml"; fi
FICHIERS="$FICHIERS:$OUT/prod/docker-compose.reh-rev.yml"
export COMPOSE_FILE="$FICHIERS"
export ATTACHMENT_CI_STORAGE_DRIVER="$MODE"
PROFILS=(--profile identity --profile board --profile notification --profile attachment)
dc() { (cd "$OUT/prod" && docker compose "${PROFILS[@]}" "$@"); }
cid() { echo "$P-$1-1"; }
health() { docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}healthy{{end}}' "$(cid "$1")" 2> /dev/null; }
wait_healthy() {
  end=$((SECONDS + 600))
  for svc in "$@"; do
    until [ "$(health "$svc")" = healthy ]; do
      [ "$SECONDS" -lt "$end" ] || die "$svc pas « healthy » après 10 min"
      sleep 2
    done
  done
}
amont() { local a; a="$(dc exec -T web taskora-upstream show < /dev/null)" || { echo illisible; return; }; sed -n "s/^$1=//p" <<< "$a"; }
poser() { dc exec -T web taskora-upstream set "$@" < /dev/null > /dev/null 2>&1 || ko "taskora-upstream set $*"; sleep 2; }

cleanup() {
  status=$?
  trap - EXIT INT TERM
  fin_etape
  if [ "$STARTED" = 1 ]; then
    dc logs --no-color --timestamps > "$OUT/logs/compose.log" 2>&1
    if [ "${KEEP:-0}" != 1 ]; then
      RB=RB9
      RB_FAILS=0
      log "=== nettoyage : down -v de $P"
      dc down -v --remove-orphans --rmi local > "$OUT/logs/down.log" 2>&1 || ko "down -v en échec"
      expect "conteneurs restants" "$(docker ps -aq --filter "label=com.docker.compose.project=$P" | grep -c .)" 0
      expect "volumes restants" "$(docker volume ls -q --filter "label=com.docker.compose.project=$P" | grep -c .)" 0
      fin_etape
    fi
  fi
  rm -rf "$PRIVE"
  echo "===== RESULTATS (pilote $MODE)" | tee -a "$OUT/journal.txt"
  tee -a "$OUT/journal.txt" < "$OUT/resultats.txt"
  echo "échecs : $FAILS ; journaux : $OUT" | tee -a "$OUT/journal.txt"
  [ "$status" -ne 0 ] || [ "$FAILS" = 0 ] || status=1
  exit "$status"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

# ------------------------------------------------------------------ RB0 : état d'après le déploiement commun
log "=== pile neuve $P, pilote $MODE (ports $W_PORT, $A_PORT, $D_PORT)"
[ -z "$(docker ps -aq --filter "label=com.docker.compose.project=$P")" ] || die "des conteneurs du projet $P existent déjà"
git -C "$REPO" archive HEAD | tar -x -C "$OUT/prod" || die "archive du commit"
git clone -q "$REPO" "$OUT/outils" || die "copie du dépôt"
git -C "$OUT/outils" checkout -q --detach "$(git -C "$REPO" rev-parse HEAD)" || die "copie du dépôt : commit"
# Dans la copie seulement : aucune répétition réussie au départ, pour voir les portes refuser.
for f in "$OUT"/outils/docs/reviews/*.md; do
  if grep -qE '^REPETITION_ATTACHMENT_T[1-4]=REUSSIE$' "$f"; then rm -f "$f"; fi
done
OPS="$OUT/outils/docs/ops/scripts"
log "scripts joués : commit $(git -C "$OUT/outils" rev-parse --short HEAD)"
# Révision de l'image d'attachment (A-ATT-27), que la porte de T4 exige. Tant que les mineurs 1, 2 et 4 ne
# sont pas dans le commit joué, une doublure (commit de la copie jetable « outils » seulement) porte leurs
# repères ; dès leur fusion, la vraie révision est jouée.
att24_mineurs() { bash -c 'N=4; . "$1/commun-attachment-t24.sh" && att24_mineurs_presents "$2"' sh "$OPS" "$1"; }
REV="$(git -C "$OUT/outils" rev-parse HEAD)"
SANS_MINEURS="$(git -C "$OUT/outils" rev-list --max-parents=0 HEAD | head -n 1)"
if att24_mineurs "$REV" > /dev/null 2>&1; then log "révision jouée : $REV, mineurs de T4 présents"
else
  J="$OUT/outils/services/attachment-service/src"
  mkdir -p "$J/test/java/com/taskora/attachment/adapter/out/storage"
  echo '// doublure de répétition' >> "$J/test/java/com/taskora/attachment/adapter/out/storage/LocalObjectStorageSymlinkTest.java"
  echo '// attenteMax (doublure de répétition)' >> "$J/main/java/com/taskora/attachment/application/port/out/ThumbnailGeneratorPort.java"
  echo '// ImageHeaderProbe (doublure de répétition)' >> "$J/main/java/com/taskora/attachment/application/service/EnsureThumbnailService.java"
  git -C "$OUT/outils" add services/attachment-service/src || die "doublure des mineurs"
  git -C "$OUT/outils" -c user.name=repetition -c user.email=reh@exemple.test commit -qm "doublure des mineurs de T4" || die "doublure des mineurs"
  REV="$(git -C "$OUT/outils" rev-parse HEAD)"
  log "DOUBLURE : mineurs de T4 absents du commit joué ; révision factice $REV dans la copie des outils"
fi
# Argument de construction d'A-ATT-27 ; l'étiquette est posée en plus tant que le Dockerfile ne le lit pas.
{
  printf 'services:\n  attachment:\n    build:\n      args:\n        SOURCE_REVISION: %s\n' "$REV"
  [ "$(grep -c SOURCE_REVISION "$OUT/prod/services/attachment-service/Dockerfile")" != 0 ] ||
    printf '      labels:\n        org.opencontainers.image.revision: %s\n' "$REV"
} > "$OUT/prod/docker-compose.reh-rev.yml"
# Stockage S3 : le réseau de sortie du pilote s3 existe mais ne mène nulle part.
printf 'networks:\n  storage_egress:\n    internal: true\n' > "$OUT/prod/docker-compose.reh.yml"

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
  chmod +x "$OUT/shims/date" "$OUT/shims/sysctl" "$OUT/shims/df"
fi
# Doublure de panne devant docker, pour les scripts de go seulement : sans REH_AJOUT, appel tel quel. La ligne
# n'est ajoutée qu'une fois la commutation faite (REH_APRES : fichier du T0), jamais aux portes. REH_AJOUT_DE :
# service visé (web par défaut). REH_DATE : instant de la ligne, ajoutée seulement si « --since » ne le dépasse pas.
printf '#!/bin/bash\nREEL=%q\n' "$(command -v docker)" > "$OUT/shims/docker"
cat >> "$OUT/shims/docker" << 'EOF'
# REH_ECARTE : ligne vue seulement par la lecture bornée des deux côtés (« --until ») du journal de web.
if [ -n "${REH_ECARTE:-}" ] && [ "${1:-}" = logs ] && [[ "$*" == *--until*-web-1 ]]; then
  "$REEL" "$@"
  rc=$?
  printf '%s\n' "$REH_ECARTE"
  exit "$rc"
fi
if [ -n "${REH_AJOUT:-}" ] && [ -f "${REH_APRES:-/inexistant}" ] && [ "${1:-}" = logs ]; then
  case "${!#}" in
    *-"${REH_AJOUT_DE:-web}"-1)
      if [ -n "${REH_DATE:-}" ] && [[ "${3:-}" > "$REH_DATE" ]]; then exec "$REEL" "$@"; fi
      "$REEL" "$@"
      rc=$?
      printf '%s\n' "$REH_AJOUT"
      exit "$rc"
      ;;
  esac
fi
if [ -n "${REH_REVISION:-}" ] && [ "${1:-}" = image ] && [ "${2:-}" = inspect ]; then
  case "$*" in *image.revision*) echo "$REH_REVISION"; exit 0 ;; esac
fi
exec "$REEL" "$@"
EOF
chmod +x "$OUT/shims/docker"
for n in APP_SECRET JWT_PASSPHRASE INTERNAL_API_SECRET INTERNAL_SECRET_IDENTITY_TO_BOARD INTERNAL_SECRET_BOARD_TO_SYMFONY \
  INTERNAL_SECRET_BOARD_TO_ATTACHMENT INTERNAL_SECRET_BOARD_TO_NOTIFICATION DB_PASSWORD DB_ROOT_PASSWORD \
  IDENTITY_DB_PASSWORD BOARD_DB_PASSWORD ATTACHMENT_DB_PASSWORD NOTIFICATION_DB_PASSWORD; do
  export "$n=$(openssl rand -hex 32)"
  [ -z "${GITHUB_ACTIONS:-}" ] || echo "::add-mask::${!n}"
done
export WEB_PORT="$W_PORT" API_PORT="$A_PORT" DB_PORT="$D_PORT" WEB_BIND=127.0.0.1 API_BIND=127.0.0.1 DB_BIND=127.0.0.1
export BOARD_GRANT_COMMENT_FILES=on STORAGE_INTERNAL_URL=http://web:8088
export TASKORA_PROJECT="$P" TASKORA_CHECKOUT="$OUT/prod" TASKORA_URL="http://127.0.0.1:$W_PORT"
export PRECONTROLE_MIN_H=0 ATT_MARGE=0 ATT24_CHAUD_S=5
export IMPORT_ATTENTE_S=2 # attente d'un import en cours, bornée court en répétition
BASE="$TASKORA_URL"
GOENV=(env HOME="$OUT/home" DOCKER_CONFIG="${DOCKER_CONFIG:-$HOME/.docker}" PATH="$OUT/shims:$PATH")
D_ATT="$OUT/home/taskora-backups/bascule-attachment"
D_BOARD="$OUT/home/taskora-backups/bascule-board-2026-12"
mkdir -p "$D_ATT" "$D_BOARD"
chmod 700 "$D_ATT" "$D_BOARD"

# gs SCRIPT ARGS... (variables d'environnement par GS_ENV) : sortie dans $G, code dans $RC.
GS_ENV=()
gs() {
  local script=$1
  shift
  N_LOG=$((N_LOG + 1))
  G="$OUT/logs/$(printf '%02d' "$N_LOG")-${script%.sh}.log"
  "${GOENV[@]}" ${GS_ENV[@]+"${GS_ENV[@]}"} bash "$OPS/$script" "$@" > "$G" 2>&1 < /dev/null
  RC=$?
  GS_ENV=()
  echo "----- $script $* (code $RC) : $(basename "$G")" >> "$OUT/journal.txt"
  sed 's/^/    | /' "$G"
}
dit() { grep -qF -- "$2" "$G" && ok "$1" || ko "$1 : « $2 » absent de $(basename "$G")"; }
refus() { expect "$1, code" "$RC" 1; dit "$1" "$2"; }

dc build > "$OUT/logs/build.log" 2>&1 || { tail -40 "$OUT/logs/build.log"; die "construction des images"; }
ok "images du commit construites"
STARTED=1
dc up -d --no-build database api converter web identity board notification s3 attachment > "$OUT/logs/up.log" 2>&1 || { tail -30 "$OUT/logs/up.log"; die "up -d"; }
wait_healthy database api converter identity board notification attachment
poser IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 \
  BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board \
  NOTIFICATION_T1_UPSTREAM=notification:8080
end=$((SECONDS + 300))
until [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE/api/health")" = 200 ]; do
  [ "$SECONDS" -lt "$end" ] || die "web ne répond pas"
  sleep 2
done
for k in 1 2 3 4; do expect "ATTACHMENT_T${k}_UPSTREAM au départ" "$(amont "ATTACHMENT_T${k}_UPSTREAM")" api:80; done

# ------------------------------------------------------------------ fichiers et compte de recette
CORPUS="$OUT/outils/services/attachment-service/src/test/resources/corpus"
cp "$CORPUS/document.docx" "$CORPUS/pdf-minimal.pdf" "$OUT/files/" || die "corpus"
python3 -I - "$OUT/files/grande.png" << 'EOF' || die "image de recette"
import struct, sys, zlib
w, h = 1200, 900
def bloc(t, d): return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d))
lignes = b"".join(b"\0" + bytes((x * 7 + y * 3) % 256 for x in range(w * 3)) for y in range(h))
open(sys.argv[1], "wb").write(b"\x89PNG\r\n\x1a\n" + bloc(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0))
                              + bloc(b"IDAT", zlib.compress(lignes)) + bloc(b"IEND", b""))
EOF
(umask 077; echo "Authorization: Bearer $(curl -fsS -m 30 -H 'Content-Type: application/json' \
  --data "$(jq -nc --arg p "reh-$(openssl rand -hex 16)" '{name:"Alice",email:"alice-att@exemple.test",password:$p}')" \
  "$BASE/api/auth/register" | jq -r .token)" > "$PRIVE/h")
password="reh-$(openssl rand -hex 16)"
(umask 077; echo "Authorization: Bearer $(curl -fsS -m 30 -H 'Content-Type: application/json' \
  --data "$(jq -nc --arg p "$password" '{name:"Bob",email:"bob-att@exemple.test",password:$p}')" \
  "$BASE/api/auth/register" | jq -r .token)" > "$PRIVE/h2")
# Les gestes se présentent en navigateur : les contrôles d'essai écartent les requêtes « curl » des scripts.
UA="Mozilla/5.0 (repetition)"
api() { curl -fsS -m 60 -A "$UA" -H @"$PRIVE/h" "$@"; }
code() { curl -s -m 60 -o /dev/null -w '%{http_code}' -A "$UA" -H @"$PRIVE/h" "$@"; }
json() { api -H 'Content-Type: application/json' --data "$2" "$BASE$1"; }
BOARD_ID="$(json /api/boards '{"title":"Recette"}' | jq -er .id)" || die "tableau"
LIST_ID="$(json "/api/boards/$BOARD_ID/lists" '{"title":"Liste"}' | jq -er .id)" || die "liste"
carte() { json "/api/lists/$LIST_ID/cards" "{\"title\":\"$1\"}" | jq -er .id; }
CARD="$(carte Recette)" || die "carte"
joindre() { api -F "file=@$OUT/files/$2" "$BASE/api/cards/$1/attachments"; } # joindre CARTE FICHIER : JSON
ouvrir() { code "$BASE$1"; } # ouvrir /uploads/...
affiche() { case "$2" in 200 | 302) ok "$1 = $2" ;; *) ko "$1 = $2, attendu 200 ou 302" ;; esac; }
couvrir() { code -X PATCH -H 'Content-Type: application/json' --data "{\"coverAttachmentId\":$2}" "$BASE/api/cards/$1"; }
# objet /uploads/<clé> : code après redirection, depuis le réseau de la pile (200 ou 206 présent, 404 absent).
objet() { dc exec -T web curl -s -m 20 -o /dev/null -w '%{http_code}' -L --max-redirs 3 -r 0-0 "http://127.0.0.1$1" < /dev/null; }
present() { case "$(objet "$2")" in 200 | 206) ok "$1 : objet présent" ;; *) ko "$1 : objet absent ou illisible" ;; esac; }
absent() { expect "$1 : objet supprimé" "$(objet "$2")" 404; }
storage_outbox() { dc exec -T database sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -uroot -N -B -e "$1"' sh \
  "select concat(coalesce(sum(status='PENDING'),0),' ',coalesce(sum(status='FAILED'),0)) from board.outbox_message where destination='symfony-storage'" < /dev/null; }
outbox_vide() { # outbox_vide LIBELLE : PENDING = 0 et FAILED = 0 en 6 min au plus
  local end=$((SECONDS + 360)) c
  while :; do
    c="$(storage_outbox)"
    [ "$c" = "0 0" ] && break
    [ "${c#* }" = 0 ] && [ "$SECONDS" -lt "$end" ] || break
    sleep 5
  done
  expect "$1 : outbox symfony-storage (PENDING FAILED)" "$c" "0 0"
}

# Référence verify de board, exigée par check-t2.sh (porte « tranches précédentes »).
"${GOENV[@]}" D="$D_BOARD" bash -c '. "$1/session.sh" && verify_baseline t5' sh "$OPS" > "$OUT/logs/board-baseline.log" 2>&1
grep -qx 'exit=0' "$OUT/logs/board-baseline.log" && [ -s "$D_BOARD/verify-t5/baseline.json" ] && ok "référence verify de board" || { tail -20 "$OUT/logs/board-baseline.log"; die "référence verify de board"; }

# Données écrites par Symfony avant toute bascule.
AVANT="$(joindre "$CARD" grande.png)" || die "pièce jointe par Symfony"
AVANT_URL="$(jq -r .url <<< "$AVANT")"
AVANT_ID="$(jq -r .id <<< "$AVANT")"

# ------------------------------------------------------------------ essais (gestes du plan, par l'API)
essai_t2() {
  local img pdf doc
  img="$(joindre "$CARD" grande.png)" && pdf="$(joindre "$CARD" pdf-minimal.pdf)" && doc="$(joindre "$CARD" document.docx)" || { ko "T2 : envois"; return; }
  ok "T2 : trois envois"
  T2_IMG="$(jq -r .url <<< "$img")"
  T2_IMG_ID="$(jq -r .id <<< "$img")"
  T2_THUMB="$(jq -r .thumbUrl <<< "$img")"
  T2_DOC="$(jq -r .url <<< "$doc")"
  T2_DOC_ID="$(jq -r .id <<< "$doc")"
  affiche "T2 : aperçu d'image" "$(ouvrir "$T2_IMG")"
  affiche "T2 : aperçu de PDF" "$(ouvrir "$(jq -r .url <<< "$pdf")")"
  expect "T2 : suppression du PDF" "$(code -X DELETE "$BASE/api/attachments/$(jq -r .id <<< "$pdf")")" 204
  # Un PATCH de carte sans rapport n'est pas une couverture.
  expect "T2 : titre de la carte modifié" "$(code -X PATCH -H 'Content-Type: application/json' --data '{"title":"Recette 2"}' "$BASE/api/cards/$CARD")" 200
  gs check-attachment-t2.sh essai
  expect "T2 : sans couverture, essai incomplet" "$RC" 2
  dit "T2 : couverture encore demandée" "essai incomplet : couverture"
  expect "T2 : couverture" "$(couvrir "$CARD" "$T2_IMG_ID")" 200
}
essai_t3() {
  local img pdf doc r
  img="$(joindre "$CARD" grande.png)" && pdf="$(joindre "$CARD" pdf-minimal.pdf)" && doc="$(joindre "$CARD" document.docx)" || { ko "T3 : envois"; return; }
  r="$(api "$BASE/api/attachments/$(jq -r .id <<< "$doc")/preview")" || { ko "T3 : aperçu du document"; return; }
  T3_APERCU="$(jq -r .url <<< "$r")"
  ok "T3 : aperçu du document"
  affiche "T3 : PDF converti affiché" "$(ouvrir "$T3_APERCU")"
  affiche "T3 : aperçu d'image" "$(ouvrir "$(jq -r .url <<< "$img")")"
  affiche "T3 : aperçu de PDF" "$(ouvrir "$(jq -r .url <<< "$pdf")")"
  expect "T3 : suppression du document" "$(code -X DELETE "$BASE/api/attachments/$(jq -r .id <<< "$doc")")" 204
  # Aperçu d'un document conservé : il doit survivre aux retours arrière.
  T3_APERCU="$(api "$BASE/api/attachments/$T2_DOC_ID/preview" | jq -er .url)" || ko "T3 : aperçu du document de T2"
}
# Commentaire avec une image collée : envoi (/api/uploads) puis commentaire qui la cite. Pose PIECE_URL et PIECE_ID.
commentaire() {
  local u r
  u="$(api -F "file=@$OUT/files/grande.png" "$BASE/api/uploads" | jq -er .url)" || return 1
  r="$(json "/api/cards/$1/comments" "$(jq -nc --arg u "$u" '{content:("<p><a href=\"" + $u + "\">image</a></p>")}')")" || return 1
  PIECE_URL="$(jq -er '.attachments[0].url' <<< "$r")" && PIECE_ID="$(jq -er '.attachments[0].id' <<< "$r")"
}
supprimer_carte() { # corbeille puis suppression définitive
  expect "$2 : carte à la corbeille" "$(code -X DELETE "$BASE/api/cards/$1")" 204
  expect "$2 : suppression définitive" "$(code -X DELETE "$BASE/api/trash/cards/$1")" 204
}
essai_t4() {
  local c
  c="$(carte "Essai T4")" || { ko "T4 : carte"; return; }
  commentaire "$c" || { ko "T4 : commentaire avec image"; return; }
  ok "T4 : commentaire avec image collée"
  expect "T4 : couverture" "$(couvrir "$c" "$PIECE_ID")" 200
  present "T4 : image du commentaire" "$PIECE_URL"
  supprimer_carte "$c" T4
  outbox_vide "T4"
  absent "T4 : image du commentaire" "$PIECE_URL"
}

# basculer N : script de go, puis contrôle d'essai incomplet, essai, contrôle conforme.
basculer() {
  local n=$1
  GS_ENV=(SANS_REPETITION=1)
  gs "go-attachment-t$n.sh"
  expect "T$n : bascule, code" "$RC" 0
  dit "T$n basculée" "T$n BASCULEE, contrôles à chaud verts"
  expect "ATTACHMENT_T${n}_UPSTREAM" "$(amont "ATTACHMENT_T${n}_UPSTREAM")" attachment:8080
  [ "$RC" = 0 ] || die "T$n non basculée"
}
essayer() {
  local n=$1
  gs "check-attachment-t$n.sh" essai
  expect "T$n : contrôle avant l'essai (essai incomplet)" "$RC" 2
  "essai_t$n"
  gs "check-attachment-t$n.sh" essai
  expect "T$n : contrôle après l'essai" "$RC" 0
}

# ------------------------------------------------------------------ RB1 : T1
etape RB1 "T1 par ses scripts ; portes de T2 et T3"
expect "retour automatique posé avant les sondes (T2 à T4)" "$(awk '/^att24_basculer\(\)/{f=1} f && /^  att_proteger /{p=NR} f && /^  sonde_start /{s=NR} END{print (p && s && p < s) ? "oui" : "non"}' "$OPS/commun-attachment-t24.sh")" oui
gs go-attachment-t2.sh
refus "porte T2 sans T1 basculée" "amont attendu absent : ATTACHMENT_T1_UPSTREAM=attachment:8080"
gs mesures-attachment-t1.sh
expect "mesures de T1, code" "$RC" 0
# Échauffement de la JVM avant la mesure de latence de la bascule (runner partagé).
dc exec -T web sh -c 'i=0; while [ $i -lt 500 ]; do curl -s -o /dev/null -m 5 "http://attachment:8080$0"; i=$((i+1)); done' "$AVANT_URL" < /dev/null
GS_ENV=(SANS_REPETITION=1)
gs go-attachment-t1.sh
expect "T1 : bascule par son script, code" "$RC" 0
if [ "$RC" != 0 ]; then
  # L'échec reste compté : T1 est commutée à la main pour que T2 à T4 soient tout de même éprouvées.
  log "T1 commutée directement après l'échec de son script"
  date -u +%Y-%m-%dT%H:%M:%SZ > "$D_ATT/at1-T0.txt"
  poser ATTACHMENT_T1_UPSTREAM=attachment:8080
fi
expect "ATTACHMENT_T1_UPSTREAM" "$(amont ATTACHMENT_T1_UPSTREAM)" attachment:8080
gs go-attachment-t2.sh
refus "porte T2 sans essai de T1" "T1 non conforme"
affiche "T1 : image écrite par Symfony, servie par attachment" "$(ouvrir "$AVANT_URL")"
expect "T1 : aperçu d'un fichier" "$(code "$BASE/api/attachments/$AVANT_ID/content")" 200
affiche "T1 : téléchargement" "$(ouvrir "$AVANT_URL?download=1")"
expect "T1 : contenu refusé à un non-membre" "$(curl -s -m 30 -o /dev/null -w '%{http_code}' -A "$UA" -H @"$PRIVE/h2" "$BASE/api/attachments/$AVANT_ID/content")" 404
gs check-attachment-t1.sh essai
expect "T1 : contrôle après l'essai" "$RC" 0
# Ligne du journal public de web : le refus « un autre import est en cours » d'import-service, et l'import abouti.
ligne_import() { printf '10.0.0.1 - - [%s] "POST /api/import/trello HTTP/1.1" %s 69 "-" "reh" rt=%s' "$(date -u '+%d/%b/%Y:%H:%M:%S +0000')" "$1" "$2"; }
PANNE500='10.0.0.1 - - [panne] "GET /api/me HTTP/1.1" 500 0 "-" "-" rt=0'
GS_ENV=(REH_APRES="$D_ATT/at1-T0.txt" REH_AJOUT="$PANNE500")
gs check-attachment-t1.sh chaud
expect "contrôle de T1 rouge, code" "$RC" 1
gs go-attachment-t2.sh
refus "porte T2 : marque de T1 effacée par un contrôle rouge" "T1 non conforme"
gs check-attachment-t1.sh essai
expect "T1 : contrôle d'essai à nouveau conforme" "$RC" 0
GS_ENV=(SANS_REPETITION=1 REH_APRES="$D_ATT/at1-T0.txt" REH_AJOUT="$PANNE500")
gs go-attachment-t2.sh
refus "porte T2 : contrôle de T1 relancé rouge" "contrôle de T1 relancé non conforme"
gs check-attachment-t1.sh essai
expect "T1 : contrôle d'essai à nouveau conforme" "$RC" 0
GS_ENV=(DRY=1 REH_APRES="$D_ATT/at1-T0.txt" REH_AJOUT="$PANNE500")
gs go-attachment-t2.sh
refus "porte T2 en DRY=1 : contrôle de T1 relancé aussi" "contrôle de T1 relancé non conforme"
gs check-attachment-t1.sh essai
expect "T1 : contrôle d'essai à nouveau conforme" "$RC" 0
# La porte relit T1 depuis l'instant jusqu'où l'opérateur a acquitté (ici la bascule : essai sans instant). Un
# 5xx daté d'après, jamais acquitté, reste rouge même sorti de la dernière heure (fenêtre réduite ici à 1 s).
expect "instant acquitté : la bascule" "$(cat "$D_ATT/at1-acquitte.txt" 2> /dev/null)" "$(cat "$D_ATT/at1-T0.txt")"
sleep 3
GS_ENV=(ATT_T1_FENETRE_S=1 REH_APRES="$D_ATT/at1-T0.txt" REH_DATE="$(cat "$D_ATT/at1-T0.txt")" REH_AJOUT="$PANNE500")
gs go-attachment-t2.sh
refus "porte T2 : un 5xx ancien jamais acquitté reste rouge" "contrôle de T1 relancé non conforme"
# Marque effacée par un rouge : un essai refait après le 5xx consigné, contrôlé depuis cet instant, la repose.
TARD="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
sleep 2
affiche "T1 : image, essai refait" "$(ouvrir "$AVANT_URL")"
expect "T1 : aperçu, essai refait" "$(code "$BASE/api/attachments/$AVANT_ID/content")" 200
affiche "T1 : téléchargement, essai refait" "$(ouvrir "$AVANT_URL?download=1")"
expect "T1 : non-membre, essai refait" "$(curl -s -m 30 -o /dev/null -w '%{http_code}' -A "$UA" -H @"$PRIVE/h2" "$BASE/api/attachments/$AVANT_ID/content")" 404
rm -f "$D_ATT/at1-conforme.txt"
GS_ENV=(REH_ECARTE="$PANNE500")
gs check-attachment-t1.sh essai "$TARD"
expect "essai de T1 contrôlé depuis un instant postérieur, code" "$RC" 0
expect "la marque porte la bascule de T1" "$(cat "$D_ATT/at1-conforme.txt" 2> /dev/null)" "$(cat "$D_ATT/at1-T0.txt")"
expect "instant acquitté : celui donné à essai" "$(cat "$D_ATT/at1-acquitte.txt" 2> /dev/null)" "$TARD"
expect "5xx écarté de T1 consigné" "$(grep -c 'GET /api/me 500' "$D_ATT/at1-ecartes.txt" 2> /dev/null)" 1
GS_ENV=(REH_APRES="$D_ATT/at1-T0.txt" REH_DATE="$(cat "$D_ATT/at1-T0.txt")" REH_AJOUT="$PANNE500")
gs go-attachment-t2.sh
refus "porte T2 : un 5xx antérieur à l'instant acquitté ne bloque pas (arrêt à la porte suivante)" "aucun compte rendu de répétition de T2"
dit "contrôle de T1 relu depuis l'instant acquitté" "contrôle de T1 relancé (depuis $TARD)"
dit "contrôle de T1 relancé conforme" "CONTROLE chaud : CONFORME"
gs go-attachment-t2.sh
refus "porte T2 sans répétition" "aucun compte rendu de répétition de T2"
gs go-attachment-t3.sh
refus "porte T3 avant T2" "amont attendu absent : ATTACHMENT_T2_UPSTREAM=attachment:8080"

# ------------------------------------------------------------------ RB2 : T2
etape RB2 "T2 : retour automatique sur un 500, puis bascule et essai"
# Protection des sondes, par une vraie interruption : SIGINT au groupe du script dès la première sonde lancée
# (BASH_ENV : « echo » envoie le signal en annonçant cette sonde). Aucune sonde ne doit survivre.
cat > "$OUT/shims/interrompre.sh" << 'EOF'
echo() {
  builtin echo "$@"
  case "${1:-}" in "sonde 1 : "*) kill -INT -- "-$$" ;; esac
}
EOF
G="$OUT/logs/interruption-sondes-t2.log"
"${GOENV[@]}" SANS_REPETITION=1 BASH_ENV="$OUT/shims/interrompre.sh" \
  perl -e 'use POSIX qw(setsid); setsid(); $SIG{INT} = "DEFAULT"; exec @ARGV or die' bash "$OPS/go-attachment-t2.sh" > "$G" 2>&1 < /dev/null &
SONDE_PID=$!
wait "$SONDE_PID"
RC=$?
sed 's/^/    | /' "$G"
expect "interruption sous sondes, code" "$RC" 130
dit "interruption pendant le lancement des sondes" "sonde 1 : "
expect "interruption sous sondes : aucune commutation" "$([ -f "$D_ATT/at2-T0.txt" ] && echo commutee || echo non)" non
expect "ATTACHMENT_T2_UPSTREAM après l'interruption" "$(amont ATTACHMENT_T2_UPSTREAM)" api:80
sleep 2
avant="$(cat "$D_ATT"/sonde-at2-*.log | wc -l | tr -d ' ')"
sleep 3
expect "sondes arrêtées par l'interruption (lignes écrites)" "$(cat "$D_ATT"/sonde-at2-*.log | wc -l | tr -d ' ')" "$avant"
kill -TERM -- "-$SONDE_PID" 2> /dev/null # sondes orphelines, si la protection manquait
GS_ENV=(SANS_REPETITION=1 REH_APRES="$D_ATT/at2-T0.txt" REH_AJOUT='10.0.0.1 - - [panne] "GET /api/me HTTP/1.1" 500 0 "-" "-" rt=0')
gs go-attachment-t2.sh
expect "T2 : bascule avec un 500 au journal, code" "$RC" 1
dit "T2 : retour automatique" "ATTACHMENT_T2_UPSTREAM de nouveau sur Symfony."
expect "ATTACHMENT_T2_UPSTREAM après le retour" "$(amont ATTACHMENT_T2_UPSTREAM)" api:80
basculer 2
essayer 2
GS_ENV=(REH_APRES="$D_ATT/at2-T0.txt" REH_AJOUT="$PANNE500")
gs check-attachment-t1.sh chaud
expect "contrôle de T1 rouge avec T2 routée, code" "$RC" 1
dit "retour : ordre annoncé" "Ramener d'abord les tranches : T2"
[ "$(grep -nE 'set ATTACHMENT_T[12]_UPSTREAM=api:80' "$G" | sed 's/.*set //' | tr '\n' ' ')" = "ATTACHMENT_T2_UPSTREAM=api:80 ATTACHMENT_T1_UPSTREAM=api:80 " ] &&
  ok "retour : T2 avant T1" || ko "retour : ordre des commandes"
GS_ENV=(REH_APRES="$D_ATT/at2-T0.txt" REH_AJOUT="$PANNE500")
gs check-attachment-t2.sh chaud
expect "contrôle de T2 rouge, code" "$RC" 1
GS_ENV=(SANS_REPETITION=1)
gs go-attachment-t3.sh
refus "porte T3 : marque de T2 effacée par un contrôle rouge" "T2 non conforme"
gs check-attachment-t2.sh essai
expect "T2 : contrôle d'essai à nouveau conforme" "$RC" 0
# Ligne de journal d'api telle que Symfony l'écrit : refus d'un utilisateur (400, 409, 422 : niveau 400), puis 500.
REFUS_4XX='{"message":"Uncaught PHP Exception Reh\\HttpException: \"refus\" at Reh.php line 1","context":{},"level":400,"level_name":"ERROR","channel":"request","datetime":"reh"}'
ERREUR_500='{"message":"Uncaught PHP Exception RuntimeException: \"panne\" at Reh.php line 1","context":{},"level":500,"level_name":"CRITICAL","channel":"request","datetime":"reh"}'
GS_ENV=(REH_APRES="$D_ATT/at2-T0.txt" REH_AJOUT_DE=api REH_AJOUT="$REFUS_4XX")
gs check-attachment-t2.sh chaud
expect "contrôle de T2 avec un refus 400 d'api, code" "$RC" 0
GS_ENV=(REH_APRES="$D_ATT/at2-T0.txt" REH_AJOUT_DE=api REH_AJOUT="$ERREUR_500")
gs check-attachment-t2.sh chaud
expect "contrôle de T2 avec un 500 d'api, code" "$RC" 1
dit "500 d'api compté" "api 1"
gs check-attachment-t2.sh essai
expect "T2 : contrôle d'essai à nouveau conforme" "$RC" 0
# Essai refait après un 5xx consigné, contrôlé depuis un instant postérieur : la marque porte la bascule.
sleep 2
TARD2="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
sleep 2
img="$(joindre "$CARD" grande.png)" && pdf="$(joindre "$CARD" pdf-minimal.pdf)" && joindre "$CARD" document.docx > /dev/null || die "T2 : envois de l'essai refait"
affiche "T2 : aperçu d'image, essai refait" "$(ouvrir "$(jq -r .url <<< "$img")")"
affiche "T2 : aperçu de PDF, essai refait" "$(ouvrir "$(jq -r .url <<< "$pdf")")"
expect "T2 : suppression, essai refait" "$(code -X DELETE "$BASE/api/attachments/$(jq -r .id <<< "$pdf")")" 204
expect "T2 : couverture, essai refait" "$(couvrir "$CARD" "$(jq -r .id <<< "$img")")" 200
rm -f "$D_ATT/at2-conforme.txt"
GS_ENV=(REH_ECARTE="$PANNE500")
gs check-attachment-t2.sh essai "$TARD2"
expect "T2 : essai contrôlé depuis un instant postérieur, code" "$RC" 0
expect "la marque porte la bascule de T2" "$(cat "$D_ATT/at2-conforme.txt" 2> /dev/null)" "$(cat "$D_ATT/at2-T0.txt")"
expect "5xx écarté de T2 consigné" "$(grep -c 'GET /api/me 500' "$D_ATT/at2-ecartes.txt" 2> /dev/null)" 1
# 503 « import en cours » : retranché, sauf import bloqué.
GS_ENV=(REH_APRES="$D_ATT/at2-T0.txt" REH_AJOUT="$(ligne_import 503 20.100)
$(ligne_import 201 0.200)")
gs check-attachment-t2.sh chaud
expect "T2 : 503 d'import en cours suivi d'un 201, code" "$RC" 0
dit "T2 : 503 à part" "503 « import en cours » (à part) : 1"
GS_ENV=(REH_APRES="$D_ATT/at2-T0.txt" REH_AJOUT="$(ligne_import 503 20.100)")
gs check-attachment-t2.sh chaud
expect "T2 : 503 sans import abouti après lui, code" "$RC" 1
dit "T2 : import bloqué vu" "ROUGE : import bloqué"
gs check-attachment-t2.sh essai
expect "T2 : contrôle d'essai à nouveau conforme" "$RC" 0

# ------------------------------------------------------------------ RB3 : T3
etape RB3 "T3 : bascule, essai, convertisseur arrêté, retour et nouvelle bascule"
basculer 3
apercu502() { echo "10.0.0.1 - - [panne] \"GET /api/attachments/$1/preview HTTP/1.1\" 502 90 \"-\" \"Mozilla\" rt=1"; }
apercu200() { echo "10.0.0.1 - - [panne] \"GET /api/attachments/$1/preview HTTP/1.1\" 200 90 \"-\" \"Mozilla\" rt=1"; }
GS_ENV=(REH_APRES="$D_ATT/at3-T0.txt" REH_AJOUT="$(apercu200 999997; apercu502 999999)")
gs check-attachment-t3.sh chaud
expect "aucun aperçu réussi après le 502, contrôle" "$RC" 1
GS_ENV=(REH_APRES="$D_ATT/at3-T0.txt" REH_AJOUT="$(apercu502 999998; apercu502 999999; apercu200 999997)")
gs check-attachment-t3.sh chaud
expect "deux documents en 502 puis un aperçu réussi, contrôle" "$RC" 0
GS_ENV=(REH_APRES="$D_ATT/at3-T0.txt" REH_AJOUT="$(apercu502 999999; apercu200 999997)")
gs check-attachment-t3.sh chaud
expect "un document non convertible (502), contrôle" "$RC" 0
dit "502 d'aperçu signalé" "à signaler : 1 réponse(s) 502 d'aperçu"
GS_ENV=(REH_APRES="$D_ATT/at3-T0.txt" REH_AJOUT="$(apercu502 999998; apercu502 999999)")
gs check-attachment-t3.sh chaud
expect "deux documents en 502 sans aucun aperçu réussi, contrôle" "$RC" 1
essayer 3
panne_doc="$(joindre "$CARD" document.docx | jq -er .id)" || die "document de la panne"
dc stop converter > /dev/null 2>&1 || ko "arrêt du convertisseur"
expect "aperçu, convertisseur arrêté" "$(code "$BASE/api/attachments/$panne_doc/preview")" 502
expect "envoi, convertisseur arrêté" "$(code -F "file=@$OUT/files/pdf-minimal.pdf" "$BASE/api/cards/$CARD/attachments")" 201
gs check-attachment-t3.sh chaud
expect "contrôle avec le convertisseur arrêté" "$RC" 1
dit "le contrôle voit les 5xx" "réponses 5xx"
poser ATTACHMENT_T3_UPSTREAM=api:80
expect "après retour de T3, document pas encore converti, convertisseur toujours arrêté" "$(code "$BASE/api/attachments/$panne_doc/preview")" 502
sleep 3 # les 5xx de la panne doivent précéder la seconde de la relance (début de la fenêtre jugée)
dc start converter > /dev/null 2>&1 || ko "relance du convertisseur"
wait_healthy converter
sleep 3
expect "après retour de T3, convertisseur relancé : Symfony convertit" "$(code "$BASE/api/attachments/$panne_doc/preview")" 200
basculer 3
essayer 3

# ------------------------------------------------------------------ RB4 : T4 (portes)
etape RB4 "T4 : portes, bascule et essai"
porte_revision() { # porte_revision REVISION LIBELLE TEXTE
  GS_ENV=(SANS_REPETITION=1 REH_REVISION="$1")
  gs go-attachment-t4.sh
  refus "$2" "$3"
  expect "$2 : T4 reste sur Symfony" "$(amont ATTACHMENT_T4_UPSTREAM)" api:80
}
porte_revision unknown "porte T4, image sans révision" "image attachment sans révision"
porte_revision 0000000000000000000000000000000000000000 "porte T4, révision inconnue" "inconnue du dépôt"
porte_revision "$SANS_MINEURS" "porte T4 sans les mineurs" "mineurs 1, 2 et 4 de T4 absents"
rapport() { printf 'REPETITION_ATTACHMENT_T4=REUSSIE\nREPETITION_ATTACHMENT_T4_COMMIT=%s\n' "$1" > "$OUT/outils/docs/reviews/0000-00-00-repetition-attachment-reh.md"; }
rapport "$SANS_MINEURS" # copie jetable seulement
GS_ENV=(DRY=1)
gs go-attachment-t4.sh
refus "porte T4, répétition d'un autre commit" "jouée sur un autre commit"
rapport "$REV"
GS_ENV=(DRY=1 REH_APRES="$D_ATT/at3-T0.txt" REH_AJOUT="$(apercu502 999999; apercu200 999997)")
gs go-attachment-t4.sh
expect "porte T4, répétition de ce commit et un 502 d'aperçu : code" "$RC" 0
dit "porte T4 : révision prouvée" "révision de l'image : $REV"
dit "porte T4 : 502 d'aperçu signalé" "à signaler"
GS_ENV=(DRY=1 REH_APRES="$D_ATT/at3-T0.txt" REH_AJOUT="$(apercu502 999999; apercu200 999997; ligne_import 503 20.100; echo; ligne_import 201 0.200)")
gs go-attachment-t4.sh
expect "porte T4, 502 d'aperçu et 503 d'import en cours : code" "$RC" 0
GS_ENV=(DRY=1 REH_APRES="$D_ATT/at3-T0.txt" REH_AJOUT="$(apercu502 999999; apercu200 999997; ligne_import 503 20.100)")
gs go-attachment-t4.sh
refus "porte T4 : import bloqué" "import bloqué"
basculer 4
essayer 4

# ------------------------------------------------------------------ RB5 : attachment arrêté, outbox sans perte
etape RB5 "attachment arrêté avec T4 basculée : rien n'est perdu après le retour"
c="$(carte Panne)" || die "carte"
commentaire "$c" || die "commentaire avant la panne"
panne_url="$PIECE_URL"
present "avant la panne" "$panne_url"
libre="$(api -F "file=@$OUT/files/pdf-minimal.pdf" "$BASE/api/uploads" | jq -er .url)" || die "fichier à citer pendant la panne"
dc stop attachment > /dev/null 2>&1 || ko "arrêt d'attachment"
supprimer_carte "$c" "attachment arrêté"
sleep 20
s="$(storage_outbox)"
[ "${s% *}" -ge 1 ] && ok "libération en attente ($s : PENDING FAILED)" || ko "libération attendue en PENDING : $s"
expect "aucun message FAILED" "${s#* }" 0
expect "envoi, attachment arrêté" "$(code -F "file=@$OUT/files/pdf-minimal.pdf" "$BASE/api/cards/$CARD/attachments")" 502
autre="$(carte Refus)" || die "carte"
expect "commentaire avec fichier, attachment arrêté (503, rien d'écrit)" \
  "$(code -H 'Content-Type: application/json' --data "$(jq -nc --arg u "$libre" '{content:("<p><a href=\"" + $u + "\">f</a></p>")}')" "$BASE/api/cards/$autre/comments")" 503
gs check-attachment-t4.sh chaud
expect "contrôle, attachment arrêté" "$RC" 1
GS_ENV=(SANS_REPETITION=1 DRY=1)
gs go-attachment-t4.sh
expect "porte refusée, attachment arrêté" "$RC" 1
poser ATTACHMENT_T4_UPSTREAM=api:80
outbox_vide "après retour de T4 (Symfony supprime)"
sleep 3
dc start attachment > /dev/null 2>&1 || ko "relance d'attachment"
wait_healthy attachment
sleep 12 # le résolveur de web garde l'ancienne adresse jusqu'à 10 s
absent "après retour de T4" "$panne_url"
basculer 4
essayer 4

# ------------------------------------------------------------------ RB6 à RB8 : retours en ordre inverse
dernier() { # dernier N : gestes servis après le retour de TN, données écrites par attachment relues
  local n=$1 r id
  present "après retour de T$n : image de T2" "$T2_IMG"
  present "après retour de T$n : miniature de T2" "$T2_THUMB"
  present "après retour de T$n : aperçu converti de T3" "$T3_APERCU"
  present "après retour de T$n : document de T2" "$T2_DOC"
  r="$(joindre "$CARD" pdf-minimal.pdf)" || { ko "après retour de T$n : envoi"; return; }
  id="$(jq -r .id <<< "$r")"
  expect "après retour de T$n : suppression" "$(code -X DELETE "$BASE/api/attachments/$id")" 204
}
etape RB6 "retour de T4 puis de T3"
poser ATTACHMENT_T4_UPSTREAM=api:80
dernier 4
poser ATTACHMENT_T3_UPSTREAM=api:80
dernier 3
expect "après retour de T3 : aperçu du document de T2 par Symfony" "$(code "$BASE/api/attachments/$T2_DOC_ID/preview")" 200
etape RB7 "retour de T2"
poser ATTACHMENT_T2_UPSTREAM=api:80
dernier 2
expect "après retour de T2 : renommage d'une pièce jointe d'attachment par Symfony" \
  "$(code -X PATCH -H 'Content-Type: application/json' --data '{"name":"renomme.png"}' "$BASE/api/attachments/$T2_IMG_ID")" 200
expect "après retour de T2 : suppression par Symfony" "$(code -X DELETE "$BASE/api/attachments/$T2_IMG_ID")" 204
absent "après suppression par Symfony" "$T2_IMG"
etape RB8 "retour de T1"
poser ATTACHMENT_T1_UPSTREAM=api:80
for k in 1 2 3 4; do expect "ATTACHMENT_T${k}_UPSTREAM à la fin" "$(amont "ATTACHMENT_T${k}_UPSTREAM")" api:80; done
present "après retour de T1 : aperçu converti" "$T3_APERCU"
present "après retour de T1 : document de T2" "$T2_DOC"
outbox_vide "à la fin"
sig="$(dc logs --no-color attachment 2> /dev/null | grep -c 'X-Amz-Signature')"
expect "signatures dans le journal d'attachment" "$sig" 0
