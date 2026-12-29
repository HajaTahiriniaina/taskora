#!/bin/bash
# Gardes de go-retrait.sh (retrait de Symfony, gestes 1 à 5) et blocs de docs/ops/commandes-retrait-symfony.md,
# avec des bouchons : aucune commande Docker réelle, aucune production, aucun secret. Tout est dans un dossier
# temporaire créé ici. A jouer sous macOS (bash 3.2, date BSD) : /bin/bash test-gardes-retrait.sh
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les bouchons
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
date -j -f %s 0 +%s > /dev/null 2>&1 || { echo "ECHEC date BSD (macOS) requise"; exit 1; }
T=$(mktemp -d "${TMPDIR:-/tmp}/test-retrait.XXXXXX") || exit 1
T=$(cd "$T" && pwd -P)
ko=0
ok() { echo "OK    $*"; }
bad() { echo "ECHEC $*"; ko=1; }
expect() { if [ "$2" = "$3" ]; then ok "$1"; else bad "$1 : « $2 », attendu « $3 »"; fi; }
dit() { if grep -qF -- "$3" <<< "$2"; then ok "$1"; else bad "$1 : « $3 » absent de : $2"; fi; }

PROJ=taskora-retrait-test
S="$T/stub"
mkdir -p "$T/shims" "$S" "$T/home"
G=(git -c user.name=t -c user.email=t@exemple.test -c commit.gpgsign=false)
"${G[@]}" init -q --bare "$T/origin.git" || exit 1
"${G[@]}" clone -q "$T/origin.git" "$T/src" 2> /dev/null || exit 1
cd "$T/src" || exit 1
mkdir -p docs/ops/scripts services/gateway frontend docker/attachment-init
for f in go-retrait.sh commun-retrait.sh session.sh precontrole.sh recette.sh; do
  cp "$OPS/$f" docs/ops/scripts/ || bad "$f absent"
done
echo un > services/gateway/Dockerfile
echo un > frontend/Dockerfile
echo un > docker/attachment-init/Dockerfile
echo avant > docker-compose.yml
"${G[@]}" add -A && "${G[@]}" commit -q -m depart && "${G[@]}" push -q origin HEAD:main || exit 1
DEPART=$(git rev-parse HEAD)
echo apres > docker-compose.yml
"${G[@]}" commit -q -am cible && "${G[@]}" push -q origin HEAD:main || exit 1
CIBLE=$(git rev-parse HEAD)
"${G[@]}" clone -q "$T/origin.git" "$T/prod" 2> /dev/null || exit 1

cat > "$T/shims/docker" << 'STUB'
#!/bin/sh
# Etat dans $S : img-<service> (image du conteneur), latest-<service>, api (marche|arrete|absent), amonts.
S=${STUB_DIR:?}
P=$STUB_PROJET
a="$*"
echo "docker $a" >> "$S/appels"
lu() { cat "$S/$1" 2> /dev/null || echo "$2"; }
svc_de() { x=${1#"$P"-}; echo "${x%-1}"; }
case "$1" in
  version) exit 0 ;;
  info) echo 17179869184 ;;
  ps)
    case "$a" in
      *-api-1*)
        case "$(lu api marche)" in
          marche) echo abc ;;
          arrete) case "$a" in "ps -aq "*) echo abc ;; esac ;;
        esac ;;
    esac ;;
  volume) printf 'db_data\njwt_keys\nuploads\nweb_upstreams\n'; [ ! -f "$S/volume-neuf" ] || [ "$(lu api marche)" != absent ] || echo en_trop ;;
  build) for x in "$@"; do case "$x" in *:retrait-*) s=${x%:*}; echo "sha256:neuf-${s#"$P"-}" > "$S/tag-${x#"$P"-}" ;; esac; done ;;
  image)
    ref=$3
    case "$ref" in
      "$P"-*:avant-retrait) s=${ref%:*}; lu "avant-${s#"$P"-}" "" | grep . ;;
      "$P"-*:retrait-*) cat "$S/tag-${ref#"$P"-}" 2> /dev/null ;;
      *) echo x ;;
    esac ;;
  tag)
    src=$2 dst=$3
    s=${dst%:*}; s=${s#"$P"-}
    case "$src" in
      "$P"-*:avant-retrait) v=$(lu "avant-$s" x) ;;
      "$P"-*:retrait-*) v=$(cat "$S/tag-${src#"$P"-}") ;;
      *) v=$src ;;
    esac
    case "$dst" in *:avant-retrait) echo "$v" > "$S/avant-$s" ;; *:latest) echo "$v" > "$S/latest-$s" ;; esac ;;
  logs)
    case "$a" in
      *-web-1*) echo '10.0.0.1 - - [x] "GET / HTTP/1.1" 200 12' ;;
      *-gateway-1*) echo '- - GET /api/health 200 IDENTITY 3ms' ;;
      *-api-1*) cat "$S/journal-api" 2> /dev/null || echo 'info rien' ;;
    esac ;;
  inspect)
    case "$a" in
      *config_files*) echo "$STUB_PROD/docker-compose.yml"; exit 0 ;;
    esac
    c=$2 s=$(svc_de "$2")
    if [ "$s" = api ] && [ "$(lu api marche)" = absent ]; then exit 1; fi
    r=true
    if [ "$s" = api ] && [ "$(lu api marche)" = arrete ]; then r=false; fi
    case "$a" in
      *started=*) echo "/$c started=x running=$r restarts=0 health=healthy" ;;
      *Mounts*) case "$a" in *nginx*) echo vol_amonts ;; *) echo vol_jwt ;; esac ;;
      *'{{.Id}} {{.State.StartedAt}}'*) echo "id-$s $(lu "vie-$s" 1)" ;;
      *'{{.State.Running}}'*) echo "$r healthy" ;;
      *'{{.State.StartedAt}}'*) echo 2026-01-01T00:00:00.000000000Z ;;
      *'{{.Image}}'*) lu "img-$s" "sha256:vieux-$s" ;;
      *) echo x ;;
    esac ;;
  start) echo marche > "$S/api" ;;
  stop) [ ! -f "$S/stop-ko" ] || exit 1; echo arrete > "$S/api" ;;
  rm)
    case "$a" in *-api-1*) echo absent > "$S/api" ;; esac ;;
  run)
    case "$a" in
      *"--entrypoint taskora-upstream"*) cat "$S/amonts-image" 2> /dev/null || cat "$S/amonts" ;;
      *"--entrypoint tar"*) cat "$STUB_TAR" ;;
      *) exit 0 ;;
    esac ;;
  exec)
    case "$a" in
      *"-api-1 cat /proc/net/tcp"*) echo "  sl  local_address rem_address   st"; cat "$S/tcp" 2> /dev/null; exit 0 ;;
      *"-N -B"*) cat > /dev/null; printf 'CNT\ttaskora.a\t%s\nTAB\ttaskora.a\n' "$(lu restaurees 3)" ;;
      *) exit 0 ;;
    esac ;;
  compose)
    case "$a" in
      *"config -q"*) exit 0 ;;
      *"config --format json"*) printf '{"services":{"web":{"environment":{"IDENTITY_UPSTREAM":"%s","API_GATEWAY_UPSTREAM":"gateway:8080"}}}}\n' "$(lu env-identity identity:8080)" ;;
      *"taskora-upstream show"*) cat "$S/amonts" ;;
      *"taskora-upstream set"*)
        for x in "$@"; do :; done
        sed "s|^${x%%=*}=.*|$x|" "$S/amonts" > "$S/amonts.n" && mv "$S/amonts.n" "$S/amonts" ;;
      *"cat /etc/nginx/taskora-upstreams/upstreams.conf"*) cat "$S/amonts" ;;
      *mariadb-dump*) echo '-- contenu'; echo '-- Dump completed on x' ;;
      *mariadb*)
        case "$a" in
          *"table_schema='taskora'"*) lu nb-tables 20 ;;
          *data_length*) echo 1000 ;;
          *"select concat(table_schema"*) echo taskora.a ;;
          *"'CNT'"*) printf 'CNT\ttaskora.a\t3\n' ;;
          *) echo 0 ;;
        esac ;;
      # « up -d » de toute la pile, simulé : avec les dépendances, docker compose attend sans fin les services
      # à exécution unique (vu en CI, geste 5) ; il se simule donc sur les services durables, sans dépendances.
      *--dry-run*"--no-deps --no-build database converter web identity board attachment notification import gateway")
        echo " Container $P-web-1  Running"; [ ! -f "$S/recree" ] || echo " Container $P-board-1  Recreate" ;;
      *--dry-run*"--no-deps"*)
        for x in "$@"; do :; done
        echo " Container $P-$x-1  Recreate"; [ ! -f "$S/trop" ] || echo " Container $P-attachment-1  Recreate" ;;
      *--dry-run*) echo "simulation sans fin (dépendances à exécution unique)" >&2; exit 1 ;;
      *" up "*)
        for x in "$@"; do :; done
        case "$x" in
          api) echo marche > "$S/api" ;;
          *) lu "latest-$x" "sha256:vieux-$x" > "$S/img-$x" ;;
        esac ;;
      *) exit 0 ;;
    esac ;;
  *) exit 0 ;;
esac
STUB
cat > "$T/shims/curl" << 'STUB'
#!/bin/sh
S=${STUB_DIR:-/nonexistent}
for u in "$@"; do :; done
forme=""
prec=""
for x in "$@"; do [ "$prec" != -w ] || forme=$x; prec=$x; done
rep() { case "$forme" in ' %{http_code}') printf '%s %s' "$2" "$1" ;; '%{http_code}') printf '%s' "$1" ;; *) printf '%s' "$2" ;; esac; }
case "$u" in
  */api/health) rep "$(cat "$S/sante" 2> /dev/null || echo 200)" '{}' ;;
  */api/boards) rep 401 '{}' ;;
  */api/auth/login) cat > /dev/null; printf '{"token":"jeton-factice"}' ;;
  */api/retrait-route-inconnue) rep 404 "$(cat "$S/corps404" 2> /dev/null || echo '{"error":"Ressource introuvable."}')" ;;
  */uploads/*) rep 404 '' ;;
  */) rep 200 page ;;
  *) rep 000 '' ;;
esac
STUB
printf '#!/bin/sh\necho motdepasse-factice\n' > "$T/shims/security"
printf '#!/bin/sh\necho "{ sec = 1000000000, usec = 0 }"\n' > "$T/shims/sysctl"
printf '#!/bin/sh\necho "Filesystem 1G-blocks Used Available"; echo "x 500 100 400"\n' > "$T/shims/df"
printf '#!/bin/sh\nshift\nexec "$@"\n' > "$T/shims/timeout"
chmod +x "$T/shims/"*
: > "$T/private.pem"
tar -C "$T" -cf "$T/jwt.tar" private.pem

amonts() {
  for k in IDENTITY:identity BOARD_T1:board BOARD_T2:board BOARD_T3:board BOARD_T4:board BOARD_T5:board \
    ATTACHMENT_T1:attachment ATTACHMENT_T2:attachment ATTACHMENT_T3:attachment ATTACHMENT_T4:attachment \
    NOTIFICATION_T1:notification NOTIFICATION_T2:notification NOTIFICATION_T3:notification IMPORT_T1:import IMPORT_T2:import; do
    echo "${k%:*}_UPSTREAM=${k#*:}:8080"
  done
  echo TRASH_PURGE_OWNER=board
  echo API_GATEWAY_UPSTREAM=gateway:8080
}
D="$T/d"
neuf() { # pile et état d'avant tout geste
  rm -rf "${S:?}" "${D:?}"
  mkdir -p "$S" "$D"
  amonts > "$S/amonts"
  git -C "$T/prod" checkout -q -f --detach "$DEPART"
}
jouer() { # jouer "ARGS" [VAR=val...] ; sortie dans $O, code dans $R
  local args=$1
  shift
  : >> "$S/appels"
  # shellcheck disable=SC2086 # arguments à découper
  O=$(cd "$T/home" && env -i HOME="$T/home" TMPDIR="${TMPDIR:-/tmp}" PATH="$T/shims:/usr/bin:/bin:/usr/sbin:/sbin" \
    LANG=en_US.UTF-8 DOCKER_HOST=unix:///nonexistent STUB_DIR="$S" STUB_PROD="$T/prod" STUB_PROJET="$PROJ" STUB_TAR="$T/jwt.tar" \
    TASKORA_PROJECT="$PROJ" TASKORA_CHECKOUT="$T/prod" TASKORA_URL=http://127.0.0.1:1 PRECONTROLE_MIN_H=0 \
    RECETTE_EMAIL=recette@exemple.test D_RETRAIT="$D" RETRAIT_ATTENTE_S=4 RETRAIT_OBSERVATION_S=1 RETRAIT_BORNE_S=20 \
    "$@" /bin/bash "$T/src/docs/ops/scripts/go-retrait.sh" $args 2>&1 < /dev/null)
  R=$?
}
changements() { grep -cE '^docker (build|tag|stop|start|rm) |^docker compose .* up -d|taskora-upstream set' "$S/appels" | tail -n 1; }
simules() { grep -cE '^docker compose .*--dry-run' "$S/appels" | tail -n 1; }
tete() { git -C "$T/prod" rev-parse HEAD; }
img() { cat "$S/img-$1" 2> /dev/null || echo "sha256:vieux-$1"; }
api_est() { cat "$S/api" 2> /dev/null || echo marche; }
amont_api() { sed -n 's/^API_GATEWAY_UPSTREAM=//p' "$S/amonts"; }
reussit() { expect "$1 : code" "$R" 0; dit "$1 : verdict" "$O" "$2"; }
refuse() { expect "$1 : code" "$R" 1; dit "$1 : motif" "$O" "$2"; expect "$1 : rien de changé" "$(changements)" 0; }
jusqua() { # jusqua GESTE : joue preparer puis les gestes, jusqu'à celui-ci compris
  neuf
  local g
  jouer "preparer $CIBLE"
  [ "$R" = 0 ] || { bad "préparation : $O"; return 1; }
  for g in sauvegarde gateway web arret-api supprime-api; do
    [ "$1" = preparer ] && return 0
    jouer "$g"
    [ "$R" = 0 ] || { bad "geste $g : $O"; return 1; }
    [ "$g" != "$1" ] || break
  done
  : > "$S/appels"
}

# ---------------------------------------------------------------- usage et portes
neuf
for a in "" "retour" "retour sauvegarde" "preparer" "gateway x"; do
  jouer "$a"
  expect "usage « $a » : code" "$R" 1
  dit "usage « $a »" "$O" "usage : go-retrait.sh"
done
jouer "preparer 0000000000000000000000000000000000000000"
refuse "commit inconnu" "inconnu"
jouer gateway
refuse "rien de préparé" "rien de préparé"
jouer "preparer $CIBLE" DRY=1
reussit "préparer DRY" "DRY : portes vertes"
expect "préparer DRY : rien de changé" "$(changements)" 0
jusqua preparer
expect "préparer : checkout inchangé" "$(tete)" "$DEPART"
expect "préparer : aucune recréation" "$(grep -c ' up -d' "$S/appels")" 0
jouer web
refuse_web=$R
expect "web avant gateway : refus" "$refuse_web" 1
dit "web avant gateway : motif" "$O" "geste 2 (gateway) non fait"
jouer gateway
dit "gateway sans sauvegarde : motif" "$O" "geste 1 (sauvegarde) non fait"
echo 19 > "$S/nb-tables"
jouer sauvegarde
dit "19 tables : refus" "$O" "19 tables dans taskora"
rm "${S:?}/nb-tables"
echo 2 > "$S/restaurees"
jouer sauvegarde
expect "restauration fausse : refus" "$R" 1
dit "restauration fausse : motif" "$O" "sauvegarde non prouvée restaurable"
rm "${S:?}/restaurees"
sed -i '' 's/^BOARD_T2_UPSTREAM=.*/BOARD_T2_UPSTREAM=api:80/' "$S/amonts"
: > "$S/appels"
jouer sauvegarde
refuse "amont sur api:80" "amonts encore sur Symfony : BOARD_T2_UPSTREAM=api:80"
amonts > "$S/amonts"
echo api:80 > "$S/env-identity"
jouer sauvegarde DRY=1
reussit "sauvegarde DRY" "DRY : portes vertes"
dit ".env : clé signalée" "$O" "A CHANGER PAR VOUS dans le .env racine (ligne à retirer, la valeur par défaut est la bonne) : IDENTITY_UPSTREAM"
if grep -qF 'api:80' <<< "$(grep 'A CHANGER' <<< "$O")"; then bad ".env : une valeur est affichée"; else ok ".env : aucune valeur affichée"; fi
rm "${S:?}/env-identity"

# ---------------------------------------------------------------- les cinq gestes
jusqua preparer
jouer sauvegarde
reussit "geste 1" "GESTE 1 FAIT"
for f in dump-retrait-1.sql jwt-keys.tar upstreams.conf; do
  expect "geste 1 : $f non vide, en 0600" "$([ -s "$D/$f" ] && stat -f %Lp "$D/$f")" 600
done
expect "geste 1 : image d'api gardée" "$(cat "$S/avant-api")" sha256:vieux-api
jouer gateway
reussit "geste 2" "GESTE 2 FAIT"
expect "geste 2 : image préparée" "$(img gateway)" sha256:neuf-gateway
expect "geste 2 : checkout avancé" "$(tete)" "$CIBLE"
expect "geste 2 : /api/ par la gateway à la fin" "$(amont_api)" gateway:8080
dit "geste 2 : 404 contrôlé" "$O" "route inconnue : 404 exact"
jouer gateway
dit "geste 2 rejoué : déjà fait" "$O" "DEJA FAIT"
jouer web
reussit "geste 3" "GESTE 3 FAIT"
expect "geste 3 : image préparée" "$(img web)" sha256:neuf-web
dit "geste 3 : fichier d'amonts" "$O" "identique à l'octet près"
jouer arret-api
reussit "geste 4" "GESTE 4 FAIT"
expect "geste 4 : api arrêté" "$(api_est)" arrete
jouer supprime-api
reussit "geste 5" "GESTE 5 FAIT"
expect "geste 5 : api supprimé" "$(api_est)" absent
dit "geste 5 : aucune recréation" "$O" "aucune recréation"
expect "aucun « down », aucun volume supprimé" "$(grep -cE ' down|volume rm|docker rm (-[a-z]*v|--volumes)' "$S/appels")" 0
expect "attachment, notification, import, database, converter jamais recréés" \
  "$(grep -E ' up -d' "$S/appels" | grep -v -- --dry-run | grep -cE ' (attachment|notification|import|database|converter)$')" 0

# ---------------------------------------------------------------- retours, dans l'ordre inverse
jouer "retour gateway"
expect "retour hors ordre : refus" "$R" 1
dit "retour hors ordre : motif" "$O" "revenir d'abord du geste web"
jouer "retour supprime-api"
reussit "retour 5" "RETOUR CONFIRME (supprime-api)"
expect "retour 5 : api recréé, arrêté comme après le geste 4" "$(api_est)" arrete
jouer "retour arret-api"
reussit "retour 4 après 5" "RETOUR CONFIRME (arret-api)"
expect "retour 4 après 5 : api relancé" "$(api_est)" marche
jouer "retour web"
reussit "retour 3" "RETOUR CONFIRME (web)"
expect "retour 3 : image d'avant" "$(img web)" sha256:vieux-web
jouer "retour gateway"
reussit "retour 2" "RETOUR CONFIRME (gateway)"
expect "retour 2 : image d'avant" "$(img gateway)" sha256:vieux-gateway
expect "retour 2 : checkout d'avant" "$(tete)" "$DEPART"
expect "retour 2 : /api/ par la gateway" "$(amont_api)" gateway:8080
jouer gateway
reussit "reprise après retour : geste 2" "GESTE 2 FAIT"
jusqua arret-api
jouer "retour arret-api"
reussit "retour 4" "RETOUR CONFIRME (arret-api)"
expect "retour 4 : api relancé" "$(api_est)" marche

# ---------------------------------------------------------------- rouge : retour automatique
jusqua sauvegarde
echo 'autre corps' > "$S/corps404"
jouer gateway
expect "404 différent : code" "$R" 1
dit "404 différent : retour" "$O" "RETOUR CONFIRME (gateway)"
expect "404 différent : image et checkout d'avant" "$(img gateway) $(tete)" "sha256:vieux-gateway $DEPART"
jusqua sauvegarde
: > "$S/trop"
jouer gateway
dit "recréation de trop : refusée" "$O" "la recréation toucherait"
expect "recréation de trop : code" "$R" 1
jusqua gateway
jouer web RETRAIT_PANNE=web
dit "panne web : retour" "$O" "RETOUR CONFIRME (web)"
expect "panne web : image d'avant, gateway gardée" "$(img web) $(img gateway)" "sha256:vieux-web sha256:neuf-gateway"
jusqua web
jouer arret-api RETRAIT_PANNE=arret-api
dit "panne arrêt : retour" "$O" "RETOUR CONFIRME (arret-api)"
expect "panne arrêt : api en marche" "$(api_est)" marche
jusqua arret-api
: > "$S/recree"
jouer supprime-api
expect "« up -d » recréerait : code" "$R" 1
dit "« up -d » recréerait : motif" "$O" "un « up -d » recréerait"
dit "« up -d » recréerait : retour" "$O" "RETOUR CONFIRME (supprime-api)"
expect "« up -d » recréerait : api recréé, arrêté" "$(api_est)" arrete
jusqua web
echo '1: 0A000007:0050 0A000009:C001 06' > "$S/tcp"
jouer arret-api
refuse "api encore appelé" "connexions d'un autre conteneur"
rm "${S:?}/tcp"
echo '{"channel":"request","message":"x"}' > "$S/journal-api"
jouer arret-api
refuse "journal d'api avec requête" "porte des requêtes"

# ---------------------------------------------------------------- kill -9 puis relance
for g in gateway web arret-api supprime-api; do
  case "$g" in gateway) p=sauvegarde ;; web) p=gateway ;; arret-api) p=web ;; *) p=arret-api ;; esac
  jusqua "$p"
  jouer "$g" RETRAIT_PANNE="$g:coupure"
  expect "$g coupé : code" "$R" 137
  jouer "$g"
  dit "$g relancé : reprise" "$O" "reprise : le geste $g a été coupé"
  dit "$g relancé : retour d'abord" "$O" "RETOUR CONFIRME ($g)"
  expect "$g relancé : puis réussi" "$R" 0
done

# ---------------------------------------------------------------- Ctrl-C et terminal fermé pendant un geste
for sig in INT HUP; do
  jusqua sauvegarde
  rm -f "${D:?}/marque"
  : > "$S/appels"
  env -i HOME="$T/home" TMPDIR="${TMPDIR:-/tmp}" PATH="$T/shims:/usr/bin:/bin:/usr/sbin:/sbin" LANG=en_US.UTF-8 \
    STUB_DIR="$S" STUB_PROD="$T/prod" STUB_PROJET="$PROJ" STUB_TAR="$T/jwt.tar" TASKORA_PROJECT="$PROJ" TASKORA_CHECKOUT="$T/prod" \
    TASKORA_URL=http://127.0.0.1:1 PRECONTROLE_MIN_H=0 RECETTE_EMAIL=recette@exemple.test D_RETRAIT="$D" \
    RETRAIT_ATTENTE_S=4 RETRAIT_OBSERVATION_S=1 RETRAIT_PANNE=gateway:attente \
    perl -e 'use POSIX qw(setsid); setsid(); $SIG{INT} = "DEFAULT"; $SIG{HUP} = "DEFAULT"; exec @ARGV or die' \
    /bin/bash "$T/src/docs/ops/scripts/go-retrait.sh" gateway > "$T/signal.log" 2>&1 < /dev/null &
  pid=$!
  fin=$((SECONDS + 60))
  until [ -f "$D/marque" ] || [ "$SECONDS" -ge "$fin" ]; do sleep 0.2; done
  kill -"$sig" -- "-$pid"
  wait "$pid"
  R=$?
  sleep 1
  O=$(cat "$D"/retrait-2*.log)
  expect "$sig pendant le geste 2 : code" "$R" 130
  dit "$sig pendant le geste 2 : retour" "$O" "RETOUR CONFIRME (gateway)"
  expect "$sig pendant le geste 2 : état d'avant" "$(img gateway) $(tete) $(amont_api)" "sha256:vieux-gateway $DEPART gateway:8080"
done

# ---------------------------------------------------------------- page à coller dans zsh
PAGE="$OPS/../commandes-retrait-symfony.md"
mkdir -p "$T/blocs"
[ ! -f "$PAGE" ] || awk -v d="$T/blocs" '/^```bash$/ { n++; f = sprintf("%s/bloc-%02d", d, n); dans = 1; next } /^```/ { dans = 0 } dans { print > f }' "$PAGE"
if [ ! -f "$T/blocs/bloc-01" ]; then bad "commandes-retrait-symfony.md : aucun bloc bash"
elif ! command -v zsh > /dev/null; then bad "zsh absent : collage non vérifié"
else
  blocs=("$T"/blocs/bloc-*)
  for b in "${blocs[@]}"; do
    n=${b##*/}
    l=$(cat "$b")
    [ "$(wc -l < "$b" | tr -d ' ')" = 1 ] || bad "$n : plus d'une ligne"
    case "$l" in *'#'*) bad "$n : « # » dans un bloc à coller" ;; esac
    case "$l" in *'<'* | *'>'*) bad "$n : chevrons" ;; esac
    for q in "'" '"'; do
      s=${l//[!$q]/}
      [ $((${#s} % 2)) = 0 ] || bad "$n : « $q » isolé"
    done
  done
  P="$T/Sites"
  mkdir -p "$P/TrelloScoplan" "$P/wt-dc-go" "$T/colle-shims" "$T/colle-home"
  for c in docker git bash; do
    printf '#!/bin/sh\nprintf "%%s\\n" "%s $*" >> "%s"\n' "$c" "$T/colles" > "$T/colle-shims/$c"
    chmod +x "$T/colle-shims/$c"
  done
  : > "$T/colles"
  cat "${blocs[@]}" | sed "s|/Users/macos/Sites|$P|g" > "$T/colle"
  O=$(cd "$T/colle-home" && env -i HOME="$T/colle-home" ZDOTDIR="$T/colle-home" PATH="$T/colle-shims:/usr/bin:/bin" TERM=dumb zsh -f -i < "$T/colle" 2>&1)
  for e in 'command not found' 'parse error' 'no matches found' 'no such file' 'unmatched' 'bad pattern'; do
    case "$O" in *"$e"*) bad "collage : « $e »" ;; esac
  done
  A=$(cat "$T/colles")
  R1="$P/wt-dc-go/docs/ops/scripts/go-retrait.sh"
  for x in "preparer" "sauvegarde" "gateway" "web" "arret-api" "supprime-api" "retour gateway" "retour web" "retour arret-api" "retour supprime-api"; do
    dit "page : bloc « $x »" "$A" "bash $R1 $x"
  done
fi

rm -rf "${T:?}"
[ "$ko" = 0 ] && echo "gardes retrait : tout vert" || echo "gardes retrait : ROUGE"
exit "$ko"
