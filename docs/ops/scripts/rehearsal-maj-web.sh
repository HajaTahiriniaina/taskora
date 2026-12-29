#!/bin/bash
# Répétition de go-maj-web.sh sur une PILE JETABLE, jamais « taskora » : toutes les tranches et la gateway
# routées, images du commit joué, mise à jour vers un commit qui ne change que frontend/ avec le VRAI script,
# lancé depuis un clone des scripts. Depuis le retrait de Symfony, le départ n'est plus le commit 16946a8 (il
# diffère du dépôt par les services, ce que le script refuse). CI : .github/workflows/rehearsal-maj-web.yml
# Cas : chaque porte rouge, configuration nginx refusée, web qui ne démarre pas, rouge injecté après la
# recréation, double Ctrl-C, terminal fermé, arrêt brutal puis relance, succès, relance, retour à la main,
# reprise ; e2e SC-IMPORT-003 sur l'image construite par le script.
# Variables facultatives : REH_DEPART, OUT, REH_PROJECT (préfixe taskora-mw-rehearsal obligatoire), REH_E2E=1
# (dépendances et Chromium de frontend/ installés), KEEP=1. Secrets générés ici, jamais affichés ; aucun .env
# existant lu. Sous Linux, sysctl, date et df (syntaxe macOS) sont remplacés par des doublures.
# Code de sortie : 0 tous les critères tenus, 1 sinon.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
# shellcheck disable=SC2015 # « test && ok || ko » : ok et ko réussissent toujours
set -u -o pipefail

P="${REH_PROJECT:-taskora-mw-rehearsal}"
W_PORT="${REH_WEB_PORT:-19890}"
A_PORT="${REH_API_PORT:-19891}"
D_PORT="${REH_DB_PORT:-19808}"

refuse() { echo "REFUS : $*" >&2; exit 1; }
# ------------------------------------------------------------------ gardes, avant toute commande Docker
case "$P" in
  taskora-mw-rehearsal | taskora-mw-rehearsal-*) ;;
  *) refuse "projet « $P » : seul un projet taskora-mw-rehearsal est admis (jamais « taskora »)" ;;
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
OUT="${OUT:-$(mktemp -d "${TMPDIR:-/tmp}/rehearsal-maj-web.XXXXXX")}"
mkdir -p "$OUT/logs" "$OUT/home" "$OUT/shims"
chmod 700 "$OUT/home"
PRIVE="$(mktemp -d "${TMPDIR:-/tmp}/reh-mw-prive.XXXXXX")" # jetons et secrets : jamais publié
: > "$OUT/journal.txt"
: > "$OUT/resultats.txt"
FAILS=0
STARTED=0
CAS=M0
CAS_FAILS=0
GO_PID=""
SHA=""

log() { echo "$(date -u +%H:%M:%S) [$CAS] $*" | tee -a "$OUT/journal.txt"; }
ok() { log "OK    $*"; }
ko() { log "ECHEC $*"; FAILS=$((FAILS + 1)); CAS_FAILS=$((CAS_FAILS + 1)); }
die() { ko "$* (arrêt)"; exit 1; }
expect() { if [ "$2" = "$3" ]; then ok "$1 = $2"; else ko "$1 = $2, attendu $3"; fi; }
fin_etape() { echo "$CAS $([ "$CAS_FAILS" = 0 ] && echo REUSSIE || echo "ECHEC ($CAS_FAILS)")" >> "$OUT/resultats.txt"; }
etape() { fin_etape; CAS=$1; CAS_FAILS=0; shift; log "=== $*"; }

# ------------------------------------------------------------------ pile
export COMPOSE_PROJECT_NAME="$P" COMPOSE_FILE="$OUT/prod/docker-compose.yml:$OUT/prod/docker-compose.attachment-local.yml"
unset COMPOSE_PROFILES
PROFILS=(--profile identity --profile board --profile attachment --profile notification --profile import --profile gateway)
dc() { (cd "$OUT/prod" && docker compose "${PROFILS[@]}" "$@"); }
cid() { echo "$P-$1-1"; }
show() { dc exec -T web taskora-upstream show < /dev/null; }
commuter() { dc exec -T web taskora-upstream set "$@" < /dev/null > /dev/null 2>&1; }
sql() { dc exec -T database sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -uroot -N -B -e "$1"' sh "$1" < /dev/null; }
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
  # shellcheck disable=SC2046 # liste de numéros de processus à découper
  kill $(jobs -p) 2> /dev/null
  fin_etape
  if [ "$STARTED" = 1 ]; then
    docker unpause "$(cid gateway)" > /dev/null 2>&1
    dc logs --no-color --timestamps > "$OUT/logs/compose.log" 2>&1
    cp "$OUT"/home/taskora-backups/maj-web/*.log "$OUT/logs/" 2> /dev/null
    if [ "${KEEP:-0}" != 1 ]; then
      CAS=NETTOYAGE
      CAS_FAILS=0
      log "=== down -v de $P"
      dc down -v --remove-orphans --rmi local > "$OUT/logs/down.log" 2>&1 || ko "down -v en échec"
      expect "conteneurs restants" "$(nombre . docker ps -aq --filter "label=com.docker.compose.project=$P")" 0
      expect "volumes restants" "$(nombre . docker volume ls -q --filter "label=com.docker.compose.project=$P")" 0
      fin_etape
    fi
  fi
  rm -rf "$PRIVE"
  echo "===== RESULTATS" | tee -a "$OUT/journal.txt"
  tee -a "$OUT/journal.txt" < "$OUT/resultats.txt"
  echo "échecs : $FAILS ; journaux : $OUT" | tee -a "$OUT/journal.txt"
  [ "$status" -ne 0 ] || [ "$FAILS" != 0 ] || printf 'REPETITION_MAJ_WEB=REUSSIE\nREPETITION_MAJ_WEB_COMMIT=%s\n' "$JOUE" > "$OUT/compte-rendu.md"
  [ "$status" -ne 0 ] || [ "$FAILS" = 0 ] || status=1
  exit "$status"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

# ------------------------------------------------------------------ M0 : dépôts et pile
log "=== pile neuve $P (ports $W_PORT, $A_PORT, $D_PORT)"
[ "$(nombre . docker ps -aq --filter "label=com.docker.compose.project=$P")" = 0 ] || die "des conteneurs du projet $P existent déjà (ou docker illisible)"
SHA="$(git -C "$REPO" rev-parse HEAD)"
GITR=(git -c user.name=reh -c user.email=reh@exemple.test -c commit.gpgsign=false)
git clone -q --bare "$REPO" "$OUT/origin.git" || die "dépôt distant jetable"
vise() { git -C "$OUT/origin.git" update-ref refs/heads/main "$1"; }
vise "$SHA" || die "main du dépôt jetable"
git clone -q "$OUT/origin.git" "$OUT/src" && git -C "$OUT/src" checkout -q --detach "$SHA" || die "clone des scripts"
# Départ : le commit joué. Cible : le même, plus une ligne dans le front.
DEPART=$SHA
JOUE=$SHA
printf '// repetition de la mise a jour de web\n' >> "$OUT/src/frontend/src/main.ts"
"${GITR[@]}" -C "$OUT/src" commit -q -am cible && git -C "$OUT/src" push -q origin HEAD:refs/heads/cible || die "commit cible"
SHA="$(git -C "$OUT/src" rev-parse HEAD)"
vise "$SHA" || die "main du dépôt jetable"
git clone -q "$OUT/origin.git" "$OUT/prod" && git -C "$OUT/prod" checkout -q --detach "$DEPART" || die "clone de production au commit $DEPART"
rm -f "$OUT"/src/docs/reviews/*repetition-maj-web*.md
SCRIPT="$OUT/src/docs/ops/scripts/go-maj-web.sh"
log "scripts joués : ${SHA:0:12} ; code déployé : ${DEPART:0:12}"

if [ "$(uname)" = Linux ]; then
  cat > "$OUT/shims/date" << 'EOF'
#!/bin/bash
# Doublure de la syntaxe BSD utilisée par les scripts de go (-j -f, -r SECONDES).
case "${1:-} ${2:-}" in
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
  chmod +x "$OUT/shims/"*
fi

SECRETS=(APP_SECRET JWT_PASSPHRASE INTERNAL_API_SECRET INTERNAL_SECRET_IDENTITY_TO_BOARD INTERNAL_SECRET_BOARD_TO_SYMFONY INTERNAL_SECRET_BOARD_TO_ATTACHMENT INTERNAL_SECRET_BOARD_TO_NOTIFICATION INTERNAL_SECRET_IMPORT_TO_BOARD INTERNAL_SECRET_IMPORT_TO_ATTACHMENT DB_PASSWORD DB_ROOT_PASSWORD IDENTITY_DB_PASSWORD BOARD_DB_PASSWORD ATTACHMENT_DB_PASSWORD NOTIFICATION_DB_PASSWORD IMPORT_DB_PASSWORD)
for n in "${SECRETS[@]}"; do
  export "$n=$(openssl rand -hex 32)"
  [ -z "${GITHUB_ACTIONS:-}" ] || echo "::add-mask::${!n}"
done
b64u() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
openssl ecparam -name prime256v1 -genkey -noout -out "$PRIVE/k.pem" || die "génération de clé"
NOTIFICATION_VAPID_PUBLIC_KEY="$(openssl ec -in "$PRIVE/k.pem" -pubout -outform DER 2> /dev/null | tail -c 65 | b64u)"
NOTIFICATION_VAPID_PRIVATE_KEY="$(openssl ec -in "$PRIVE/k.pem" -outform DER 2> /dev/null | dd bs=1 skip=7 count=32 2> /dev/null | b64u)"
[ -z "${GITHUB_ACTIONS:-}" ] || echo "::add-mask::$NOTIFICATION_VAPID_PRIVATE_KEY"
export NOTIFICATION_VAPID_PUBLIC_KEY NOTIFICATION_VAPID_PRIVATE_KEY NOTIFICATION_VAPID_SUBJECT=mailto:repetition@exemple.test
export WEB_PORT="$W_PORT" API_PORT="$A_PORT" DB_PORT="$D_PORT" WEB_BIND=127.0.0.1 API_BIND=127.0.0.1 DB_BIND=127.0.0.1
export BOARD_GRANT_COMMENT_FILES=on BOARD_GRANT_TRELLO_IMPORT=on ATTACHMENT_GRANT_TRELLO_FILES=on
export NOTIFICATION_INTERNAL_URL=http://web:8088 STORAGE_INTERNAL_URL=http://web:8088
export IMPORT_ROUTING_MARKER=on
export TASKORA_PROJECT="$P" TASKORA_CHECKOUT="$OUT/prod" TASKORA_URL="http://127.0.0.1:$W_PORT" PRECONTROLE_MIN_H=0
BASE="$TASKORA_URL"
DCONF="${DOCKER_CONFIG:-$HOME/.docker}"
DM="$OUT/home/taskora-backups/maj-web"
DI="$OUT/home/taskora-backups/bascule-import"
GOENV=(env HOME="$OUT/home" DOCKER_CONFIG="$DCONF" PATH="$OUT/shims:$PATH" MAJ_OBSERVATION_S=8 MAJ_ATTENTE_S=60)

dc build > "$OUT/logs/build.log" 2>&1 || { tail -40 "$OUT/logs/build.log"; die "construction des images"; }
# Comme en production depuis le déploiement commun : l'image de web porte son commit.
docker build --label "org.opencontainers.image.revision=$DEPART" -t "$P-web:latest" "$OUT/prod/frontend" > "$OUT/logs/build-web.log" 2>&1 || die "étiquette de web"
STARTED=1
dc up -d --no-build --wait --wait-timeout 900 database converter web identity board notification attachment import > "$OUT/logs/up.log" 2>&1 || { tail -30 "$OUT/logs/up.log"; die "up -d"; }
commuter IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 \
  BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board \
  NOTIFICATION_T1_UPSTREAM=notification:8080 NOTIFICATION_T2_UPSTREAM=notification:8080 \
  NOTIFICATION_T3_UPSTREAM=notification:8080 ATTACHMENT_T1_UPSTREAM=attachment:8080 \
  ATTACHMENT_T2_UPSTREAM=attachment:8080 ATTACHMENT_T3_UPSTREAM=attachment:8080 \
  ATTACHMENT_T4_UPSTREAM=attachment:8080 IMPORT_T1_UPSTREAM=import:8080 IMPORT_T2_UPSTREAM=import:8080 || die "amonts des tranches"
dc up -d --no-build --no-deps --wait --wait-timeout 600 gateway > "$OUT/logs/up-gw.log" 2>&1 || { tail -30 "$OUT/logs/up-gw.log"; die "gateway"; }
end=$((SECONDS + 300))
until commuter API_GATEWAY_UPSTREAM=gateway:8080; do
  [ "$SECONDS" -lt "$end" ] || die "gateway non routée"
  sleep 2
done
end=$((SECONDS + 300))
until [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE/api/health")" = 200 ] && [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE/api/boards")" = 401 ]; do
  [ "$SECONDS" -lt "$end" ] || die "/api/ ne répond pas"
  sleep 1
done
ok "pile prête : toutes les tranches et la gateway routées"
password="reh-$(openssl rand -hex 16)"
a="$(curl -fsS -m 30 -H 'Content-Type: application/json' --data "$(jq -nc --arg p "$password" '{name:"Alice",email:"alice-mw@exemple.test",password:$p}')" "$BASE/api/auth/register")" || die "inscription"
(umask 077; echo "Authorization: Bearer $(jq -r .token <<< "$a")" > "$PRIVE/h-a")
printf '{}' > "$OUT/refus.json"

web_image() { docker inspect "$(cid web)" --format '{{.Image}}'; }
web_id() { docker inspect "$(cid web)" --format '{{.Id}} {{.State.StartedAt}}'; }
rev_web() { docker image inspect "$(web_image)" --format '{{index .Config.Labels "org.opencontainers.image.revision"}}'; }
tete() { git -C "$OUT/prod" rev-parse HEAD; }
autres() {
  local s
  for s in board identity database converter notification attachment import gateway; do
    docker inspect "$(cid "$s")" --format "$s {{.Id}} {{.State.StartedAt}} {{.RestartCount}}"
  done
}
IMAGE_DEPART="$(web_image)"
AUTRES="$(autres)"
AMONTS="$(show)"
expect "révision de web au départ" "$(rev_web)" "$DEPART"

gs() { # nom ARGUMENT [VAR=val...] : joue le script ; sortie dans $G, code dans $RC
  local arg=$2
  N=$((${N:-0} + 1))
  G="$OUT/logs/$(printf '%02d' "$N")-$1.log"
  shift 2
  # Borné : un script qui ne se termine pas est un échec (code 124), jamais une répétition qui pend.
  "${GOENV[@]}" "$@" timeout 600 bash "$SCRIPT" "$arg" > "$G" 2>&1 < /dev/null
  RC=$?
  echo "----- $(basename "$G") (code $RC)" >> "$OUT/journal.txt"
  sed 's/^/    | /' "$G"
}
dit() { grep -qF -- "$2" "$G" && ok "$1" || ko "$1 : « $2 » absent de $(basename "$G")"; }
absent() { grep -qF -- "$2" "$G" && ko "$1 : « $2 » présent dans $(basename "$G")" || ok "$1"; }
refus() { expect "$1, code" "$RC" 1; dit "$1" "$2"; expect "$1 : web non touché" "$(web_id)" "$WEB_ID"; }
compte_rendu() { printf 'REPETITION_MAJ_WEB=REUSSIE\nREPETITION_MAJ_WEB_COMMIT=%s\n' "$1" > "$OUT/src/docs/reviews/2000-01-01-repetition-maj-web.md"; }
registre() { # « essai » ou « aucun »
  local f="$OUT/src/docs/ops/conformite-tranches.md"
  git -C "$OUT/src" checkout -q -- docs/ops/conformite-tranches.md
  [ "$1" = aucun ] || echo "CONFORME import-T2 T0=2026-01-02T03:04:05Z repetition" >> "$f"
}
mkdir -p "$DI" && chmod 700 "$DI" && echo 2026-01-02T03:04:05Z > "$DI/i2-T0.txt" || die "preuve d'import T2"
# variante NOM FICHIER TEXTE : commit au-dessus du commit joué, présent dans la production.
variante() {
  git -C "$OUT/src" checkout -q -B "v-$1" "$SHA" || return 1
  printf '%s\n' "$3" >> "$OUT/src/$2"
  "${GITR[@]}" -C "$OUT/src" commit -q -am "$1" && git -C "$OUT/src" push -q origin "v-$1" || return 1
  git -C "$OUT/src" rev-parse HEAD
  git -C "$OUT/src" checkout -q --detach "$SHA"
}
HORS_PERIMETRE="$(variante services services/pom.xml '<!-- essai -->')" || die "variante services"
NGINX_CASSE="$(variante nginx frontend/nginx.conf 'directive_inconnue on;')" || die "variante nginx"
NE_DEMARRE_PAS="$(variante demarrage frontend/Dockerfile 'CMD ["false"]')" || die "variante démarrage"
git -C "$OUT/prod" fetch -q origin || die "fetch de production"
WEB_ID="$(web_id)"

e2e() { # étiquette : SC-IMPORT-003 sur la pile ; code de Playwright
  (cd "$REPO/frontend" && E2E_BASE_URL="$BASE" CI=1 npx playwright test tranches/trello-import.spec.ts -g 'SC-IMPORT-003' --workers=1) > "$OUT/logs/e2e-$1.log" 2>&1
}

# ------------------------------------------------------------------ M1 : portes
etape M1 "portes rouges : rien n'est touché"
vise "$SHA"
registre aucun
compte_rendu "$SHA"
gs sans-registre "$SHA" DRY=1
refus "import T2 non inscrite" "import T2 non conforme"
registre essai
# Depuis le retrait de Symfony, un amont d'import T2 non routé ne peut plus être posé : web refuse api:80. La
# porte correspondante du script reste jouée avec des bouchons (test-gardes-maj-web.sh).
commuter IMPORT_T2_UPSTREAM=api:80 && ko "web accepte IMPORT_T2_UPSTREAM=api:80" || ok "IMPORT_T2_UPSTREAM=api:80 refusé par web"
expect "amont d'import T2 inchangé" "$(show | grep -cx 'IMPORT_T2_UPSTREAM=import:8080')" 1
commuter API_GATEWAY_UPSTREAM=legacy
gs gateway-legacy "$SHA" DRY=1
refus "gateway non routée" "la gateway n'est pas routée"
commuter API_GATEWAY_UPSTREAM=gateway:8080
rm -f "$OUT"/src/docs/reviews/*repetition-maj-web*.md
gs sans-rapport "$SHA" DRY=1
refus "sans compte rendu" "aucun compte rendu de répétition"
compte_rendu "$DEPART"
gs autre-front "$SHA" DRY=1
refus "compte rendu d'un autre front" "ne porte pas sur"
compte_rendu "$SHA"
vise "$HORS_PERIMETRE"
gs hors-perimetre "$HORS_PERIMETRE" DRY=1
refus "changement dans services" "hors de frontend/ et de la documentation"
vise "$SHA"
gs hors-main "$HORS_PERIMETRE" DRY=1
refus "commit hors de origin/main" "n'est pas dans origin/main"
echo "// essai" >> "$OUT/prod/frontend/src/main.ts"
gs checkout-sale "$SHA" DRY=1
refus "checkout modifié" "modifiées ou non suivies"
git -C "$OUT/prod" checkout -q -- frontend/src/main.ts || die "restauration du checkout"
sql 'INSERT INTO `import`.file_claim VALUES (999999999, UTC_TIMESTAMP(3) + INTERVAL 1 HOUR, UUID())' || die "prise d'essai"
gs prise "$SHA" DRY=1
refus "transfert en cours" "transfert de fichiers en cours"
sql 'DELETE FROM `import`.file_claim WHERE file_id = 999999999' || die "prise d'essai non retirée"
# Gateway figée : la requête reste ouverte entre web et elle.
docker pause "$(cid gateway)" > /dev/null || die "pause"
curl -s -m 120 -o /dev/null "$BASE/api/boards" &
LENTE=$!
sleep 1
gs requete "$SHA" DRY=1
refus "requête longue en cours" "requête en cours"
docker unpause "$(cid gateway)" > /dev/null || die "reprise"
wait "$LENTE" 2> /dev/null
sleep 5
docker stop "$(cid converter)" > /dev/null || die "arrêt du convertisseur"
gs precontrole "$SHA" DRY=1
refus "pré-contrôle rouge" "pré-contrôle rouge"
docker start "$(cid converter)" > /dev/null || die "redémarrage du convertisseur"
# Sans contrôle de santé dans le compose : en marche suffit, comme pour le pré-contrôle.
expect "convertisseur relancé" "$(docker inspect "$(cid converter)" --format '{{.State.Running}}')" true
AUTRES="$(autres)"
gs dry "$SHA" DRY=1
expect "portes vertes, code" "$RC" 0
dit "portes vertes" "DRY : portes vertes"
expect "DRY : web non touché" "$(web_id)" "$WEB_ID"
expect "DRY : aucune image construite" "$(nombre . docker image ls -q "$P-web:maj-*")" 0

# Retour à l'état de départ contrôlé par lecture.
inchange() { # libellé
  expect "$1 : image de web d'avant" "$(web_image)" "$IMAGE_DEPART"
  expect "$1 : étiquette latest d'avant" "$(docker image inspect "$P-web:latest" --format '{{.Id}}')" "$IMAGE_DEPART"
  expect "$1 : checkout d'avant" "$(tete)" "$DEPART"
  expect "$1 : amonts identiques" "$(show)" "$AMONTS"
  expect "$1 : autres conteneurs inchangés" "$(autres)" "$AUTRES"
  expect "$1 : /api/health" "$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$BASE/api/health")" 200
}

# ------------------------------------------------------------------ M2, M3 : image défaillante
etape M2 "configuration nginx refusée par la nouvelle image : avant toute recréation"
vise "$NGINX_CASSE"
compte_rendu "$NGINX_CASSE"
gs nginx-casse "$NGINX_CASSE"
refus "nginx.conf invalide" "configuration nginx refusée"
inchange "nginx cassé"

etape M3 "web ne démarre pas : retour automatique"
vise "$NE_DEMARRE_PAS"
compte_rendu "$NE_DEMARRE_PAS"
gs ne-demarre-pas "$NE_DEMARRE_PAS"
expect "code" "$RC" 1
dit "rouge" "ROUGE : web ne sert pas"
dit "retour confirmé" "RETOUR CONFIRME"
inchange "web muet"
vise "$SHA"
compte_rendu "$SHA"

# ------------------------------------------------------------------ M4 : rouge après la recréation
etape M4 "rouge injecté après la recréation"
gs panne "$SHA" MAJ_PANNE=apres-recreation
expect "code" "$RC" 1
dit "panne jouée" "PANNE SIMULEE : apres-recreation"
dit "seul web recréé" "Container $P-web-1"
dit "retour confirmé" "RETOUR CONFIRME"
absent "pas de succès annoncé" "WEB MIS A JOUR"
inchange "rouge après recréation"
# journal PREFIXE : le dernier journal de web sauvegardé existe, n'est pas vide, en 0600.
journal() {
  local f
  f=$(ls -t "$DM"/web-"$1"-*.log 2> /dev/null | head -n 1)
  [ -n "$f" ] && [ -s "$f" ] && ok "journal de web sauvegardé ($1)" || { ko "journal de web absent ou vide ($1)"; return; }
  expect "journal ($1) : droits" "$(ls -l "$f" | cut -c1-10)" "-rw-------"
}
journal avant
journal retour
dit "chemin du journal à l'écran" "journal de web sauvegardé : $DM/web-"

# ------------------------------------------------------------------ M5 : interruptions
lancer() { # nom MAJ_PANNE : script dans son propre groupe de processus, arrêté après la recréation
  G="$OUT/logs/$1.log"
  rm -f "$DM/marque"
  "${GOENV[@]}" MAJ_PANNE="$2" perl -e 'use POSIX qw(setsid); setsid(); $SIG{INT} = "DEFAULT"; exec @ARGV or die' \
    bash "$SCRIPT" "$SHA" > "$G" 2>&1 < /dev/null &
  GO_PID=$!
  local end=$((SECONDS + 600))
  until [ -f "$DM/marque" ]; do
    [ "$SECONDS" -lt "$end" ] && kill -0 "$GO_PID" 2> /dev/null || { cat "$G"; die "$1 : point d'arrêt non atteint"; }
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
for s in INT HUP; do
  etape "M5-$s" "$([ "$s" = INT ] && echo "double Ctrl-C" || echo "terminal fermé") après la recréation"
  lancer "signal-$s" apres-recreation:attente
  expect "web porte la nouvelle révision avant le signal" "$(rev_web)" "$SHA"
  kill -"$s" -- "-$GO_PID"
  sleep 1
  kill -"$s" -- "-$GO_PID" 2> /dev/null
  fin_lancement
  [ "$RC" != 0 ] && ok "code non nul ($RC)" || ko "code 0 après un signal"
  # La sortie du retour survit dans le journal sur disque.
  G="$(ls -t "$DM"/maj-*.log | head -n 1)"
  dit "retour confirmé" "RETOUR CONFIRME"
  inchange "signal $s"
done

# ------------------------------------------------------------------ M6 : arrêt brutal, relance
etape M6 "script tué après la recréation, puis relancé : retour puis succès"
# Lancé au premier plan : il se tue lui-même, il n'y a pas de point d'arrêt à attendre.
gs coupure "$SHA" MAJ_PANNE=apres-recreation:coupure
expect "tué" "$RC" 137
expect "web laissé sur la nouvelle image" "$(rev_web)" "$SHA"
expect "checkout non avancé" "$(tete)" "$DEPART"
gs relance-dry "$SHA" DRY=1
expect "DRY sur un essai inachevé, code" "$RC" 1
dit "état inachevé annoncé" "état inachevé"
t0=$SECONDS
gs relance "$SHA"
expect "relance, code" "$RC" 0
dit "reprise" "reprise : un essai précédent a été coupé"
dit "retour d'abord" "RETOUR CONFIRME"
dit "puis succès" "WEB MIS A JOUR"
log "DUREE reprise et mise à jour : $((SECONDS - t0)) s"

etape M6b "double Ctrl-C pendant une relance qui a d'abord repris un essai coupé"
gs retour-avant-reprise retour
expect "retour, code" "$RC" 0
gs coupure-bis "$SHA" MAJ_PANNE=apres-recreation:coupure
expect "tué" "$RC" 137
lancer reprise-signal apres-recreation:attente
grep -qF "reprise : un essai précédent a été coupé" "$G" && ok "reprise jouée avant la recréation" || ko "reprise absente"
kill -INT -- "-$GO_PID"
sleep 1
kill -INT -- "-$GO_PID" 2> /dev/null
end=$((SECONDS + 300))
while kill -0 "$GO_PID" 2> /dev/null; do
  [ "$SECONDS" -lt "$end" ] || die "le script ne se termine pas après le Ctrl-C"
  sleep 1
done
fin_lancement
[ "$RC" != 0 ] && ok "code non nul ($RC)" || ko "Ctrl-C ignoré après la reprise"
absent "pas de succès annoncé" "WEB MIS A JOUR"
inchange "Ctrl-C après reprise"
gs apres-reprise "$SHA"
expect "mise à jour, code" "$RC" 0

etape M7 "relance après succès : rien à faire"
ID_APRES="$(web_id)"
gs deja "$SHA"
expect "code" "$RC" 0
dit "déjà terminé" "DEJA TERMINE"
expect "web non recréé" "$(web_id)" "$ID_APRES"

# ------------------------------------------------------------------ M8 : retour à la main puis succès
reussi() {
  expect "$1 : révision de web" "$(rev_web)" "$SHA"
  expect "$1 : checkout avancé" "$(tete)" "$SHA"
  expect "$1 : amonts identiques" "$(show)" "$AMONTS"
  expect "$1 : autres conteneurs inchangés" "$(autres)" "$AUTRES"
  expect "$1 : page servie = celle de l'image" "$(curl -s -m 5 "$BASE/")" "$(docker run --rm --network none --entrypoint cat "$(web_image)" /usr/share/nginx/html/index.html)"
}
etape M8 "retour à la main, puis mise à jour nominale (coupure et durée mesurées)"
gs retour retour
expect "retour, code" "$RC" 0
dit "retour confirmé" "RETOUR CONFIRME"
inchange "retour à la main"
gs retour-bis retour
expect "second retour, code" "$RC" 0
dit "déjà fait" "retour déjà fait"
# Image de ce commit effacée : la durée mesurée comprend la construction (cache des couches présent).
docker rmi "$P-web:maj-${SHA:0:12}" > /dev/null 2>&1
t0=$SECONDS
gs succes "$SHA"
expect "succès, code" "$RC" 0
log "DUREE mise à jour nominale : $((SECONDS - t0)) s"
dit "verdict" "WEB MIS A JOUR"
dit "coupure mesurée" "coupure mesurée : "
dit "0 5xx" "0 réponse 5xx"
dit "401 de la gateway" "rendu par la gateway"
while IFS= read -r l; do log "$l"; done < <(grep '^coupure mesurée' "$G")
reussi succès
r="$(curl -s -m 30 -H @"$PRIVE/h-a" -F "file=@$OUT/refus.json;type=application/json" "$BASE/api/import/trello")" || r=""
expect "essai de la page : fichier « {} »" "$(jq -r .error <<< "$r" 2> /dev/null)" "Ce fichier n'est pas un export JSON de tableau Trello."
if [ "${REH_E2E:-0}" = 1 ]; then
  e2e apres
  c=$?
  [ "$c" = 0 ] || tail -40 "$OUT/logs/e2e-apres.log"
  expect "e2e SC-IMPORT-003 sur l'image construite par le script, code" "$c" 0
else
  log "e2e SC-IMPORT-003 non joué (REH_E2E absent)"
fi
# Un « docker compose build » depuis le checkout avancé reconstruit le front en service, pas l'ancien.
dc build web > "$OUT/logs/build-apres.log" 2>&1 || ko "compose build web"
expect "après compose build : page de l'image = page servie" "$(docker run --rm --network none --entrypoint cat "$P-web:latest" /usr/share/nginx/html/index.html)" "$(curl -s -m 5 "$BASE/")"

# ------------------------------------------------------------------ M9 : retour refusé, puis commande « à défaut »
etape M9 "retour refusé sur un checkout inattendu, puis la commande « à défaut » jouée telle qu'affichée"
ID_APRES="$(web_id)"
git -C "$OUT/prod" checkout -q --detach "$HORS_PERIMETRE" || die "checkout d'essai"
gs retour-refuse retour
expect "retour, code" "$RC" 1
dit "refus" "RETOUR REFUSE"
expect "web non touché" "$(web_id)" "$ID_APRES"
expect "checkout non touché" "$(tete)" "$HORS_PERIMETRE"
git -C "$OUT/prod" checkout -q --detach "$SHA" || die "restauration du checkout"
commande=$(sed -n 's/^à défaut : //p' "$OUT"/logs/*-succes.log | tail -n 1)
[ -n "$commande" ] || die "commande « à défaut » absente"
log "commande jouée : $commande"
# Sans les variables compose de la répétition : la commande affichée doit se suffire, comme dans un terminal.
env -u COMPOSE_FILE -u COMPOSE_PROJECT_NAME PATH="$OUT/shims:$PATH" bash -c "$commande" > "$OUT/logs/a-defaut.log" 2>&1 < /dev/null
expect "commande « à défaut », code" "$?" 0
end=$((SECONDS + 60))
until [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE/api/health")" = 200 ] || [ "$SECONDS" -ge "$end" ]; do sleep 1; done
inchange "commande à défaut"
gs apres-a-defaut "$SHA"
expect "mise à jour après le retour à la main, code" "$RC" 0
dit "verdict après le retour à la main" "WEB MIS A JOUR"
reussi "après le retour à la main"
etape FIN "état final"
expect "gateway routée" "$(show | grep -cx 'API_GATEWAY_UPSTREAM=gateway:8080')" 1
