#!/bin/bash
# Répétition RB0-RB9 de la bascule T1 d'import-service (SC-IMPORT-052) sur PILE JETABLE, jamais « taskora ».
# Joue les VRAIS scripts (go-import-t1, check-import-t1, et par eux session, precontrole, check-t2), depuis une
# copie du dépôt. Plan : docs/ops/plan-deploiement-import-T1.md. CI : .github/workflows/rehearsal-import-t1.yml
#
# Etat de départ : images et compose du commit a2b018a (web sans les clés d'import, board à 768 Mio), IDENTITY,
# BOARD_T1..T5 et NOTIFICATION_T1 basculées. La mise en place joue la part du déploiement commun qui concerne
# l'import (plan §2), avec le compose et les images du commit joué : compte et schéma « import », droit INSERT
# de board, api, board (1024 Mio), web, puis import sans puis avec la sortie réseau.
#
# Trello : SIMULÉ. Un nginx répond sous les noms api.trello.com et trello.com sur le réseau import-egress,
# rendu interne (aucune route vers Internet) avec une plage que le filtre d'adresses du service juge publique ;
# import-service fait confiance à l'autorité de test ; Symfony résout ces noms sur sa propre boucle locale.
# Aucun appel à Trello, clé et jeton factices, exports synthétiques, comptes @exemple.test.
# Le « checkout de production » est un vrai clone git : la porte de répétition du go y compare le commit déployé
# à celui du compte rendu. Symfony joint le même simulateur (copie des fichiers d'un tableau importé).
#
# Variables facultatives : OUT, REH_PROJECT (préfixe taskora-import-rehearsal obligatoire), REH_WEB_PORT,
# REH_API_PORT, REH_DB_PORT, KEEP=1. Secrets générés ici, jamais affichés ; aucun .env lu. Sous Linux, sysctl,
# date et df (syntaxe macOS des scripts de go) sont remplacés par des doublures.
# Code de sortie : 0 tous les critères tenus, 1 sinon.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
# shellcheck disable=SC2015 # « test && ok || ko » : ok et ko réussissent toujours
set -u -o pipefail

P="${REH_PROJECT:-taskora-import-rehearsal}"
W_PORT="${REH_WEB_PORT:-19700}"
A_PORT="${REH_API_PORT:-19701}"
D_PORT="${REH_DB_PORT:-19609}"
PROD_SHA=a2b018a # checkout de production

refuse() { echo "REFUS : $*" >&2; exit 1; }
# ------------------------------------------------------------------ gardes, avant toute commande Docker
case "$P" in
  taskora-import-rehearsal | taskora-import-rehearsal-*) ;;
  *) refuse "projet « $P » : seul un projet taskora-import-rehearsal est admis (jamais « taskora »)" ;;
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
OUT="${OUT:-$(mktemp -d "${TMPDIR:-/tmp}/rehearsal-import-t1.XXXXXX")}"
mkdir -p "$OUT/logs" "$OUT/home" "$OUT/shims" "$OUT/prod" "$OUT/tls" "$OUT/exports"
chmod 700 "$OUT/home"
PRIVE="$(mktemp -d "${TMPDIR:-/tmp}/reh-i1-prive.XXXXXX")" # jetons et secrets : jamais publié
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
HEAD_SHA="$(git -C "$REPO" rev-parse HEAD)" || die "commit joué illisible"
git clone -q "$REPO" "$OUT/prod" && git -C "$OUT/prod" checkout -q --detach "$PROD_SHA" || die "checkout de $PROD_SHA"
git clone -q "$REPO" "$OUT/outils" || die "copie du dépôt"
git -C "$OUT/outils" checkout -q --detach "$HEAD_SHA" || die "copie du dépôt : commit"
rm -f "$OUT"/outils/docs/reviews/*repetition-import-t1*.md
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
if [ -n "${REH_MEMOIRE:-}" ] && [ "${1:-}" = info ]; then
  echo "$REH_MEMOIRE"
  exit 0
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
  DB_PASSWORD DB_ROOT_PASSWORD IDENTITY_DB_PASSWORD BOARD_DB_PASSWORD NOTIFICATION_DB_PASSWORD \
  INTERNAL_SECRET_BOARD_TO_ATTACHMENT INTERNAL_SECRET_BOARD_TO_NOTIFICATION
export WEB_PORT="$W_PORT" API_PORT="$A_PORT" DB_PORT="$D_PORT" WEB_BIND=127.0.0.1 API_BIND=127.0.0.1 DB_BIND=127.0.0.1
export BOARD_GRANT_COMMENT_FILES=on
export TASKORA_PROJECT="$P" TASKORA_CHECKOUT="$OUT/prod" TASKORA_URL="http://127.0.0.1:$W_PORT" PRECONTROLE_MIN_H=0
export IMPORT_ATTENTE_S=2 # attente d'un import en cours, bornée court en répétition
export IMPORT_MARGE=0    # la pile vient de démarrer : pas de marge après une recréation
BASE="$TASKORA_URL"
DCONF="${DOCKER_CONFIG:-$HOME/.docker}"
# Les scripts de go écrivent sous $HOME/taskora-backups : HOME isolé.
GOENV=(env HOME="$OUT/home" DOCKER_CONFIG="$DCONF" PATH="$OUT/shims:$PATH")
D_IMPORT_DIR="$OUT/home/taskora-backups/bascule-import"
D_BOARD_DIR="$OUT/home/taskora-backups/bascule-board-2026-12"
mkdir -p "$D_IMPORT_DIR" "$D_BOARD_DIR"
chmod 700 "$D_IMPORT_DIR" "$D_BOARD_DIR"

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
  gs go-import-t1.sh DRY=1 "$@"
  expect "$quoi, code" "$RC" 1
  dit "$quoi, motif" "$motif"
}

# ------------------------------------------------------------------ exports synthétiques et appels
REF="$OUT/prod-ref.json"
cp "$REPO/services/import-service/src/test/resources/php-oracle/exports/reference.json" "$REF" || die "export de référence"
# Export d'environ 3 Mio, pour un envoi encore en cours au moment de la bascule.
jq -nc '{name:"Export lent", lists:[{id:"l1",name:"Liste"}], cards:[range(600) as $i | {id:"c\($i)", idList:"l1", idShort:($i+1), name:"Carte \($i)", desc:("abcde" * 1000)}]}' \
  > "$OUT/exports/lent.json" || die "export lent"
echo '{}' > "$OUT/exports/refuse.json"
TITRES=("Export lent" "$(jq -r .name "$REF")")
TK="$(openssl rand -hex 16)"
TT="$(openssl rand -hex 32)"
CREDS="$PRIVE/creds.json"
(umask 077; jq -nc --arg k "$TK" --arg t "$TT" '{key:$k,token:$t}' > "$CREDS")
printf '%s\n%s\n' "$TK" "$TT" >> "$PRIVE/secrets"

FAUX="$PRIVE/faux.json"
jq -nc '{key:("0" * 32), token:("0" * 64)}' > "$FAUX"
REFUS_TRELLO="Trello a refusé la clé ou le jeton (expiré ou révoqué ?). Générez un nouveau jeton."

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
importer() { appel POST /api/import/trello -F "file=@$1;type=application/json"; }
tableaux() { sql "SELECT COUNT(*) FROM taskora.board"; }
recus() { sql "SELECT COUNT(*) FROM board.import_receipt"; }
routes() { # libellé, service attendu pour les 2 routes de T1 ; les 4 routes de T2 restent sur Symfony
  local vu=""
  appel POST /api/import/trello; vu="$vu $CODE:$SERVI"
  appel POST /api/import/trello/check -H 'Content-Type: application/json' --data '{}'; vu="$vu $CODE:$SERVI"
  expect "$1 : routes de T1" "$vu" " 400:$2 400:$2"
  vu=""
  appel GET /api/boards/999999/trello-files; vu="$vu $CODE:$SERVI"
  appel DELETE /api/boards/999999/trello-files; vu="$vu $CODE:$SERVI"
  appel POST /api/boards/999999/trello-files/transfer -H 'Content-Type: application/json' --data '{}'; vu="$vu $CODE:$SERVI"
  appel POST /api/boards/999999/trello-files/retry; vu="$vu $CODE:$SERVI"
  expect "$1 : routes de T2" "$vu" " 404:symfony 404:symfony 404:symfony 404:symfony"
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

# ------------------------------------------------------------------ RB0 (suite) : images et pile de départ
t0="$(now)"
dc build api web identity board notification jwt-public > "$OUT/logs/build-prod.log" 2>&1 || { tail -40 "$OUT/logs/build-prod.log"; die "construction des images de $PROD_SHA"; }
ok "images de $PROD_SHA construites en $(elapsed "$t0") s"
STARTED=1
dc up -d --no-build database api converter web identity board notification > "$OUT/logs/up.log" 2>&1 || { tail -30 "$OUT/logs/up.log"; die "up -d"; }
wait_healthy database api identity board notification
dc exec -T web taskora-upstream set IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 \
  BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board \
  NOTIFICATION_T1_UPSTREAM=notification:8080 > /dev/null || die "amonts de départ"
end=$((SECONDS + 300))
until [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE/api/health")" = 200 ]; do
  [ "$SECONDS" -lt "$end" ] || die "web ne répond pas"
  sleep 1
done
jeton register
appel POST /api/boards -H 'Content-Type: application/json' --data '{"title":"Reference"}'
expect "tableau de référence" "$CODE" 201
REFB="$(jq -r .id "$CORPS")"
"${GOENV[@]}" D="$D_BOARD_DIR" bash -c '. "$1/session.sh" && verify_baseline t5' sh "$OPS" > "$OUT/logs/board-baseline.log" 2>&1
grep -qx 'exit=0' "$OUT/logs/board-baseline.log" && [ -s "$D_BOARD_DIR/verify-t5/baseline.json" ] && ok "référence verify de board" || { tail -20 "$OUT/logs/board-baseline.log"; die "référence verify de board"; }
expect "clés d'amont d'import avant le déploiement commun" "$(nombre '^IMPORT_' show)" 0
porte_rouge "porte avant le déploiement commun" "import-service absent"

# ------------------------------------------------------------------ RB1 : mise en place
etape RB1 "mise en place (part du déploiement commun qui concerne l'import), portes de la bascule"
git -C "$OUT/prod" checkout -q --detach "$HEAD_SHA" || die "checkout du commit joué"
secrets IMPORT_DB_PASSWORD INTERNAL_SECRET_IMPORT_TO_BOARD INTERNAL_SECRET_IMPORT_TO_ATTACHMENT
export BOARD_GRANT_TRELLO_IMPORT=on IMPORT_ROUTING_MARKER=on
cat > "$OUT/prod/docker-compose.reh-api.yml" << 'EOF'
services:
  api:
    extra_hosts: ["api.trello.com:11.214.7.10", "trello.com:11.214.7.10"]
EOF
export COMPOSE_FILE="$OUT/prod/docker-compose.yml:$OUT/prod/docker-compose.reh-api.yml"
PROFILS=(--profile identity --profile board --profile notification --profile import)
t0="$(now)"
dc build api web board import > "$OUT/logs/build-dc.log" 2>&1 || { tail -40 "$OUT/logs/build-dc.log"; die "construction des images du commit joué"; }
ok "images du commit construites en $(elapsed "$t0") s"
"${GOENV[@]}" D="$D_IMPORT_DIR" bash -c '. "$1/session.sh" && dump avant-dc' sh "$OPS" > "$OUT/logs/dump-dc.log" 2>&1
grep -q 'Dump completed=1' "$OUT/logs/dump-dc.log" && ok "sauvegarde avant mise en place" || die "sauvegarde avant mise en place"
droits_board() { sql "SHOW GRANTS FOR 'board'@'%'" | sed -E "s/ IDENTIFIED BY PASSWORD '[^']*'//" | sort; }
avant="$(droits_board)"
# Compte et schéma « import » seulement : les mots de passe des autres comptes vidés, db-init ne les touche pas.
dc run --rm --no-deps -T -e BOARD_DB_PASSWORD= -e NOTIFICATION_DB_PASSWORD= -e ATTACHMENT_DB_PASSWORD= db-init \
  > "$OUT/logs/db-init.log" 2>&1 || { cat "$OUT/logs/db-init.log"; die "db-init du compte import"; }
expect "droits de board inchangés par db-init" "$([ "$(droits_board)" = "$avant" ] && echo oui || echo non)" oui
sql "GRANT INSERT ON taskora.trello_import_file TO 'board'@'%'" || die "droit INSERT de board"
apres="$(droits_board)"
expect "lignes de droits de board changées" "$(diff <(echo "$avant") <(echo "$apres") | grep -c '^[<>]')" 2
expect "droit ajouté" "$(nombre 'GRANT SELECT, INSERT ON `taskora`.`trello_import_file`' echo "$apres")" 1
t0="$(now)"
dc up -d --no-deps --no-build api > "$OUT/logs/up-dc.log" 2>&1 || die "recréation d'api"
wait_healthy api
dc up -d --no-deps --no-build board >> "$OUT/logs/up-dc.log" 2>&1 || die "recréation de board"
wait_healthy board
dc up -d --no-deps --no-build web >> "$OUT/logs/up-dc.log" 2>&1 || die "recréation de web"
end=$((SECONDS + 120))
until [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE/api/health")" = 200 ]; do
  [ "$SECONDS" -lt "$end" ] || die "web ne répond pas"
  sleep 1
done
ok "api, board et web recréés en $(elapsed "$t0") s"
for k in IMPORT_T1_UPSTREAM IMPORT_T2_UPSTREAM; do expect "$k après migration du fichier d'amonts" "$(amont "$k")" api:80; done
expect "BOARD_T1 conservé" "$(amont BOARD_T1_UPSTREAM)" board:8080
dc run --rm --no-deps -T jwt-public > "$OUT/logs/jwt-public.log" 2>&1 || die "jwt-public"
dc up -d --no-deps --no-build import >> "$OUT/logs/up-dc.log" 2>&1 || { tail -30 "$OUT/logs/up-dc.log"; die "démarrage d'import"; }
wait_healthy import
jeton login
routes "import démarré, rien de basculé" symfony
CR="$OUT/outils/docs/reviews/2000-01-01-repetition-import-t1.md"
porte_rouge "porte sans compte rendu" "aucun compte rendu de répétition"
porte_rouge "porte avec la mémoire de Docker du Mac (7,65 Gio)" "mémoire allouée à Docker" REH_MEMOIRE=8215052288
porte_rouge "porte avec une mémoire de Docker illisible" "mémoire allouée à Docker" REH_MEMOIRE=illisible
echo "# Compte rendu sans verdict" > "$CR"
porte_rouge "porte avec un compte rendu sans verdict" "aucun compte rendu de répétition"
echo "REPETITION_IMPORT_T1=REUSSIE" >> "$CR"
porte_rouge "porte avec un compte rendu sans commit" "ne porte pas sur le commit déployé"
echo "REPETITION_IMPORT_T1_COMMIT=$(git -C "$REPO" rev-parse "$PROD_SHA")" >> "$CR"
porte_rouge "porte avec un compte rendu d'un autre commit" "ne porte pas sur le commit déployé"
printf 'REPETITION_IMPORT_T1=REUSSIE\nREPETITION_IMPORT_T1_COMMIT=%s\n' "$HEAD_SHA" > "$CR"
: > "$OUT/prod/frontend/reh-non-commite.txt"
porte_rouge "porte avec un fichier non commité dans frontend/" "ne porte pas sur le commit déployé"
rm -f "$OUT/prod/frontend/reh-non-commite.txt"
: > "$OUT/prod/backend/reh-non-commite.txt"
porte_rouge "porte avec un fichier non commité dans backend/" "ne porte pas sur le commit déployé"
rm -f "$OUT/prod/backend/reh-non-commite.txt"
echo "# écart de répétition" >> "$OUT/prod/docker-compose.yml"
porte_rouge "porte avec docker-compose.yml modifié" "ne porte pas sur le commit déployé"
git -C "$OUT/prod" checkout -q -- docker-compose.yml || die "remise de docker-compose.yml"
porte_rouge "porte sans la sortie réseau" "réseau de sortie non attaché"

# Sortie réseau (surcouche d'exploitation) et Trello simulé.
tls() {
  local d="$OUT/tls"
  openssl req -x509 -newkey rsa:2048 -nodes -keyout "$PRIVE/ca.key" -out "$d/ca.crt" -days 2 -subj /CN=reh-ca 2> /dev/null &&
    openssl req -newkey rsa:2048 -nodes -keyout "$d/srv.key" -out "$PRIVE/srv.csr" -subj /CN=api.trello.com 2> /dev/null &&
    printf 'subjectAltName=DNS:api.trello.com,DNS:trello.com\n' > "$PRIVE/san" &&
    openssl x509 -req -in "$PRIVE/srv.csr" -CA "$d/ca.crt" -CAkey "$PRIVE/ca.key" -set_serial 1 -out "$d/srv.crt" -days 2 -extfile "$PRIVE/san" 2> /dev/null &&
    chmod 755 "$d" && chmod 644 "$d/ca.crt" "$d/srv.crt" "$d/srv.key"
}
tls || die "certificats du simulateur"
docker run --rm -u 0 --entrypoint keytool -v "$OUT/tls:/w" "$P-import:latest" -importcert -noprompt -alias reh \
  -file /w/ca.crt -keystore /w/truststore.p12 -storetype PKCS12 -storepass changeit > "$OUT/logs/keytool.log" 2>&1 || { cat "$OUT/logs/keytool.log"; die "magasin de confiance de test"; }
sed "s/__CLE__/$TK/" > "$OUT/tls/sim.conf" << 'EOF'
events {}
http {
  log_format trello '$request_method $uri $status';
  access_log /dev/stdout trello;
  map $http_authorization $connu {
    default 0;
    "~oauth_consumer_key=\"__CLE__\"" 1;
  }
  server {
    listen 443 ssl;
    server_name api.trello.com trello.com;
    ssl_certificate /reh/srv.crt;
    ssl_certificate_key /reh/srv.key;
    default_type application/json;
    location = /1/members/me {
      if ($connu = 0) { return 401 '{}'; }
      return 200 '{"fullName":"Compte simulé","username":"simule"}';
    }
    location ~ ^/1/cards/[a-f0-9]+/attachments/[a-f0-9]+/download/ {
      if ($connu = 0) { return 401 '{}'; }
      default_type application/octet-stream;
      return 200 'fichier-simule';
    }
    location / { return 404 '{}'; }
  }
}
EOF
cat > "$OUT/prod/docker-compose.reh-sim.yml" << EOF
services:
  import:
    environment:
      JAVA_TOOL_OPTIONS: -XX:MaxRAMPercentage=37 -XX:+ExitOnOutOfMemoryError -Djavax.net.ssl.trustStore=/reh/truststore.p12 -Djavax.net.ssl.trustStoreType=PKCS12 -Djavax.net.ssl.trustStorePassword=changeit
    volumes:
      - $OUT/tls/truststore.p12:/reh/truststore.p12:ro
  trello-sim:
    image: $P-web
    entrypoint: ["nginx", "-c", "/reh/sim.conf", "-g", "daemon off;"]
    healthcheck:
      disable: true
    volumes:
      - $OUT/tls:/reh:ro
    networks:
      import-egress:
        ipv4_address: 11.214.7.10
        aliases: [api.trello.com, trello.com]
networks:
  import-egress:
    internal: true
    ipam:
      config:
        - subnet: 11.214.7.0/24
EOF
export COMPOSE_FILE="$OUT/prod/docker-compose.yml:$OUT/prod/docker-compose.reh-api.yml:$OUT/prod/docker-compose.import-egress.yml:$OUT/prod/docker-compose.reh-sim.yml"
dc up -d --no-deps --no-build trello-sim import >> "$OUT/logs/up-dc.log" 2>&1 || { tail -30 "$OUT/logs/up-dc.log"; die "sortie réseau et simulateur"; }
wait_healthy import
expect "réseau de sortie interne (aucune route vers Internet)" "$(docker network inspect -f '{{.Internal}}' "${P}_import-egress")" true
# Symfony sur le même réseau, sans recréation, et l'autorité de test ajoutée à son magasin.
docker network connect "${P}_import-egress" "$(cid api)" && docker cp "$OUT/tls/ca.crt" "$(cid api):/tmp/reh-ca.crt" > /dev/null &&
  docker exec -u 0 "$(cid api)" sh -c 'cat /tmp/reh-ca.crt >> /etc/ssl/certs/ca-certificates.crt' || die "api vers le simulateur"
jeton login
appel POST /api/import/trello/check -H 'Content-Type: application/json' --data-binary @"$CREDS"
expect "Symfony joint le simulateur" "$CODE $SERVI $(jq -r .username "$CORPS")" "200 symfony simule"

sql "REVOKE INSERT ON taskora.trello_import_file FROM 'board'@'%'" || die "retrait du droit"
porte_rouge "porte sans le droit INSERT de board" "droits de board sur trello_import_file"
sql "GRANT INSERT ON taskora.trello_import_file TO 'board'@'%'" || die "droit INSERT de board"
porte_rouge "porte avec BOARD_GRANT_TRELLO_IMPORT=off" "BOARD_GRANT_TRELLO_IMPORT" BOARD_GRANT_TRELLO_IMPORT=off
docker update --memory 768m --memory-swap 2g "$(cid board)" > /dev/null || die "docker update de board"
porte_rouge "porte avec board à 768 Mio" "limite mémoire de board"
docker update --memory 1g --memory-swap 2g "$(cid board)" > /dev/null || die "docker update de board"
gs go-import-t1.sh DRY=1
expect "toutes les portes, code" "$RC" 0
dit "portes vertes" "DRY : portes vertes"
expect "amont T1 après DRY" "$(amont IMPORT_T1_UPSTREAM)" api:80
expect "secret passé en argument de curl (session.sh)" "$(grep -c -- '-H "X-Internal-Secret' "$OPS/session.sh")" 0
"${GOENV[@]}" D="$D_IMPORT_DIR" bash -c '. "$1/session.sh" && claim' sh "$OPS" > "$OUT/logs/claim.log" 2>&1
# userId inconnu : 404 « Utilisateur introuvable. », rendu après le contrôle du secret (sinon 401), sans effet.
expect "claim de session.sh : secret reçu, utilisateur inconnu, aucun effet" "$(grep -c '^{"error":"Utilisateur introuvable."} 404$' "$OUT/logs/claim.log")" 1
ligne_web() { # requête statut octets secondes : ligne du journal public de web
  printf '10.0.0.1 - - [%s] "%s HTTP/1.1" %s %s "-" "reh" rt=%s' "$(date -u '+%d/%b/%Y:%H:%M:%S +0000')" "$1" "$2" "$3" "$4"
}
porte_rouge "porte avec un 503 rendu tout de suite" "réponses 5xx" REH_AJOUT="$(ligne_web 'POST /api/import/trello' 503 69 0.004)" REH_AJOUT_DE=web

# ------------------------------------------------------------------ RB2 : bascule, imports pendant la commutation
etape RB2 "bascule T1 par go-import-t1.sh, envoi lent et imports en boucle pendant la commutation"
jeton login
avant="$(tableaux)"
recus_avant="$(recus)"
: > "$OUT/boucle.txt"
lancer bascule-1 go-import-t1.sh REH_LENT="set IMPORT_T1_UPSTREAM=import:8080"
attendre "l'instant de la commutation" test -f "$OUT/marque"
# L'envoi lent part vers l'ancien amont et dure au-delà de la commutation.
curl -s -m 200 --limit-rate 150k -D "$PRIVE/lent.entetes" -o "$PRIVE/lent.corps" -w '%{http_code} %{time_total}\n' -H @"$PRIVE/h-a" \
  -F "file=@$OUT/exports/lent.json;type=application/json" "$BASE/api/import/trello" > "$OUT/lent.txt" &
LENT_PID=$!
(
  trap 'exit 0' TERM
  while [ ! -f "$OUT/boucle.stop" ]; do
    importer "$REF"
    echo "$CODE $SERVI" >> "$OUT/boucle.txt"
    sleep 1
  done
) &
BOUCLE_PID=$!
commutee() { [ "$(amont IMPORT_T1_UPSTREAM)" = import:8080 ]; }
attendre "la commutation" commutee
expect "envoi lent encore en cours après la commutation" "$(kill -0 "$LENT_PID" 2> /dev/null && echo oui || echo non)" oui
sleep 20
touch "$OUT/boucle.stop"
wait "$BOUCLE_PID"
BOUCLE_PID=""
wait "$LENT_PID"
fin_lancement
expect "bascule, code" "$RC" 0
dit "bascule confirmée" "T1 D'IMPORT BASCULEE, contrôles à chaud verts"
dit "rappel du .env avec le retour" "remettre IMPORT_T1_UPSTREAM=api:80 dans le .env"
RETOUR="$(sed -n 's/^Retour arrière : //p' "$G" | tail -1)"
[ -n "$RETOUR" ] || die "commande de retour arrière absente"
expect "amont T1" "$(amont IMPORT_T1_UPSTREAM)" import:8080
expect "envoi lent, code" "$(cut -d' ' -f1 "$OUT/lent.txt")" 201
expect "envoi lent servi par Symfony (ancien amont)" "$(grep -ci '^x-taskora-backend:' "$PRIVE/lent.entetes")" 0
log "envoi lent : $(cut -d' ' -f2 "$OUT/lent.txt") s"
total="$(grep -c . "$OUT/boucle.txt")"
reussis="$(grep -c '^201 ' "$OUT/boucle.txt")"
par_sym="$(grep -c '^201 symfony$' "$OUT/boucle.txt")"
par_imp="$(grep -c '^201 import$' "$OUT/boucle.txt")"
log "boucle : $total imports, $par_sym par Symfony, $par_imp par import-service"
expect "boucle : imports refusés ou perdus" "$((total - reussis))" 0
expect "boucle : les deux amonts ont servi" "$([ "$par_sym" -ge 1 ] && [ "$par_imp" -ge 1 ] && echo oui || echo non)" oui
expect "tableaux créés (boucle et envoi lent, ni perte ni doublon)" "$(($(tableaux) - avant))" $((reussis + 1))
expect "reçus d'import-service" "$(($(recus) - recus_avant))" "$par_imp"
routes "après la bascule" import
ARGS=(essai)
gs check-import-t1.sh
expect "contrôle avant tout essai, code" "$RC" 2
dit "essai exigé" "ESSAI INCOMPLET : finis l'essai et relance"
grep -qE "NON CONFORME|Retour arrière : " "$G" && ko "essai seul incomplet : retour arrière proposé" || ok "essai seul incomplet : ni NON CONFORME ni retour arrière"
ARGS=(essai)
gs check-import-t1.sh REH_LOGS=echec REH_LOGS_DE=import
expect "essai incomplet et journal illisible, code" "$RC" 1
dit "vraie erreur : NON CONFORME" "CONTROLE essai : NON CONFORME"
dit "vraie erreur : commande de retour" "Retour arrière : "

# ------------------------------------------------------------------ RB3 : essai simulé
essai() { # les trois gestes de l'essai réel du plan §5, par l'API ; pose TABLEAU
  local fichiers
  importer "$REF"
  expect "essai : petit export importé" "$CODE $SERVI" "201 import"
  TABLEAU="$(jq -r .boardId "$CORPS")"
  fichiers="$(jq -r .report.files "$CORPS")"
  appel GET "/api/boards/$TABLEAU"
  expect "essai : tableau ouvert" "$CODE" 200
  appel GET "/api/boards/$TABLEAU/trello-files"
  expect "essai : fichiers en attente lus par Symfony" "$CODE $SERVI $(jq -r .pending "$CORPS")" "200 symfony $fichiers"
  expect "essai : l'export porte des fichiers" "$([ "$fichiers" -ge 1 ] && echo oui || echo non)" oui
  importer "$OUT/exports/refuse.json"
  expect "essai : export refusé" "$CODE $SERVI $(jq -r .error "$CORPS")" "400 import Ce fichier n'est pas un export JSON de tableau Trello."
  appel POST /api/import/trello/check -H 'Content-Type: application/json' --data-binary @"$FAUX"
  expect "essai : « Vérifier » avec de faux identifiants" "$CODE $SERVI $(jq -r .error "$CORPS")" "422 import $REFUS_TRELLO"
  ARGS=(essai)
  gs check-import-t1.sh
  expect "contrôle après essai, code" "$RC" 0
  dit "contrôle conforme" "CONTROLE essai : CONFORME"
}
etape RB3 "essai réel simulé par l'API, puis contrôle"
importer "$REF"
expect "import, puis ouverture d'un AUTRE tableau" "$CODE $SERVI" "201 import"
appel GET "/api/boards/$REFB"
ARGS=(essai)
gs check-import-t1.sh
expect "contrôle sans le tableau importé ouvert, code" "$RC" 2
dit "le tableau de référence ne compte pas" "tableaux importés ouverts 0"
dit "« Vérifier » pas encore joué" "« Vérifier » refusé (422) 0"
essai
ARGS=(essai)
gs check-import-t1.sh REH_AJOUT="Terminating due to java.lang.OutOfMemoryError: Java heap space" REH_AJOUT_DE=import
expect "manque de mémoire dans le journal d'import, code" "$RC" 1
dit "manque de mémoire vu" "ROUGE : manque de mémoire"
appel POST /api/import/trello/check -H 'Content-Type: application/json' --data-binary @"$CREDS"
expect "« Vérifier » par import-service, à travers la sortie réseau (Trello simulé)" "$CODE $SERVI $(jq -r .username "$CORPS")" "200 import simule"
# Copie par Symfony des fichiers d'un tableau importé par import-service (plan §1).
importer "$REF"
expect "copie : import par import-service" "$CODE $SERVI" "201 import"
C="$(jq -r .boardId "$CORPS")"
f="$(jq -r .report.files "$CORPS")"
pend="$f"
for _ in 1 2 3 4 5; do
  [ "$pend" != 0 ] || break
  appel POST "/api/boards/$C/trello-files/transfer" -H 'Content-Type: application/json' --data-binary @"$CREDS"
  [ "$CODE" = 200 ] || break
  pend="$(jq -r .pending "$CORPS")"
done
expect "copie par Symfony : réponse" "$CODE $SERVI" "200 symfony"
expect "copie : en attente, copiés, en échec, total" "$(jq -r '"\(.pending) \(.done) \(.failed) \(.total)"' "$CORPS")" "0 $f 0 $f"
pj="FROM taskora.attachment a JOIN taskora.card c ON c.id = a.card_id WHERE c.board_id = $C"
expect "copie : pièces jointes en base" "$(sql "SELECT COUNT(*) $pj")" "$f"
cle="$(sql "SELECT a.storage_key $pj ORDER BY a.id LIMIT 1")"
expect "copie : contenu relu par l'application" "$(curl -s -m 30 -H @"$PRIVE/h-a" "$BASE/uploads/$cle")" "fichier-simule"

# Second import pendant qu'un premier tient la place : envoi lent DIRECT à import-service (nginx tamponne les
# envois, qui ne tiendraient pas la place). Le 503 rendu après 20 s est compté à part, pas en rouge.
dc exec -T web sh -c 'umask 077; cat > /tmp/reh-h' < "$PRIVE/h-a" && dc exec -T web sh -c 'cat > /tmp/reh-lent.json' < "$OUT/exports/lent.json" || die "copie vers web"
dc exec -T web curl -s -m 200 --limit-rate 60k -o /dev/null -w '%{http_code}' -H @/tmp/reh-h \
  -F 'file=@/tmp/reh-lent.json;type=application/json' http://import:8080/api/import/trello > "$OUT/occupant.txt" &
OCCUPANT_PID=$!
sleep 5
t0="$(now)"
importer "$REF"
expect "second import pendant un import en cours" "$CODE $SERVI $(jq -r .error "$CORPS")" "503 import Un autre import est en cours. Réessayez dans une minute."
log "503 rendu après $(elapsed "$t0") s"
wait "$OCCUPANT_PID"
expect "l'import en cours aboutit" "$(cat "$OUT/occupant.txt")" 201
dc exec -T web rm -f /tmp/reh-h /tmp/reh-lent.json
# L'import en cours est parti en direct : sur l'entrée, aucun 201 ni 400 ne suit encore le 503.
ARGS=(essai)
gs check-import-t1.sh
expect "503 sans import abouti après lui : code" "$RC" 1
dit "import bloqué vu" "ROUGE : import bloqué"
importer "$REF"
expect "import suivant par l'entrée" "$CODE $SERVI" "201 import"
ARGS=(essai)
gs check-import-t1.sh
expect "contrôle après un 503 d'import en cours, code" "$RC" 0
dit "503 compté à part" "503 « import en cours » (à part) : 1"
dit "aucun autre 5xx" "; 5xx : 0 ;"
for cas in "POST /api/import/trello|503|69|0.004" "POST /api/import/trello|503|197|20.100" "GET /api/boards|503|69|20.100" "POST /api/import/trello/check|502|69|20.100"; do
  IFS='|' read -r requete statut octets duree <<< "$cas"
  ARGS=(essai)
  gs check-import-t1.sh REH_AJOUT="$(ligne_web "$requete" "$statut" "$octets" "$duree")" REH_AJOUT_DE=web
  expect "vrai 5xx ($requete $statut, $octets octets, $duree s) : code" "$RC" 1
  dit "vrai 5xx vu à côté du 503 d'import en cours" "ROUGE : 1 réponses 5xx"
done

OCCUPE="$(ligne_web 'POST /api/import/trello' 503 69 20.100)"
abouti() { ligne_web 'POST /api/import/trello' "$1" 69 0.200; }
occupes() { # libellé code_attendu lignes_ajoutées_au_journal_de_web
  ARGS=(essai)
  gs check-import-t1.sh REH_AJOUT="$3" REH_AJOUT_DE=web
  expect "$1, code" "$RC" "$2"
}
occupes "503 d'import en cours après le dernier import abouti" 1 "$OCCUPE"
dit "503 non suivi : import bloqué" "ROUGE : import bloqué"
occupes "503 suivi d'un 201" 0 "$OCCUPE
$(abouti 201)"
occupes "503 suivi d'un 400" 0 "$OCCUPE
$(abouti 400)"
occupes "trois 503 (dont celui de RB3), puis un 201" 0 "$OCCUPE
$OCCUPE
$(abouti 201)"
occupes "quatre 503, même suivis d'un 201" 1 "$OCCUPE
$OCCUPE
$OCCUPE
$(abouti 201)"
dit "au-delà de trois : import bloqué" "ROUGE : import bloqué"
# Les refus se comptent par heure glissante : quatre refus étalés sur la surveillance ne sont pas un blocage.
occupe_il_y_a() { # secondes : un refus daté d'autant dans le passé
  printf '10.0.0.1 - - [%s] "POST /api/import/trello HTTP/1.1" 503 69 "-" "reh" rt=20.100' \
    "$(perl -MPOSIX=strftime -e 'print strftime("%d/%b/%Y:%H:%M:%S +0000", gmtime(time - $ARGV[0]))' "$1")"
}
occupes "quatre 503 étalés sur cinq heures, puis un 201" 0 "$(occupe_il_y_a 18000)
$(occupe_il_y_a 14400)
$(occupe_il_y_a 10800)
$(occupe_il_y_a 7200)
$(abouti 201)"
occupes "trois 503 anciens d'une heure au plus, plus celui de RB3" 1 "$(occupe_il_y_a 1800)
$(occupe_il_y_a 900)
$(occupe_il_y_a 60)
$(abouti 201)"
# A chaud : un import encore en cours est attendu avant d'être jugé bloqué.
rm -f "$OUT/import-abouti"
(sleep 15; : > "$OUT/import-abouti") &
ATTENDU_PID=$!
ARGS=(essai)
gs check-import-t1.sh IMPORT_ATTENTE_S=120 REH_AJOUT="$OCCUPE" REH_AJOUT_DE=web REH_SUITE="$(abouti 201)" REH_SUITE_SI="$OUT/import-abouti"
wait "$ATTENDU_PID"
expect "import encore en cours, abouti pendant l'attente : code" "$RC" 0
dit "attente annoncée" "attente de sa fin"
ARGS=(essai)
gs check-import-t1.sh REH_AJOUT="$OCCUPE" REH_AJOUT_DE=web
expect "import toujours pas abouti au bout de l'attente, code" "$RC" 1
dit "attente bornée, puis bloqué" "attente de sa fin"
dit "bloqué après l'attente" "ROUGE : import bloqué"
# Ligne de journal d'api telle que Symfony l'écrit : refus d'un utilisateur (400, 409, 422 : niveau 400), puis 500.
REFUS_4XX='{"message":"Uncaught PHP Exception Reh\\HttpException: \"refus\" at Reh.php line 1","context":{},"level":400,"level_name":"ERROR","channel":"request","datetime":"reh"}'
ERREUR_500='{"message":"Uncaught PHP Exception RuntimeException: \"panne\" at Reh.php line 1","context":{},"level":500,"level_name":"CRITICAL","channel":"request","datetime":"reh"}'
ARGS=(essai)
gs check-import-t1.sh REH_AJOUT="$REFUS_4XX" REH_AJOUT_DE=api
expect "refus 400 ajouté au journal d'api, code" "$RC" 0
ARGS=(essai)
gs check-import-t1.sh REH_AJOUT="$ERREUR_500" REH_AJOUT_DE=api
expect "500 non intercepté dans le journal d'api, code" "$RC" 1
dit "500 compté" "api (Uncaught, CRITICAL) 1"
# Symfony journalise ce 400 en « Uncaught … BadRequestHttpException » de niveau 400 : un refus, pas une erreur.
appel POST "/api/boards/$TABLEAU/trello-files/transfer" -H 'Content-Type: application/json' --data '{}'
expect "transfert toujours sur Symfony (identifiants mal formés, aucun appel)" "$CODE $SERVI" "400 symfony"
dc logs --no-color --no-log-prefix api > "$PRIVE/api-400.log" 2>&1 || ko "journal d'api illisible"
expect "le refus est bien au journal d'api" "$([ "$(grep -c '"message":"Uncaught PHP Exception .*"level":400,"level_name":"ERROR","channel":"request",' "$PRIVE/api-400.log")" -ge 1 ] && echo oui || echo non)" oui
ARGS=(essai)
gs check-import-t1.sh
expect "contrôle après un refus d'utilisateur chez Symfony, code" "$RC" 0
dit "refus 400 non compté" "api (Uncaught, CRITICAL) 0"

# ------------------------------------------------------------------ RB4 : retour arrière
etape RB4 "retour arrière par la commande affichée"
t0="$(now)"
"${GOENV[@]}" bash -c "$RETOUR" > "$OUT/logs/retour-arriere.log" 2>&1 && ok "commande de retour jouée en $(elapsed "$t0") s" || ko "commande de retour en échec"
expect "amont T1" "$(amont IMPORT_T1_UPSTREAM)" api:80
routes "après le retour" symfony
# Le tableau importé par import-service reste, lu de la même façon par board-service et par Symfony.
resume() { jq -cS '{lists: (.lists | length), cards: ([.lists[].cards | length] | add), files: .trelloFiles}' "$1"; }
appel GET "/api/boards/$TABLEAU"
expect "tableau importé, lu par board-service" "$CODE" 200
r1="$(resume "$CORPS")"
CODE="$(curl -s -m 30 -o "$CORPS" -w '%{http_code}' -H @"$PRIVE/h-a" "http://127.0.0.1:$A_PORT/api/boards/$TABLEAU")"
expect "tableau importé, lu par Symfony" "$CODE" 200
expect "listes, cartes et fichiers identiques" "$(resume "$CORPS")" "$r1"

# ------------------------------------------------------------------ RB5 : Symfony reprend
etape RB5 "Symfony reprend le tableau importé par import-service et importe à nouveau"
appel DELETE "/api/boards/$TABLEAU/trello-files"
expect "Symfony « laisse sur Trello » les fichiers en attente" "$CODE $(jq -r .pending "$CORPS")" "200 0"
importer "$REF"
expect "import par Symfony après retour" "$CODE $SERVI" "201 symfony"
s="$(jq -r .boardId "$CORPS")"
appel GET "/api/boards/$s"
expect "son tableau, lu par board-service" "$CODE" 200

# ------------------------------------------------------------------ RB6 : verify
etape RB6 "verify après retour (import et board)"
"${GOENV[@]}" bash -c 'cd "$TASKORA_CHECKOUT" && docker compose --profile import run --rm --no-deps -T -v "$1:/verify" import --import.verify=check --import.verify.baseline-file=/verify/baseline.json' \
  sh "$D_IMPORT_DIR/verify-i1" > "$OUT/logs/verify-import-rb6.log" 2>&1
expect "verify=check d'import, code" "$?" 0
log "$(grep -E '^V-I' "$OUT/logs/verify-import-rb6.log" | tr '\n' ' ')"
"${GOENV[@]}" bash -c 'cd "$TASKORA_CHECKOUT" && docker compose --profile board run --rm --no-deps -T -v "$1:/verify" board --board.verify=check --board.verify.baseline-file=/verify/baseline.json' \
  sh "$D_IMPORT_DIR/verify-board-i1" > "$OUT/logs/verify-board-rb6.log" 2>&1
expect "verify=check de board, code" "$?" 0

# ------------------------------------------------------------------ RB7 : seconde bascule
etape RB7 "seconde bascule, essai et contrôle"
gs go-import-t1.sh DRY=1 REH_AJOUT="$(ligne_web 'POST /api/import/trello' 503 69 20.100)
$(ligne_web 'POST /api/import/trello' 201 69 0.200)" REH_AJOUT_DE=web
expect "porte avec un 503 d'import en cours suivi d'un 201, code" "$RC" 0
dit "porte : 503 retranché des 5xx" "5xx hors EN1 des notifications: 0"
porte_rouge "porte avec un import bloqué" "import bloqué" REH_AJOUT="$(ligne_web 'POST /api/import/trello' 503 69 20.100)" REH_AJOUT_DE=web
jeton login
t0="$(now)"
gs go-import-t1.sh
expect "seconde bascule, code" "$RC" 0
dit "seconde bascule confirmée" "T1 D'IMPORT BASCULEE, contrôles à chaud verts"
dit "porte d'état : le 503 d'import en cours est affiché à part" "503 d'import en cours (à part) : 1"
log "bascule complète (portes, sauvegarde, références, contrôles) : $(elapsed "$t0") s"
expect "amont T1" "$(amont IMPORT_T1_UPSTREAM)" import:8080
routes "seconde bascule" import
essai

# ------------------------------------------------------------------ RB8 : journaux, puis pannes
etape RB8 "journaux"
dc logs --no-color web api board identity notification import > "$PRIVE/services.log" 2>&1 || ko "journaux des services illisibles"
expect "secrets, clé et jeton Trello dans les journaux" "$(grep -cFf "$PRIVE/secrets" "$PRIVE/services.log")" 0
expect "jetons dans les journaux" "$(grep -cE 'eyJ[A-Za-z0-9_-]{10,}\.eyJ' "$PRIVE/services.log")" 0
expect "adresses e-mail dans les journaux d'import et de web" "$(grep -E "^(import|web)-1 " "$PRIVE/services.log" | grep -c '@exemple\.test')" 0
for t in "${TITRES[@]}"; do
  expect "titre d'export dans les journaux d'import, board et web" "$(grep -E "^(import|board|web)-1 " "$PRIVE/services.log" | grep -cF -- "$t")" 0
done
expect "ERROR d'import" "$(nombre ' ERROR ' docker logs "$(cid import)")" 0
if W="$(docker logs "$(cid web)" 2>&1)"; then x="$(grep -cE '" 5[0-9]{2} ' <<< "$W")"; else x=illisible; fi
expect "5xx de web (le seul 503 d'import en cours de RB3)" "$x" 1
if W="$(docker logs "$(cid web)" 2>&1)"; then x="$(grep -cE '"POST /api/import/trello HTTP/[^"]*" 503 69 ' <<< "$W")"; else x=illisible; fi
expect "ce 5xx est le 503 d'import en cours" "$x" 1

etape PANNES "import puis board arrêtés, bascules interrompues : rien ne reste sur import-service"
"${GOENV[@]}" bash -c "$RETOUR" > "$OUT/logs/retour-avant-pannes.log" 2>&1 || die "retour avant les pannes"
expect "amont T1 avant les pannes" "$(amont IMPORT_T1_UPSTREAM)" api:80

docker stop "$(cid import)" > /dev/null
gs go-import-t1.sh
expect "P1 import arrêté avant la bascule, code" "$RC" 1
dit "P1 refus" "import-service absent ou non sain"
expect "P1 amont T1" "$(amont IMPORT_T1_UPSTREAM)" api:80
docker start "$(cid import)" > /dev/null
wait_healthy import

fenetre() { # nom [VAR=val...] : lance la bascule et attend la commutation
  local nom=$1
  shift
  lancer "$nom" go-import-t1.sh "$@"
  attendre "la ligne T0" grep -q '^T0=' "$G"
  attendre "la commutation" commutee
  sleep 10
}
fin_fenetre() {
  fin_lancement
  dit "retour arrière déclenché" "== RETOUR ARRIERE"
  dit "retour confirmé" "T1 d'import de nouveau servie par Symfony."
  expect "amont T1" "$(amont IMPORT_T1_UPSTREAM)" api:80
  importer "$REF"
  expect "import servi par Symfony" "$CODE $SERVI" "201 symfony"
}
jeton login
fenetre P2-interruption
kill -INT -- "-$GO_PID"
fin_fenetre
expect "P2 bascule interrompue (Ctrl-C), code" "$RC" 130

fenetre P3-double-interruption REH_LENT="set IMPORT_T1_UPSTREAM=api:80"
kill -INT -- "-$GO_PID"
retour_en_cours
fin_fenetre
expect "P3 second Ctrl-C et fermeture du terminal pendant le retour, code" "$RC" 130

fenetre P4-arret-pendant-la-fenetre
t0="$(now)"
docker stop "$(cid import)" > /dev/null
fin_fenetre
expect "P4 import arrêté pendant la fenêtre, code" "$RC" 1
log "P4 : de l'arrêt du service au retour sur Symfony : $(elapsed "$t0") s (attente de fin de fenêtre comprise)"
dit "P4 rouge vu par les contrôles" "ROUGE : "
docker start "$(cid import)" > /dev/null
wait_healthy import

# P5 : import-service arrêté alors que T1 est basculée.
dc exec -T web taskora-upstream set IMPORT_T1_UPSTREAM=import:8080 > /dev/null || die "routage de T1"
docker stop "$(cid import)" > /dev/null
avant="$(tableaux)"
sleep 11 # nginx garde l'adresse d'un amont 10 s
importer "$REF"
expect "P5 import avec import-service arrêté" "$CODE" 502
expect "P5 rien n'est écrit" "$(tableaux)" "$avant"
ARGS=(essai)
gs check-import-t1.sh
expect "P5 contrôle, code" "$RC" 1
dit "P5 NON CONFORME" "CONTROLE essai : NON CONFORME"
"${GOENV[@]}" bash -c "$RETOUR" > "$OUT/logs/retour-p5.log" 2>&1 && ok "P5 retour joué, import-service toujours arrêté" || ko "P5 retour en échec"
importer "$REF"
expect "P5 import après retour" "$CODE $SERVI" "201 symfony"
docker start "$(cid import)" > /dev/null
wait_healthy import

# P6 : board-service arrêté alors que T1 est basculée.
dc exec -T web taskora-upstream set IMPORT_T1_UPSTREAM=import:8080 > /dev/null || die "routage de T1"
sleep 11
importer "$REF"
expect "P6 import avant l'arrêt de board" "$CODE $SERVI" "201 import"
avant="$(tableaux)"
recus_avant="$(recus)"
docker stop "$(cid board)" > /dev/null
sleep 11
importer "$REF"
expect "P6 import avec board-service arrêté" "$CODE $SERVI" "500 import"
expect "P6 rien n'est écrit (tableaux)" "$(tableaux)" "$avant"
expect "P6 rien n'est écrit (reçus)" "$(recus)" "$recus_avant"
"${GOENV[@]}" bash -c "$RETOUR" > "$OUT/logs/retour-p6.log" 2>&1 && ok "P6 retour joué, board toujours arrêté" || ko "P6 retour en échec"
importer "$REF"
expect "P6 après retour, Symfony importe sans board" "$CODE $SERVI" "201 symfony"
docker start "$(cid board)" > /dev/null
wait_healthy board
sleep 11
s="$(jq -r .boardId "$CORPS")"
appel GET "/api/boards/$s"
expect "P6 tableau lu au redémarrage de board" "$CODE" 200
exit 0
