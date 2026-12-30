#!/bin/bash
# Gardes de go-maj-web.sh et blocs de docs/ops/commandes-maj-web.md, avec des bouchons : aucune commande Docker
# réelle, aucune production, aucun secret. Tout est dans un dossier temporaire créé ici (dépôts git, faux
# docker, curl). A jouer sous macOS (bash 3.2, date BSD) : /bin/bash test-gardes-maj-web.sh ; code 0 si vert.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les bouchons
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
date -j -f %s 0 +%s > /dev/null 2>&1 || { echo "ECHEC date BSD (macOS) requise"; exit 1; }
T=$(mktemp -d "${TMPDIR:-/tmp}/test-maj-web.XXXXXX") || exit 1
T=$(cd "$T" && pwd -P)
ko=0
ok() { echo "OK    $*"; }
bad() { echo "ECHEC $*"; ko=1; }
expect() { if [ "$2" = "$3" ]; then ok "$1"; else bad "$1 : « $2 », attendu « $3 »"; fi; }
dit() { if grep -qF -- "$3" <<< "$2"; then ok "$1"; else bad "$1 : « $3 » absent de : $2"; fi; }

# ---------------------------------------------------------------- dépôts : origin, scripts (src), production
PROJ=taskora-maj-test
S="$T/stub"
mkdir -p "$T/shims" "$S" "$T/home" "$T/d" "$T/i2"
G=(git -c user.name=t -c user.email=t@exemple.test -c commit.gpgsign=false)
"${G[@]}" init -q --bare "$T/origin.git" || exit 1
"${G[@]}" clone -q "$T/origin.git" "$T/src" 2> /dev/null || exit 1
cd "$T/src" || exit 1
mkdir -p docs/ops/scripts docs/reviews frontend/src frontend/docker services backend docker
cp "$OPS/go-maj-web.sh" "$OPS/session.sh" "$OPS/precontrole.sh" docs/ops/scripts/ || bad "go-maj-web.sh absent"
echo un > frontend/src/app.ts
echo un > services/pom.xml
echo un > backend/a.php
echo un > docker-compose.yml
echo un > docker/a
echo un > frontend/docker/taskora-upstream
: > docs/ops/conformite-tranches.md
: > docs/reviews/.garde
"${G[@]}" add -A && "${G[@]}" commit -q -m depart && "${G[@]}" push -q origin HEAD:main || exit 1
DEPART=$(git rev-parse HEAD)
variante() { # variante FICHIER... : commit au-dessus de FRONT (ou de DEPART) ; rend son sha
  local f
  for f in "$@"; do echo deux >> "$f"; done
  "${G[@]}" add -A && "${G[@]}" commit -q -m "v $*" && git rev-parse HEAD
}
revenir_a() { "${G[@]}" reset -q --hard "$1"; }
FRONT=$(variante frontend/src/app.ts docs/ops/conformite-tranches.md)
revenir_a "$FRONT"
SERVICES=$(variante services/pom.xml)
revenir_a "$FRONT"
BACKEND=$(variante backend/a.php)
revenir_a "$FRONT"
COMPOSE=$(variante docker-compose.yml)
revenir_a "$FRONT"
DOSSIER_DOCKER=$(variante docker/a)
revenir_a "$FRONT"
AMONTS_FRONT=$(variante frontend/docker/taskora-upstream)
revenir_a "$FRONT"
HORS_MAIN=$(variante frontend/src/app.ts)
"${G[@]}" push -q origin "$SERVICES:refs/heads/s" "$BACKEND:refs/heads/b" "$COMPOSE:refs/heads/c" \
  "$DOSSIER_DOCKER:refs/heads/d" "$AMONTS_FRONT:refs/heads/a" "$FRONT:refs/heads/f" || exit 1
revenir_a "$DEPART"
"${G[@]}" clone -q "$T/origin.git" "$T/prod" 2> /dev/null && git -C "$T/prod" fetch -q origin && git -C "$T/prod" checkout -q --detach "$DEPART" || exit 1
vise() { git -C "$T/origin.git" update-ref refs/heads/main "$1"; }

# ---------------------------------------------------------------- bouchons en tête du PATH
cat > "$T/shims/docker" << 'STUB'
#!/bin/sh
# Etat du « conteneur » web dans $S : web-image (image en service), latest (étiquette), demarrage (compteur),
# restarts. fige : mots (tag, up, show, logs) dont la commande ne rend jamais la main.
S=${STUB_DIR:?}
a="$*"
echo "docker $a" >> "$S/appels"
lu() { cat "$S/$1" 2> /dev/null || echo "$2"; }
fige() { if grep -qw "$1" "$S/fige" 2> /dev/null; then exec sleep 60; fi; }
case "$1" in
  version) exit 0 ;;
  info) echo 17179869184 ;;
  ps)
    case "$a" in *-api-1*)
      case "$(lu etat-api marche)" in
        marche) echo abc ;;
        arrete) case "$a" in "ps -aq "*) echo abc ;; esac ;;
      esac ;;
    esac
    exit 0 ;;
  build)
    [ -f "$S/build-ok" ] || { echo "construction simulee en echec"; exit 1; }
    for x in "$@"; do case "$x" in taskora.commit=*) echo "${x#taskora.commit=}" > "$S/construite" ;; esac; done ;;
  tag)
    fige tag
    case "$3" in
      *:latest) case "$2" in *:retour-maj-*) echo sha256:avant ;; *) echo "$2" ;; esac > "$S/latest" ;;
      *:retour-maj-*) [ ! -f "$S/dossier-ferme" ] || chmod 500 "$(cat "$S/dossier-ferme")" ;;
    esac ;;
  image)
    case "$a" in
      *revision*)
        case "$3" in
          *:maj-* | sha256:apres) [ -f "$S/construite" ] || exit 1; cat "$S/construite" ;;
          *) cat "$S/revision" ;;
        esac ;;
      *:maj-*) echo sha256:apres ;;
      *:retour-maj-*) echo sha256:avant ;;
      *) echo sha256:image ;;
    esac ;;
  logs)
    case "$a" in
      *-gateway-1*) echo '10.0.0.1 - - GET /api/boards 401 3ms' ;;
      *--since*) echo '10.0.0.1 - - [x] "GET / HTTP/1.1" 200 12' ;;
      *)
        fige logs
        [ ! -f "$S/logs-ko" ] || exit 1
        echo x >> "$S/sauvegardes"
        [ ! -f "$S/logs-ko-retour" ] || [ "$(grep -c x "$S/sauvegardes")" -lt 2 ] || exit 1
        echo "ligne du journal de web $(lu web-image sha256:avant)" ;;
    esac ;;
  inspect)
    case "$a" in *-api-1*) [ "$(lu etat-api marche)" != absent ] || exit 1 ;; esac
    case "$a" in
      *started=*) [ ! -f "$S/absent" ] || case "$2" in *-"$(cat "$S/absent")"-1) exit 1 ;; esac
        echo "/$2 started=x running=true restarts=0 health=healthy" ;;
      *config_files*) echo "$STUB_PROD/docker-compose.yml" ;;
      *Mounts*) echo volume_amonts ;;
      *-web-1*)
        n=$(lu restarts 0)
        d=$(lu demarrage 1)
        case "$a" in
          *"{{.Image}}"*) lu web-image sha256:avant ;;
          *running=*) echo "running=true restarts=$n" ;;
          *StartedAt*) echo "true $n 2026-01-01T00:00:0$d.000000000Z" ;;
          *State.Running*) echo "true $n" ;;
          *) echo x ;;
        esac ;;
      *StartedAt*) case "$a" in *"{{.Image}}"*) echo "x y z" ;; *) echo 2026-01-01T00:00:00.000000000Z ;; esac ;;
      *) echo x ;;
    esac ;;
  run)
    case "$a" in
      *"--entrypoint taskora-upstream"*) cat "$S/amonts" ;;
      *"--entrypoint cat"*) echo '<html><script src="main-abc.js"></script></html>' ;;
    esac ;;
  compose)
    case "$a" in
      *"config -q"*) [ ! -f "$S/config-ko" ] ;;
      *"taskora-upstream show"*) fige show; [ -s "$S/amonts" ] && cat "$S/amonts" ;;
      *"/proc/net/tcp"*)
        [ ! -f "$S/tcp-ko" ] || exit 1
        echo "  sl  local_address rem_address   st"
        cat "$S/tcp" 2> /dev/null; exit 0 ;;
      *mariadb*)
        [ ! -f "$S/base-ko" ] || exit 1
        case "$a" in *file_claim*) cat "$S/prises" ;; *) echo 0 ;; esac ;;
      *internal/imports*) printf 401 ;;
      *--dry-run*) echo " Container $COMPOSE_PROJECT_NAME-web-1  Recreate" ;;
      *" up "*)
        fige up
        # up-lent : la première recréation dure, et marque sa fin.
        if [ -f "$S/up-lent" ]; then rm -f "${S:?}/up-lent"; : > "$S/up-commence"; sleep 3; echo "fin-up" >> "$S/appels"; fi
        lu latest sha256:avant > "$S/web-image"
        echo $(($(lu demarrage 1) + 1)) > "$S/demarrage"
        rm -f "${S:?}/restarts" ;;
      *) exit 0 ;;
    esac ;;
  *) exit 0 ;;
esac
STUB
# curl : page et bundle. web-muet : plus rien ne répond. pendant : « restarts » ou « demarrage », joué pendant
# les contrôles à chaud (sur le PATCH de 3 Mo), une seule fois.
cat > "$T/shims/curl" << 'STUB'
#!/bin/sh
S=${STUB_DIR:-/nonexistent}
for u in "$@"; do :; done
code=""
for x in "$@"; do [ "$x" != -w ] || code=1; done
[ ! -f "$S/web-muet" ] || { [ -z "$code" ] || printf 000; exit 7; }
case "$u" in
  */api/health) printf 200 ;;
  */api/boards) printf 401 ;;
  */api/boards/1)
    printf 413
    case "$(cat "$S/pendant" 2> /dev/null)" in
      restarts) echo 1 > "$S/restarts" ;;
      demarrage) echo 9 > "$S/demarrage" ;;
    esac
    rm -f "${S:?}/pendant" ;;
  */main-abc.js) printf 200 ;;
  */) if [ -n "$code" ]; then printf 200; else echo '<html><script src="main-abc.js"></script></html>'; fi ;;
  *) printf 000 ;;
esac
STUB
printf '#!/bin/sh\necho "{ sec = 1000000000, usec = 0 }"\n' > "$T/shims/sysctl"
printf '#!/bin/sh\necho "Filesystem 1G-blocks Used Available"; echo "x 500 100 400"\n' > "$T/shims/df"
printf '#!/bin/sh\nshift\nexec "$@"\n' > "$T/shims/timeout"
chmod +x "$T/shims/"*

AMONTS_OK="IDENTITY_UPSTREAM=identity:8080
IMPORT_T1_UPSTREAM=import:8080
IMPORT_T2_UPSTREAM=import:8080
API_GATEWAY_UPSTREAM=gateway:8080"
T0=2026-01-02T03:04:05Z
rapport() { printf 'REPETITION_MAJ_WEB=REUSSIE\nREPETITION_MAJ_WEB_COMMIT=%s\n' "$1" > "$T/src/docs/reviews/2000-01-01-repetition-maj-web.md"; }
# Etat vert : chaque cas en casse un seul élément.
sain() {
  printf '%s\n' "$AMONTS_OK" > "$S/amonts"
  echo "$DEPART" > "$S/revision"
  echo 0 > "$S/prises"
  rm -f "${S:?}/absent" "${S:?}/etat-api" "${S:?}/tcp" "${S:?}/tcp-ko" "${S:?}/base-ko" "${S:?}/config-ko" "${T:?}/d/maj-etat.txt"
  chmod 700 "$T/d"
  rm -f "${S:?}/web-image" "${S:?}/latest" "${S:?}/demarrage" "${S:?}/restarts" "${S:?}/construite" "${S:?}/build-ok" \
    "${S:?}/fige" "${S:?}/web-muet" "${S:?}/pendant" "${S:?}/logs-ko" "${S:?}/logs-ko-retour" "${S:?}/sauvegardes" "${S:?}/dossier-ferme" "${S:?}/up-lent" "${S:?}/up-commence"
  rm -f "${T:?}"/d/web-avant-*.log "${T:?}"/d/web-retour-*.log
  echo "$T0" > "$T/i2/i2-T0.txt"
  echo "CONFORME import-T2 T0=$T0 essai" > "$T/src/docs/ops/conformite-tranches.md"
  rapport "$FRONT"
  git -C "$T/prod" checkout -q -f --detach "$DEPART"
  vise "$FRONT"
}
jouer() { # jouer ARGUMENT [VAR=val...] ; sortie dans $O, code dans $R
  local arg=$1
  shift
  : > "$S/appels"
  O=$(cd "$T/home" && env -i HOME="$T/home" TMPDIR="${TMPDIR:-/tmp}" PATH="$T/shims:/usr/bin:/bin:/usr/sbin:/sbin" \
    LANG=en_US.UTF-8 DOCKER_HOST=unix:///nonexistent STUB_DIR="$S" STUB_PROD="$T/prod" \
    TASKORA_PROJECT="$PROJ" TASKORA_CHECKOUT="$T/prod" TASKORA_URL=http://127.0.0.1:1 PRECONTROLE_MIN_H=0 \
    D_MAJ="$T/d" D_IMPORT="$T/i2" DRY=1 "$@" /bin/bash "$T/src/docs/ops/scripts/go-maj-web.sh" "$arg" 2>&1 < /dev/null)
  R=$?
}
intact() { # rien n'a été construit, étiqueté, recréé ; checkout inchangé
  expect "$1 : aucune commande qui change" "$(grep -cE '^docker (build|tag|run|rm)| up -d| compose .* up ' "$S/appels")" 0
  expect "$1 : checkout inchangé" "$(git -C "$T/prod" rev-parse HEAD)" "$DEPART"
}
refus() { expect "$1 : code" "$R" 1; dit "$1 : motif" "$O" "$2"; intact "$1"; }

# ---------------------------------------------------------------- portes
sain
jouer "$FRONT"
expect "portes vertes : code" "$R" 0
dit "portes vertes : verdict" "$O" "DRY : portes vertes"
dit "portes vertes : envoi invisible annoncé" "$O" "ne se voit pas"
intact "portes vertes"

sain
jouer ""
expect "sans argument : code" "$R" 1
dit "sans argument : usage" "$O" "usage : go-maj-web.sh <commit> | retour"
sain
jouer 0000000000000000000000000000000000000000
refus "commit inconnu" "inconnu"
sain
jouer "$HORS_MAIN"
refus "commit hors de origin/main" "n'est pas dans origin/main"
for x in "services:$SERVICES" "backend:$BACKEND" "compose:$COMPOSE" "docker:$DOSSIER_DOCKER" "frontend/docker:$AMONTS_FRONT"; do
  sain
  vise "${x#*:}"
  jouer "${x#*:}"
  refus "changement dans ${x%%:*}" "hors de frontend/ et de la documentation"
done
sain
echo "$FRONT" > "$S/revision"
jouer "$DEPART"
refus "commit plus ancien que web en service" "ne descend pas du code de web en service"
sain
echo unknown > "$S/revision"
jouer "$FRONT"
refus "web sans révision" "sans étiquette de révision"
sain
echo sale >> "$T/prod/frontend/src/app.ts"
jouer "$FRONT"
refus "front modifié dans le checkout" "modifiées ou non suivies"
sain
echo sale > "$T/prod/services/non-suivi"
jouer "$FRONT"
refus "fichier non suivi dans le checkout" "modifiées ou non suivies"
rm -f "${T:?}/prod/services/non-suivi"
sain
echo sale >> "$T/prod/docker-compose.yml"
jouer "$FRONT"
refus "fichier compose modifié dans le checkout" "modifiées ou non suivies"
sain
echo local > "$T/prod/docker-compose.override.yml"
jouer "$FRONT"
expect "surcouche compose locale non suivie : sans effet" "$R" 0
rm -f "${T:?}/prod/docker-compose.override.yml"
sain
sed 's/^IMPORT_T2_UPSTREAM=.*/IMPORT_T2_UPSTREAM=api:80/' <<< "$AMONTS_OK" > "$S/amonts"
jouer "$FRONT"
refus "import T2 non routée" "n'est pas routée vers import-service"
sain
: > "$T/src/docs/ops/conformite-tranches.md"
jouer "$FRONT"
refus "import T2 absente du registre" "import T2 non conforme"
sain
echo 2026-02-02T00:00:00Z > "$T/i2/i2-T0.txt"
jouer "$FRONT"
refus "registre d'une autre bascule" "import T2 non conforme"
sain
rm -f "${T:?}/i2/i2-T0.txt"
jouer "$FRONT"
refus "T0 absent" "import T2 non conforme"
sain
sed 's/^API_GATEWAY_UPSTREAM=.*/API_GATEWAY_UPSTREAM=legacy/' <<< "$AMONTS_OK" > "$S/amonts"
jouer "$FRONT"
refus "gateway non routée" "la gateway n'est pas routée"
sain
echo board > "$S/absent"
jouer "$FRONT"
refus "pré-contrôle rouge" "pré-contrôle rouge"
for x in arrete absent; do
  sain
  echo "$x" > "$S/etat-api"
  jouer "$FRONT"
  expect "api $x (retrait de Symfony) : portes vertes" "$R" 0
done
sain
: > "$S/amonts"
jouer "$FRONT"
refus "amonts illisibles" "ARRET"
sain
: > "$S/config-ko"
jouer "$FRONT"
refus "compose illisible" "configuration compose illisible"
sain
echo "   1: 0A000007:C001 0A000009:1F90 01" > "$S/tcp"
jouer "$FRONT"
refus "requête longue en cours" "requête en cours"
sain
echo "   1: 0100007F:C001 0100007F:0050 01
   2: 0A000007:0050 0A000001:C002 01
   3: 0A000007:1F98 0A000009:C003 01
   4: 0A000007:C004 0A000009:1F90 06" > "$S/tcp"
jouer "$FRONT"
expect "connexions entrantes, locales ou fermées : ignorées" "$R" 0
sain
: > "$S/tcp-ko"
jouer "$FRONT"
refus "connexions illisibles" "connexions de web illisibles"
sain
echo 2 > "$S/prises"
jouer "$FRONT"
refus "transfert en cours" "transfert de fichiers en cours"
sain
: > "$S/base-ko"
jouer "$FRONT"
refus "base illisible" "illisibles"
sain
rm -f "${T:?}"/src/docs/reviews/2000-01-01-repetition-maj-web.md
jouer "$FRONT"
refus "sans compte rendu" "aucun compte rendu de répétition"
sain
echo "REPETITION_MAJ_WEB=ECHEC" > "$T/src/docs/reviews/2000-01-01-repetition-maj-web.md"
jouer "$FRONT"
refus "compte rendu en échec" "aucun compte rendu de répétition"
sain
rapport "$DEPART"
jouer "$FRONT"
refus "compte rendu d'un autre front" "ne porte pas sur"
sain
echo "# retouche" >> "$T/src/docs/ops/scripts/go-maj-web.sh"
jouer "$FRONT"
refus "scripts différents de la répétition" "ne porte pas sur"
git -C "$T/src" checkout -q -- docs/ops/scripts/go-maj-web.sh
sain
rm -f "${T:?}"/src/docs/reviews/2000-01-01-repetition-maj-web.md
jouer "$FRONT" SANS_REPETITION=1
refus "aucune dispense de répétition" "aucun compte rendu de répétition"

# ---------------------------------------------------------------- hors DRY : construction en échec, retour à vide
sain
jouer "$FRONT" DRY=0
expect "construction en échec : code" "$R" 1
dit "construction en échec : motif" "$O" "construction en échec"
expect "construction en échec : ni étiquette ni recréation" "$(grep -cE '^docker tag| up -d' "$S/appels")" 0
expect "construction en échec : checkout inchangé" "$(git -C "$T/prod" rev-parse HEAD)" "$DEPART"
sain
jouer retour DRY=0
expect "retour sans mise à jour : code" "$R" 1
dit "retour sans mise à jour : motif" "$O" "rien à revenir"
sain
printf 'phase=change\ncommit=%s\n' "$FRONT" > "$T/d/maj-etat.txt"
jouer "$FRONT"
refus "essai inachevé sous DRY" "état inachevé"
cp "$T/src/docs/ops/scripts/go-maj-web.sh" "$T/prod/go-maj-web.sh"
cp "$T/src/docs/ops/scripts/session.sh" "$T/prod/session.sh"
O=$(env -i HOME="$T/home" PATH="$T/shims:/usr/bin:/bin" TASKORA_PROJECT="$PROJ" TASKORA_CHECKOUT="$T/prod" \
  TASKORA_URL=http://127.0.0.1:1 D_MAJ="$T/d" STUB_DIR="$S" /bin/bash "$T/prod/go-maj-web.sh" "$FRONT" 2>&1 < /dev/null)
dit "lancé depuis le checkout de production" "$O" "hors du checkout de production"
rm -f "${T:?}/prod/go-maj-web.sh" "${T:?}/prod/session.sh"

# ---------------------------------------------------------------- après la recréation (docker et curl bouchonnés)
maj() { jouer "${1:-$FRONT}" DRY=0 MAJ_OBSERVATION_S=1 MAJ_ATTENTE_S=6 MAJ_BORNE_S=3 "${@:2}"; }
retour() { jouer retour DRY=0 MAJ_ATTENTE_S=6 MAJ_BORNE_S=3; }
pret() { sain; : > "$S/build-ok"; }
image() { cat "$S/web-image" 2> /dev/null || echo sha256:avant; }
tete() { git -C "$T/prod" rev-parse HEAD; }
# journaux PREFIXE : « nombre droits » des journaux de web sauvegardés (droits du dernier).
journaux() {
  local f n=0 d=""
  for f in "$T"/d/web-"$1"-*.log; do
    [ -f "$f" ] || continue
    n=$((n + 1))
    d=$(stat -f %Lp "$f")
  done
  echo "$n $d"
}
dernier() { local f d=""; for f in "$T"/d/web-"$1"-*.log; do [ ! -f "$f" ] || d=$f; done; echo "$d"; }
revenu() { # libellé : image, étiquette latest et checkout d'avant
  expect "$1 : image d'avant" "$(image)" sha256:avant
  expect "$1 : latest d'avant" "$(cat "$S/latest")" sha256:avant
  expect "$1 : checkout d'avant" "$(tete)" "$DEPART"
}

pret
maj
expect "succès : code" "$R" 0
dit "succès : verdict" "$O" "WEB MIS A JOUR"
dit "succès : coupure mesurée" "$O" "coupure mesurée : "
expect "succès : image construite en service" "$(image)" sha256:apres
expect "succès : checkout avancé" "$(tete)" "$FRONT"
expect "M1 : journal de web sauvegardé avant la recréation, en 0600" "$(journaux avant)" "1 600"
expect "M1 : contenu d'avant la recréation" "$(cat "$(dernier avant)" 2> /dev/null)" "ligne du journal de web sha256:avant"
dit "M1 : chemin dit à l'écran" "$O" "journal de web sauvegardé : $T/d/web-avant-"
# M2 : la commande « à défaut » affichée, jouée telle quelle avec les bouchons.
commande=$(sed -n 's/^à défaut : //p' <<< "$O" | tail -n 1)
dit "M2 : checkout avant l'image dans la commande affichée" "$commande" "git checkout --detach $DEPART && docker tag "
(env -i HOME="$T/home" PATH="$T/shims:/usr/bin:/bin" STUB_DIR="$S" STUB_PROD="$T/prod" /bin/bash -c "$commande" > /dev/null 2>&1 < /dev/null)
expect "M2 : commande affichée, code" "$?" 0
revenu "M2 : commande affichée jouée"

pret
maj
maj
expect "relance après succès : code" "$R" 0
dit "relance après succès : rien à faire" "$O" "DEJA TERMINE"

pret
maj
retour
expect "retour : code" "$R" 0
dit "retour : confirmé" "$O" "RETOUR CONFIRME"
revenu "retour"
expect "M1 : journal de web sauvegardé avant le retour, en 0600" "$(journaux retour)" "1 600"
expect "M1 : contenu d'avant le retour" "$(cat "$(dernier retour)" 2> /dev/null)" "ligne du journal de web sha256:apres"
dit "M1 : chemin du retour dit à l'écran" "$O" "journal de web sauvegardé : $T/d/web-retour-"

pret
maj "$FRONT" MAJ_PANNE=apres-recreation
expect "rouge après recréation : code" "$R" 1
dit "rouge après recréation : retour" "$O" "RETOUR CONFIRME"
revenu "rouge après recréation"
expect "rouge après recréation : journaux avant et retour" "$(journaux avant) / $(journaux retour)" "1 600 / 1 600"

pret
maj "$FRONT" MAJ_PANNE=apres-recreation:coupure
expect "arrêt brutal : code" "$R" 137
expect "arrêt brutal : web laissé sur la nouvelle image" "$(image)" sha256:apres
maj
expect "relance : code" "$R" 0
dit "relance : reprise" "$O" "reprise : un essai précédent a été coupé"
dit "relance : retour d'abord" "$O" "RETOUR CONFIRME"
dit "relance : puis succès" "$O" "WEB MIS A JOUR"
expect "relance : image construite" "$(image)" sha256:apres

# Ctrl-C pendant la recréation : docker n'est pas atteint, et le retour attend qu'elle soit finie.
pret
: > "$S/up-lent"
: > "$S/appels"
env -i HOME="$T/home" TMPDIR="${TMPDIR:-/tmp}" PATH="$T/shims:/usr/bin:/bin:/usr/sbin:/sbin" LANG=en_US.UTF-8 \
  STUB_DIR="$S" STUB_PROD="$T/prod" TASKORA_PROJECT="$PROJ" TASKORA_CHECKOUT="$T/prod" TASKORA_URL=http://127.0.0.1:1 \
  PRECONTROLE_MIN_H=0 D_MAJ="$T/d" D_IMPORT="$T/i2" MAJ_OBSERVATION_S=1 MAJ_ATTENTE_S=6 MAJ_BORNE_S=20 \
  perl -e 'use POSIX qw(setsid); setsid(); $SIG{INT} = "DEFAULT"; exec @ARGV or die' \
  /bin/bash "$T/src/docs/ops/scripts/go-maj-web.sh" "$FRONT" > "$T/ctrl-c.log" 2>&1 < /dev/null &
pid=$!
fin=$((SECONDS + 60))
until [ -f "$S/up-commence" ] || [ "$SECONDS" -ge "$fin" ]; do sleep 0.2; done
kill -INT -- "-$pid"
wait "$pid"
R=$?
sleep 1
O=$(cat "$T/ctrl-c.log")
expect "Ctrl-C pendant la recréation : code" "$R" 130
dit "Ctrl-C pendant la recréation : retour" "$O" "RETOUR CONFIRME"
expect "Ctrl-C pendant la recréation : recréation finie avant celle du retour" \
  "$(grep -oE '^fin-up|--force-recreate' "$S/appels" | tr '\n' ' ')" "fin-up --force-recreate "
revenu "Ctrl-C pendant la recréation"

# M1 : écriture ou lecture du journal en échec.
pret
: > "$S/logs-ko"
maj
expect "M1 : journal illisible, code" "$R" 1
dit "M1 : journal illisible, arrêt" "$O" "ARRET : journal de web non sauvegardé"
expect "M1 : journal illisible, pas de recréation" "$(grep -c ' up ' "$S/appels")" 0
pret
echo "$T/d" > "$S/dossier-ferme"
maj
chmod 700 "$T/d"
expect "M1 : écriture impossible, code" "$R" 1
dit "M1 : écriture impossible, arrêt" "$O" "ARRET : journal de web non sauvegardé"
expect "M1 : écriture impossible, pas de recréation" "$(grep -c ' up ' "$S/appels")" 0
pret
: > "$S/logs-ko-retour"
maj
retour
expect "M1 : sauvegarde en échec avant le retour, code" "$R" 0
dit "M1 : sauvegarde en échec, dit" "$O" "journal de web NON sauvegardé"
dit "M1 : sauvegarde en échec, le retour continue" "$O" "RETOUR CONFIRME"
revenu "M1 : retour sans journal"

# M3 : retour refusé sans rien toucher.
refuse_retour() { # libellé
  expect "$1 : code" "$R" 1
  dit "$1 : refus dit" "$O" "RETOUR REFUSE"
  expect "$1 : aucune commande qui change" "$(grep -cE '^docker tag| up -d| compose .* up ' "$S/appels")" 0
  expect "$1 : image inchangée" "$(image)" sha256:apres
}
pret
maj
git -C "$T/prod" checkout -q --detach "$SERVICES"
retour
refuse_retour "M3 : checkout à un autre commit"
expect "M3 : checkout à un autre commit, non touché" "$(tete)" "$SERVICES"
pret
maj
mv "$T/prod/.git" "$T/prod-git"
retour
mv "$T/prod-git" "$T/prod/.git"
refuse_retour "M3 : git illisible"
pret
maj
git -C "$T/prod" checkout -q --detach "$DEPART"
retour
expect "M3 : checkout déjà au commit d'avant, retour admis" "$R" 0
revenu "M3 : checkout déjà au commit d'avant"

# Retrait de Symfony : la mise à jour de web reste possible sans conteneur api.
for x in arrete absent; do
  pret
  echo "$x" > "$S/etat-api"
  maj
  expect "api $x : mise à jour, code" "$R" 0
  dit "api $x : verdict" "$O" "WEB MIS A JOUR"
done

# m2 : redémarrage pendant l'observation, bornes de temps, rien ne prouve que web sert.
for x in restarts demarrage; do
  pret
  echo "$x" > "$S/pendant"
  maj
  expect "m2 : redémarrage pendant l'observation ($x), code" "$R" 1
  dit "m2 : redémarrage pendant l'observation ($x), rouge" "$O" "ROUGE : web a redémarré pendant l'observation"
  revenu "m2 : redémarrage pendant l'observation ($x)"
done
for x in up tag show logs; do
  pret
  maj
  echo "$x" > "$S/fige"
  t=$SECONDS
  retour
  d=$((SECONDS - t))
  if [ "$d" -lt 30 ]; then ok "m2 : docker figé ($x), retour borné (${d} s)"; else bad "m2 : docker figé ($x), retour non borné (${d} s)"; fi
  dit "m2 : docker figé ($x), délai dit" "$O" "délai dépassé"
done
pret
maj
: > "$S/web-muet"
retour
expect "m2 : web muet, code" "$R" 1
dit "m2 : web muet, message exact" "$O" "RIEN NE PROUVE QUE WEB SERT (conteneur : running=true restarts=0 ; /api/health : 000 ; / : 000). Le site est peut-être coupé"

# ---------------------------------------------------------------- page à coller dans zsh
PAGE="$OPS/../commandes-maj-web.md"
mkdir -p "$T/blocs"
awk -v d="$T/blocs" '/^```bash$/ { n++; f = sprintf("%s/bloc-%02d", d, n); dans = 1; next } /^```/ { dans = 0 } dans { print > f }' "$PAGE" || exit 1
blocs=("$T"/blocs/bloc-*)
[ -f "${blocs[0]}" ] || bad "aucun bloc bash dans la page"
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
ok "${#blocs[@]} blocs examinés"
if command -v zsh > /dev/null; then
  P="$T/Sites"
  mkdir -p "$P/TrelloScoplan" "$T/colle-shims" "$T/colle-home/Downloads"
  for c in docker git bash rm; do
    printf '#!/bin/sh\nprintf "%%s\\n" "%s $*" >> "%s"\n' "$c" "$T/colles" > "$T/colle-shims/$c"
    chmod +x "$T/colle-shims/$c"
  done
  : > "$T/colles"
  cat "${blocs[@]}" | sed "s|/Users/macos/Sites|$P|g" > "$T/colle"
  O=$(cd "$T/colle-home" && env -i HOME="$T/colle-home" ZDOTDIR="$T/colle-home" PATH="$T/colle-shims:/usr/bin:/bin" TERM=dumb zsh -f -i < "$T/colle" 2>&1)
  for e in 'command not found' 'parse error' 'no matches found' 'no such file' 'unmatched' 'bad pattern'; do
    case "$O" in *"$e"*) bad "collage : « $e »" ;; esac
  done
  C=f0876a20f2c95a9ba233b6c86b69a7e912492f83
  R1="$P/wt-dc-go/docs/ops/scripts"
  expect "commandes reçues, dans l'ordre" "$(cat "$T/colles")" "git -C $P/wt-dc-go fetch origin
git -C $P/wt-dc-go checkout --detach origin/main
git -C $P/TrelloScoplan fetch origin
bash $R1/go-maj-web.sh $C
bash $R1/go-maj-web.sh $C
rm $T/colle-home/Downloads/essai-refus.json
bash $R1/go-maj-web.sh retour
git -C $P/TrelloScoplan checkout --detach 16946a84b529a5e5fc88320e845e84dbbf310c60
docker tag taskora-web:retour-maj-f0876a20f2c9 taskora-web:latest
docker compose up -d --no-deps --no-build web"
  expect "fichier d'essai créé" "$(cat "$T/colle-home/Downloads/essai-refus.json")" "{}"
else
  bad "zsh absent : collage non vérifié"
fi
texte=$(cat "$PAGE")
dit "page : silence pendant le retour (m1)" "$texte" "Personne ne doit importer ni téléverser pendant le retour"
dit "page : essai de l'import T2 avant la mise à jour" "$texte" "Lancer \`check-import-t2.sh essai\` et faire enregistrer son résultat **AVANT** la mise à jour de web"

rm -rf "${T:?}"
[ "$ko" = 0 ] && echo "gardes maj-web : tout vert" || echo "gardes maj-web : ROUGE"
exit "$ko"
