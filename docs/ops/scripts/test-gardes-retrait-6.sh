#!/bin/bash
# Gardes de go-retrait-6.sh (geste 6) et blocs de docs/ops/commandes-retrait-geste-6.md, avec des bouchons : aucune
# commande Docker réelle, aucune production, aucun secret. Tout est dans un dossier temporaire créé ici.
# A jouer sous macOS (bash 3.2, date BSD) : /bin/bash test-gardes-retrait-6.sh
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les bouchons
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
date -j -f %s 0 +%s > /dev/null 2>&1 || { echo "ECHEC date BSD (macOS) requise"; exit 1; }
T=$(mktemp -d "${TMPDIR:-/tmp}/test-retrait-6.XXXXXX") || exit 1
T=$(cd "$T" && pwd -P)
ko=0
ok() { echo "OK    $*"; }
bad() { echo "ECHEC $*"; ko=1; }
expect() { if [ "$2" = "$3" ]; then ok "$1"; else bad "$1 : « $2 », attendu « $3 »"; fi; }
dit() { if grep -qF -- "$3" <<< "$2"; then ok "$1"; else bad "$1 : « $3 » absent de : $2"; fi; }
tait() { if grep -qF -- "$3" <<< "$2"; then bad "$1 : « $3 » affiché"; else ok "$1"; fi; }

PROJ=taskora-retrait-test
S="$T/stub"
D="$T/d"
mkdir -p "$T/shims" "$S" "$T/home"
G=(git -c user.name=t -c user.email=t@exemple.test -c commit.gpgsign=false)
"${G[@]}" init -q --bare "$T/origin.git" || exit 1
"${G[@]}" clone -q "$T/origin.git" "$T/src" 2> /dev/null || exit 1
cd "$T/src" || exit 1
mkdir -p docs/ops/scripts services/identity-service services/board-service
for f in go-retrait-6.sh go-retrait.sh commun-retrait.sh session.sh precontrole.sh recette.sh; do
  cp "$OPS/$f" docs/ops/scripts/ || bad "$f absent"
done
echo un > services/identity-service/Dockerfile
echo un > services/board-service/Dockerfile
printf 'SYMFONY_INTERNAL_URL\nINTERNAL_API_SECRET\nINTERNAL_SECRET_BOARD_TO_SYMFONY\n' > docker-compose.yml
"${G[@]}" add -A && "${G[@]}" commit -q -m depart && "${G[@]}" push -q origin HEAD:main || exit 1
DEPART=$(git rev-parse HEAD)
echo intermediaire > services/note && "${G[@]}" add -A && "${G[@]}" commit -q -m intermediaire || exit 1
PAS_R6=$(git rev-parse HEAD)
echo r6 > docker-compose.yml
"${G[@]}" commit -q -am cible && "${G[@]}" push -q origin HEAD:main || exit 1
CIBLE=$(git rev-parse HEAD)
"${G[@]}" clone -q "$T/origin.git" "$T/prod" 2> /dev/null || exit 1
mkdir -p docs/reviews "$T/hors"
echo hors-depot > "$T/hors/surcouche.yml"
rapport() { printf 'REPETITION_GESTE_6=REUSSIE\nREPETITION_GESTE_6_COMMIT=%s\n' "$1" > "$T/src/docs/reviews/2000-01-01-repetition-geste-6.md"; }

# Etat dans $S : img-<service>, latest-<service>, tag-<service>-<étiquette>, env-<service> (variables du conteneur,
# une par ligne), config-<service> (celles que rend compose), et un fichier par anomalie à simuler.
cat > "$T/shims/docker" << 'STUB'
#!/bin/bash
S=${STUB_DIR:?}
P=$STUB_PROJET
a="$*"
echo "docker $a" >> "$S/appels"
lu() { cat "$S/$1" 2> /dev/null || echo "$2"; }
svc_de() { x=${1#"$P"-}; echo "${x%-1}"; }
for dernier; do :; done
ancien() { grep -q SYMFONY "${COMPOSE_FILE%%:*}"; }
conf() { # variables rendues par compose pour un service, selon le fichier employé
  cat "$S/config-$1"
  if ancien; then case "$1" in identity) echo INTERNAL_API_SECRET=valeur-ancienne-a ;; board) [ -f "$S/ligne-retiree" ] && echo INTERNAL_SECRET_BOARD_TO_SYMFONY= || echo INTERNAL_SECRET_BOARD_TO_SYMFONY=valeur-ancienne-b ;; esac; fi
}
objet() { conf "$1" | jq -Rn '[inputs | capture("^(?<key>[^=]+)=(?<value>.*)$")] | map(.value |= gsub("\\$"; "$$")) | from_entries'; }
case "$1" in
  version) exit 0 ;;
  info) echo 17179869184 ;;
  ps) [ ! -f "$S/api-la" ] || echo abc ;;
  build) for x; do case "$x" in *:geste-6-*) y=${x#"$P"-}; echo "sha256:neuf-${y%%:*}" > "$S/tag-${y/:/-}" ;; esac; done ;;
  image) x=${3#"$P"-}; cat "$S/tag-${x/:/-}" 2> /dev/null ;;
  tag)
    x=${3#"$P"-}
    case "$x" in *:latest) echo "$2" > "$S/latest-${x%%:*}" ;; *) echo "$2" > "$S/tag-${x/:/-}" ;; esac ;;
  logs)
    case "$a" in *-web-1*) [ ! -f "$S/fige" ] || echo 000 > "$S/jeton" ;; esac # service figé pendant l'observation
    echo '10.0.0.1 - - [x] "GET / HTTP/1.1" 200 12' ;;
  inspect)
    s=$(svc_de "$2")
    case "$a" in
      *config_files*) echo "$STUB_PROD/docker-compose.yml,$STUB_HORS" ;;
      *image.revision*) exit 0 ;;
      *Config.Env*) jq -Rnc '[inputs]' < "$S/env-$s" ;;
      *started=*) echo "/$2 started=x running=true restarts=0 health=healthy" ;;
      *'{{.Id}} {{.State.StartedAt}}'*) echo "id-$s $(lu "vie-$s" 1)" ;;
      *'{{.State.Running}}'*) if [ -f "$S/malade-$s" ] && [ "$(lu "img-$s" x)" = "sha256:neuf-$s" ]; then echo "true unhealthy"; else echo "true healthy"; fi ;;
      *'{{.State.StartedAt}}'*) echo 2026-01-01T00:00:00.000000000Z ;;
      *'{{.Image}}'*) lu "img-$s" "sha256:vieux-$s" ;;
      *) echo x ;;
    esac ;;
  exec)
    s=$(svc_de "$2")
    case "$a" in
      *"-N -B"*) cat > /dev/null; printf 'CNT\ttaskora.a\t%s\nTAB\ttaskora.a\n' "$(lu restaurees 3)" ;;
      *" bash -c "*) if [ -f "$S/code-apres-$s" ] && [ "$(lu "img-$s" x)" = "sha256:neuf-$s" ]; then cat "$S/code-apres-$s"; else lu "code-$s" 400; fi ;;
      *" sh -c "*)
        # Joué pour de vrai, avec les variables « du conteneur ».
        shift 2
        v=()
        while IFS= read -r l; do v+=("$l"); done < "$S/env-$s"
        exec env -i PATH="$PATH" "${v[@]}" "$@" ;;
      *) exit 0 ;;
    esac ;;
  compose)
    case "$a" in
      *"config -q"*) exit 0 ;;
      *"config --format json"*) jq -n --argjson i "$(objet identity)" --argjson b "$(objet board)" '{services: {identity: {environment: $i}, board: {environment: $b}}}' ;;
      *"taskora-upstream show"*) cat "$S/amonts" ;;
      *mariadb-dump*) echo '-- contenu'; echo '-- Dump completed on x' ;;
      *mariadb*)
        case "$a" in
          *outbox_message*) lu outbox "0 0 1" ;;
          *data_length*) echo 1000 ;;
          *"select concat(table_schema"*) echo taskora.a ;;
          *"'CNT'"*) printf 'CNT\ttaskora.a\t3\n' ;;
          *) echo 0 ;;
        esac ;;
      *--board.verify=baseline*)
        ancien || exit 1
        for x; do case "$x" in *:/verify) echo '{}' > "${x%:/verify}/baseline.json" ;; esac; done ;;
      *--board.verify=check*) echo V1=0; echo verify.result=ok; exit "$(lu verify 0)" ;;
      *--dry-run*)
        case "$a" in
          *"import gateway") if ancien; then f=recree-avant; else f=recree-apres; fi; [ ! -f "$S/$f" ] || echo " Container $P-web-1  Recreate" ;;
          *) if ancien && [ "${COMPOSE_FILE#*compose-6-avant}" != "$COMPOSE_FILE" ]; then
              if [ -f "$S/ecart-$dernier" ]; then echo " Container $P-$dernier-1  Recreate"; else echo " Container $P-$dernier-1  Running"; fi
              exit 0
            fi
            echo " Container $P-$dernier-1  Recreate"; [ ! -f "$S/trop" ] || echo " Container $P-attachment-1  Recreate" ;;
        esac ;;
      *" up "*)
        lu "latest-$dernier" "sha256:vieux-$dernier" > "$S/img-$dernier"
        conf "$dernier" > "$S/env-$dernier"
        echo "$COMPOSE_FILE" > "$S/fichiers-$dernier"
        [ ! -f "$S/voisin" ] || echo 2 > "$S/vie-attachment" ;;
      *) exit 0 ;;
    esac ;;
  *) exit 0 ;;
esac
STUB
cat > "$T/shims/curl" << 'STUB'
#!/bin/sh
S=${STUB_DIR:?}
forme="" prec="" jeton=0
for u; do [ "$prec" != -w ] || forme=$u; [ "$u" != --config ] || jeton=1; prec=$u; done
rep() { case "$forme" in '%{http_code}') printf '%s' "$1" ;; *) printf '{}' ;; esac; }
case "$u" in
  */api/health) rep 200 ;;
  */api/me | */api/boards) if [ "$jeton" = 1 ]; then rep "$(cat "$S/jeton" 2> /dev/null || echo 200)"; else rep 401; fi ;;
  */api/auth/login) cat > /dev/null; [ -f "$S/login-ko" ] || printf '{"token":"jeton-factice"}' ;;
  */uploads/*) rep 404 ;;
  */) rep 200 ;;
  *) rep 000 ;;
esac
STUB
printf '#!/bin/sh\necho motdepasse-factice\n' > "$T/shims/security"
printf '#!/bin/sh\necho "{ sec = 1000000000, usec = 0 }"\n' > "$T/shims/sysctl"
printf '#!/bin/sh\necho "Filesystem 1G-blocks Used Available"; echo "x 500 100 400"\n' > "$T/shims/df"
printf '#!/bin/sh\nshift\nexec "$@"\n' > "$T/shims/timeout"
chmod +x "$T/shims/"*
command -v jq > /dev/null || { echo "ECHEC jq requis"; exit 1; }
[ -x /usr/bin/jq ] || ln -s "$(command -v jq)" "$T/shims/jq"

neuf() { # état d'après le geste 5
  rm -rf "${S:?}" "${D:?}"
  mkdir -p "$S" "$D"
  for k in IDENTITY:identity BOARD_T1:board BOARD_T2:board BOARD_T3:board BOARD_T4:board BOARD_T5:board \
    ATTACHMENT_T1:attachment ATTACHMENT_T2:attachment ATTACHMENT_T3:attachment ATTACHMENT_T4:attachment \
    NOTIFICATION_T1:notification NOTIFICATION_T2:notification NOTIFICATION_T3:notification IMPORT_T1:import IMPORT_T2:import; do
    echo "${k%:*}_UPSTREAM=${k#*:}:8080"
  done > "$S/amonts"
  printf 'TRASH_PURGE_OWNER=board\nAPI_GATEWAY_UPSTREAM=gateway:8080\n' >> "$S/amonts"
  printf 'INVITATION_CLAIM_URL=http://web:8088\nINVITATION_CLAIM_SECRET=valeur-claim$x\n' > "$S/config-identity"
  printf 'INTERNAL_SECRET_IDENTITY_TO_BOARD=valeur-claim$x\nNOTIFICATION_INTERNAL_URL=http://web:8088\nINTERNAL_SECRET_BOARD_TO_NOTIFICATION=valeur-n\nSTORAGE_INTERNAL_URL=http://web:8088\nINTERNAL_SECRET_BOARD_TO_ATTACHMENT=valeur-s\n' > "$S/config-board"
  { cat "$S/config-identity"; echo INTERNAL_API_SECRET=valeur-ancienne-a; } > "$S/env-identity"
  { cat "$S/config-board"; echo INTERNAL_SECRET_BOARD_TO_SYMFONY=valeur-ancienne-b; } > "$S/env-board"
  printf 'commit=%s\nsupprime_api=change\nsupprime_api=fait\n' "$DEPART" > "$D/retrait-etat.txt"
  rapport "$CIBLE"
  git -C "$T/prod" checkout -q -f --detach "$DEPART"
}
SORTIES="$T/sorties"
jouer() { # jouer "ARGS" [VAR=val...] ; sortie dans $O, code dans $R
  local args=$1
  shift
  : > "$S/appels"
  # shellcheck disable=SC2086 # arguments à découper
  O=$(cd "$T/home" && env -i HOME="$T/home" TMPDIR="${TMPDIR:-/tmp}" PATH="$T/shims:/usr/bin:/bin:/usr/sbin:/sbin" \
    LANG=en_US.UTF-8 DOCKER_HOST=unix:///nonexistent STUB_DIR="$S" STUB_PROD="$T/prod" STUB_HORS="$T/hors/surcouche.yml" STUB_PROJET="$PROJ" \
    TASKORA_PROJECT="$PROJ" TASKORA_CHECKOUT="$T/prod" TASKORA_URL=http://127.0.0.1:1 PRECONTROLE_MIN_H=0 \
    RECETTE_EMAIL=recette@exemple.test D_RETRAIT="$D" RETRAIT_ATTENTE_S=4 RETRAIT_OBSERVATION_S=1 RETRAIT_BORNE_S=20 \
    "$@" /bin/bash "$T/src/docs/ops/scripts/go-retrait-6.sh" $args 2>&1 < /dev/null)
  R=$?
  echo "$O" >> "$SORTIES"
}
changements() { grep -E '^docker (build|tag|stop|start|rm|run) |^docker compose .* up -d' "$S/appels" | grep -vc -- --dry-run | tail -n 1; }
img() { cat "$S/img-$1" 2> /dev/null || echo "sha256:vieux-$1"; }
tete() { git -C "$T/prod" rev-parse HEAD; }
reussit() { expect "$1 : code" "$R" 0; dit "$1 : verdict" "$O" "$2"; }
refuse() { expect "$1 : code" "$R" 1; dit "$1 : motif" "$O" "$2"; expect "$1 : rien de changé" "$(changements)" 0; }
jusqua() { # jusqua ETAPE : état neuf, puis les étapes jusqu'à celle-ci comprise
  local g
  neuf
  for g in "preparer $CIBLE" sauvegarde identity board; do
    jouer "$g"
    [ "$R" = 0 ] || { bad "$g : $O"; return 1; }
    [ "${g%% *}" != "$1" ] || return 0
  done
}

# ---------------------------------------------------------------- usage et portes
neuf
for a in "" "retour" "retour sauvegarde" "preparer" "board x"; do
  jouer "$a"
  expect "usage « $a » : code" "$R" 1
  dit "usage « $a »" "$O" "usage : go-retrait-6.sh"
done
jouer identity
refuse "rien de préparé" "rien de préparé"
jouer "retour identity"
refuse "retour sans geste" "rien à revenir"
sed -i '' '$d' "$D/retrait-etat.txt"
jouer "preparer $CIBLE"
refuse "geste 5 coupé" "les gestes 1 à 5 d'abord"
neuf
: > "$S/api-la"
jouer "preparer $CIBLE"
refuse "api encore là" "le conteneur d'api existe encore"
neuf
jouer "preparer 0000000000000000000000000000000000000000"
refuse "commit inconnu" "inconnu"
jouer "preparer $DEPART"
refuse "commit déjà en place" "ne suit pas le checkout"
rapport "$PAS_R6"
jouer "preparer $PAS_R6"
refuse "commit sans R6" "ce n'est pas le lot R6"
rapport "$DEPART"
jouer "preparer $CIBLE"
refuse "répétition d'un autre code" "la répétition réussie ne porte pas"
echo rien > "$T/src/docs/reviews/2000-01-01-repetition-geste-6.md"
jouer "preparer $CIBLE"
refuse "aucune répétition" "aucun compte rendu"
rapport "$CIBLE"
echo '# modifié' >> "$T/src/docs/ops/scripts/go-retrait-6.sh"
jouer "preparer $CIBLE"
refuse "script modifié depuis la répétition" "la répétition réussie ne porte pas"
git -C "$T/src" checkout -q -- docs/ops/scripts/go-retrait-6.sh
porte() { # porte LIBELLE MOTIF : anomalie posée dans $S, « preparer » doit refuser
  jouer "preparer $CIBLE"
  refuse "$1" "$2"
  neuf
}
echo 401 > "$S/code-identity"; porte "secret du claim refusé" "401 = secret refusé"
echo 401 > "$S/code-board"; porte "secret de board refusé" "appels internes de board refusés"
sed -i '' 's/^INTERNAL_SECRET_BOARD_TO_ATTACHMENT=.*/INTERNAL_SECRET_BOARD_TO_ATTACHMENT=/' "$S/env-board"
porte "secret vide dans board" "INTERNAL_SECRET_BOARD_TO_ATTACHMENT"
sed -i '' 's/^INTERNAL_SECRET_BOARD_TO_NOTIFICATION=.*/INTERNAL_SECRET_BOARD_TO_NOTIFICATION=/' "$S/config-board"
porte "secret vide à venir" "vide dans la configuration à venir : INTERNAL_SECRET_BOARD_TO_NOTIFICATION"
sed -i '' 's/^INVITATION_CLAIM_SECRET=.*/INVITATION_CLAIM_SECRET=valeur-autre/' "$S/config-identity"
porte ".env changé" "le .env a changé depuis la création du conteneur : INVITATION_CLAIM_SECRET"
: > "$S/recree-avant"; porte "pile en écart" "ne correspond plus au compose en place"
: > "$S/recree-apres"; porte "voisin recréé" "recréerait aussi : web"
echo "0 1 5" > "$S/outbox"; porte "outbox FAILED" "1 message(s) FAILED"
echo "2 0 5" > "$S/outbox"; porte "outbox PENDING" "2 message(s) PENDING"
echo "" > "$S/outbox"; porte "outbox illisible" "outbox illisible"
echo x >> "$T/prod/docker-compose.yml"; porte "checkout modifié" "fichiers suivis modifiés"
mkdir "$D/verrou" && echo $$ > "$D/verrou/pid"; porte "autre lancement" "un autre lancement est en cours"

# ---------------------------------------------------------------- déroulé
jouer "preparer $CIBLE" DRY=1
refuse_dry() { expect "$1 : code" "$R" 0; dit "$1" "$O" "DRY : portes vertes"; expect "$1 : rien de changé" "$(changements)" 0; }
refuse_dry "préparer DRY"
jouer "preparer $CIBLE"
reussit "préparer" "Production inchangée"
expect "préparer : checkout inchangé" "$(tete)" "$DEPART"
jouer identity
refuse "identity sans sauvegarde" "sauvegarde non faite"
jouer sauvegarde DRY=1
refuse_dry "sauvegarde DRY"
echo 2 > "$S/restaurees"
jouer sauvegarde
expect "restauration fausse : code" "$R" 1
dit "restauration fausse" "$O" "sauvegarde non prouvée restaurable"
rm "${S:?}/restaurees"
jouer sauvegarde
reussit "sauvegarde" "SAUVEGARDE FAITE"
jouer board
refuse "board avant identity" "identity non fait"
jouer identity DRY=1
refuse_dry "identity DRY"
: > "$S/login-ko"
jouer identity
refuse "jeton indisponible" "jeton de recette indisponible"
rm "${S:?}/login-ko"
jouer identity
reussit "identity" "IDENTITY FAIT"
expect "identity : image" "$(img identity)" sha256:neuf-identity
expect "identity : checkout avancé" "$(tete)" "$CIBLE"
expect "identity : board intact" "$(img board)" sha256:vieux-board
dit "identity : consigne" "$O" "ne pas lancer docker compose up"
dit "identity : coupure" "$O" "coupure mesurée de identity"
jouer identity
dit "identity rejoué" "$O" "DEJA FAIT"
jouer "preparer $CIBLE"
refuse "préparer après identity" "déjà recréé"
jouer board
reussit "board" "GESTE 6 FAIT"
expect "board : image" "$(img board)" sha256:neuf-board
dit "board : invariants" "$O" "verify=check de board : vert"
dit "board : lignes du .env" "$O" "SYMFONY_INTERNAL_URL INTERNAL_API_SECRET INTERNAL_SECRET_BOARD_TO_SYMFONY APP_SECRET API_BIND API_PORT"
jouer "retour identity"
refuse "retour dans le mauvais ordre" "revenir d'abord de board"
: > "$S/ligne-retiree"
jouer "retour board"
refuse "retour sans l'ancienne ligne du .env" "INTERNAL_SECRET_BOARD_TO_SYMFONY n'est plus dans le .env"
rm "${S:?}/ligne-retiree"
jouer "retour board" DRY=1
expect "retour DRY : rien de changé" "$(changements)" 0
jouer "retour board"
reussit "retour board" "RETOUR CONFIRME (board)"
expect "retour board : image" "$(img board)" sha256:vieux-board
dit "retour board : up interdit" "$O" "INTERDIT MAINTENANT : docker compose up"
dit "retour board : compose d'avant" "$(cat "$S/fichiers-board")" "$D/compose-6-avant/1-docker-compose.yml:$T/hors/surcouche.yml"
dit "retour board : ancienne variable transmise" "$(cat "$S/env-board")" "INTERNAL_SECRET_BOARD_TO_SYMFONY="
expect "retour board : checkout inchangé" "$(tete)" "$CIBLE"
jouer "retour identity"
reussit "retour identity" "RETOUR CONFIRME (identity)"
expect "retour identity : checkout d'avant" "$(tete)" "$DEPART"
expect "retour identity : image" "$(img identity)" sha256:vieux-identity
jouer identity
reussit "identity après retour" "IDENTITY FAIT"

# ---------------------------------------------------------------- échecs pendant un geste : retour automatique
echec() { # echec SERVICE LIBELLE MOTIF [VAR=val] : anomalie déjà posée
  local s=$1 l=$2 m=$3
  shift 3
  jouer "$s" "$@"
  expect "$l : code" "$R" 1
  dit "$l : motif" "$O" "$m"
  dit "$l : retour" "$O" "RETOUR CONFIRME ($s)"
  expect "$l : image d'avant" "$(img "$s")" "sha256:vieux-$s"
}
for s in identity board; do
  avant=sauvegarde
  [ "$s" = identity ] || avant=identity
  jusqua "$avant"
  echec "$s" "$s, panne" "PANNE SIMULEE" "RETRAIT_PANNE=$s"
  : > "$S/malade-$s"
  echec "$s" "$s malade" "$s non sain"
  rm "${S:?}/malade-$s"
  : > "$S/trop"
  echec "$s" "$s, recréation trop large" "la recréation toucherait"
  rm "${S:?}/trop"
  echo 401 > "$S/code-apres-$s"
  echec "$s" "$s, secret refusé ensuite" "401 = secret refusé"
  rm "${S:?}/code-apres-$s"
  : > "$S/voisin"
  echec "$s" "$s, voisin redémarré" "un autre conteneur a changé"
  rm "${S:?}/voisin"
  jouer "$s" "RETRAIT_PANNE=$s:coupure"
  expect "$s, kill -9 : code" "$R" 137
  jouer "$s" DRY=1
  expect "$s, coupé puis DRY : refus" "$R" 1
  dit "$s, coupé puis DRY" "$O" "état inachevé"
  jouer "$s"
  dit "$s, relance : retour d'abord" "$O" "RETOUR CONFIRME ($s)"
  expect "$s, relance : code" "$R" 0
  expect "$s, relance : image" "$(img "$s")" "sha256:neuf-$s"
done
jusqua identity
echo 1 > "$S/verify"
echec board "invariants de board" "verify=check de board : échec"

# Double Ctrl-C, ou fenêtre fermée, pendant le geste : retour mené à son terme.
for sig in INT HUP; do
jusqua sauvegarde
rm -f "$D/marque"
# INT rétabli : bash l'ignore pour un processus lancé en arrière-plan.
perl -e '$SIG{INT} = $SIG{HUP} = "DEFAULT"; setpgrp(0, 0); exec @ARGV' /usr/bin/env -i HOME="$T/home" TMPDIR="${TMPDIR:-/tmp}" PATH="$T/shims:/usr/bin:/bin:/usr/sbin:/sbin" \
  LANG=en_US.UTF-8 STUB_DIR="$S" STUB_PROD="$T/prod" STUB_HORS="$T/hors/surcouche.yml" STUB_PROJET="$PROJ" TASKORA_PROJECT="$PROJ" \
  TASKORA_CHECKOUT="$T/prod" TASKORA_URL=http://127.0.0.1:1 PRECONTROLE_MIN_H=0 RECETTE_EMAIL=recette@exemple.test D_RETRAIT="$D" \
  RETRAIT_ATTENTE_S=4 RETRAIT_OBSERVATION_S=1 RETRAIT_BORNE_S=20 RETRAIT_PANNE=identity:attente \
  /bin/bash "$T/src/docs/ops/scripts/go-retrait-6.sh" identity > "$T/ctrl-c.log" 2>&1 < /dev/null &
PG=$!
fin=$((SECONDS + 60))
until [ -f "$D/marque" ] || [ "$SECONDS" -ge "$fin" ]; do sleep 0.2; done
kill -$sig -- "-$PG"
sleep 0.5
kill -$sig -- "-$PG" 2> /dev/null
wait "$PG"
expect "double $sig : code" "$?" 130
dit "double $sig : retour" "$(cat "$T/ctrl-c.log")" "RETOUR CONFIRME (identity)"
expect "double $sig : image d'avant" "$(img identity)" sha256:vieux-identity
cat "$T/ctrl-c.log" >> "$SORTIES"
done

# Reprise suivie d'une porte rouge : le message ne dit pas que rien n'a été touché.
jusqua sauvegarde
jouer identity RETRAIT_PANNE=identity:coupure
echo "0 1 5" > "$S/outbox"
jouer identity
expect "reprise puis porte rouge : code" "$R" 1
dit "reprise puis porte rouge : motif" "$O" "remis identity dans son état d'avant"
tait "reprise puis porte rouge" "$O" "la production n'a pas été touchée"
# Conteneur changé depuis la sauvegarde : le retour remettrait autre chose.
jusqua sauvegarde
echo sha256:autre > "$S/img-identity"
jouer identity
refuse "image changée depuis la sauvegarde" "n'a plus l'image relevée"
rm "${S:?}/img-identity"
: > "$S/ecart-identity"
jouer identity
refuse "compose changé depuis la sauvegarde" "ne correspond plus au compose d'avant"
rm "${S:?}/ecart-identity"
# Service qui se fige après son retour : aucun 5xx dans le journal de web, mais plus de réponse.
: > "$S/fige"
echec identity "identity figé pendant l'observation" "ne répond plus 200 après l'observation"
# Mesure de la coupure : un dernier échantillon manqué est admis, pas deux.
eval "$(awk '/^coupure\(\) /{ dans = 1 } dans { print } dans && /^}$/ { exit }' "$OPS/go-retrait-6.sh")"
mesure() { # mesure LIBELLE ATTENDU CODE... : un échantillon par seconde
  local l=$1 a=$2 i=0 c r
  shift 2
  for c; do i=$((i + 1)); echo "$i.000 $c"; done > "$D/sonde-6-essai.log"
  r=$(coupure essai) || r=rouge
  expect "coupure, $l" "$r" "$a"
}
mesure "simple" "coupure mesurée de essai : 2.0 s (2 requêtes sans 200)" 200 502 000 200 200
mesure "dernier échantillon manqué" "coupure mesurée de essai : 1.0 s (2 requêtes sans 200)" 200 502 200 200 000
mesure "service figé à la fin" rouge 200 502 200 200 000 000
mesure "jamais revenu" rouge 200 502 502
mesure "aucune réponse" rouge 000 000

# ---------------------------------------------------------------- aucune valeur affichée ni passée en argument
for x in valeur- jeton-factice motdepasse-factice; do
  tait "sorties : « $x »" "$(cat "$SORTIES")" "$x"
  tait "journaux et état : « $x »" "$(cat "$D"/*.log "$D"/*.txt)" "$x"
  tait "arguments de docker : « $x »" "$(cat "$S/appels")" "$x"
done

# ---------------------------------------------------------------- page à coller dans zsh
PAGE="$OPS/../commandes-retrait-geste-6.md"
mkdir -p "$T/blocs"
awk -v d="$T/blocs" '/^```bash$/ { n++; f = sprintf("%s/bloc-%02d", d, n); dans = 1; next } /^```/ { dans = 0 } dans { print > f }' "$PAGE"
if [ ! -f "$T/blocs/bloc-01" ]; then bad "commandes-retrait-geste-6.md : aucun bloc bash"
elif ! command -v zsh > /dev/null; then bad "zsh absent : collage non vérifié"
else
  blocs=("$T"/blocs/bloc-*)
  for b in "${blocs[@]}"; do
    n=${b##*/}
    l=$(cat "$b")
    [ "$(wc -l < "$b" | tr -d ' ')" = 1 ] || bad "$n : plus d'une ligne"
    case "$l" in *'#'* | *'<'* | *'>'* | *"'"* | *'"'*) bad "$n : caractère interdit dans un bloc à coller" ;; esac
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
  for x in "preparer COMMIT" sauvegarde identity board "retour board" "retour identity"; do
    dit "page : bloc « $x »" "$(cat "$T/colles")" "bash $P/wt-dc-go/docs/ops/scripts/go-retrait-6.sh $x"
  done
fi
for x in SYMFONY_INTERNAL_URL INTERNAL_API_SECRET INTERNAL_SECRET_BOARD_TO_SYMFONY APP_SECRET API_BIND API_PORT "--remove-orphans" REDEMARRAGE_VOULU; do
  dit "page : « $x »" "$(cat "$PAGE")" "$x"
done

rm -rf "${T:?}"
[ "$ko" = 0 ] && echo "gardes geste 6 : tout vert" || echo "gardes geste 6 : ROUGE"
exit "$ko"
