#!/bin/bash
# Tests des gardes du déploiement commun avec des bouchons : aucune commande Docker réelle, aucun secret,
# tout est dans un dossier temporaire créé ici. Usage : test-dc-gardes.sh   ; code 0 si tout est vert.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les bouchons
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
T=$(mktemp -d "${TMPDIR:-/tmp}/test-dc-gardes.XXXXXX") || exit 1
ko=0
ok() { echo "OK    $*"; }
bad() { echo "ECHEC $*"; ko=1; }
expect() { if [ "$2" = "$3" ]; then ok "$1"; else bad "$1 : « $2 », attendu « $3 »"; fi; }
dit() { if grep -qF -- "$3" <<< "$2"; then ok "$1"; else bad "$1 : « $3 » absent"; fi; }
tait() { if grep -qF -- "$3" <<< "$2"; then bad "$1 : « $3 » présent"; else ok "$1"; fi; }

PROJ=taskora-dc-test
JET="$PROJ-dc-restauration"
mkdir -p "$T/shims" "$T/checkout" "$T/d" "$T/home"

# ---------------------------------------------------------------- bouchons en tête du PATH
cat > "$T/shims/docker" << 'EOF'
#!/bin/sh
printf '%s\n' "docker $*" >> "$STUB_LOG"
a="$*"
case "$1" in
  ps)
    case "$a" in *dc-restauration*)
      [ "${STUB_PS_KO:-}" != jetable ] || exit 1
      [ -z "${STUB_JETABLE:-}" ] || [ -e "$STUB_T/jetable-retire" ] || echo abc123
      exit 0 ;;
    esac
    [ "${STUB_PS_KO:-}" != services ] || exit 1
    exit 0 ;;
  rm) case "$a" in *dc-restauration*) : > "$STUB_T/jetable-retire" ;; esac; exit 0 ;;
  inspect)
    case "$a" in *config_files*) echo "$STUB_T/checkout/docker-compose.yml" ;; *Env*) ;; *) echo x ;; esac
    exit 0 ;;
  compose)
    case "$a" in
      *"taskora-upstream show"*) cat "$STUB_T/d/dc-amonts-avant.txt" ;;
      *data_length*) echo "${STUB_OCTETS:-1048576}" ;;
      *" config "*) exit 1 ;;
    esac
    exit 0 ;;
  info) echo 17179869184; exit 0 ;;
  *) exit 0 ;;
esac
EOF
printf '#!/bin/sh\necho 000\n' > "$T/shims/curl"
printf '#!/bin/sh\necho "Filesystem 1G-blocks Used Available"; echo "x 500 100 ${STUB_DISQUE:-400}"\n' > "$T/shims/df"
chmod +x "$T/shims/docker" "$T/shims/curl" "$T/shims/df"

git -C "$T/checkout" init -q && git -C "$T/checkout" -c user.name=t -c user.email=t@exemple.test commit -q --allow-empty -m depart || exit 1
TETE=$(git -C "$T/checkout" rev-parse HEAD)
printf 'IDENTITY_UPSTREAM=identity:8080\n' > "$T/d/dc-amonts-avant.txt"

jouer() { # jouer SCRIPT ARGS... ; sortie dans $G, code dans $R, appels Docker dans $L
  local script=$1
  shift
  : > "$T/appels"
  rm -f "$T/jetable-retire"
  G=$(PATH="$T/shims:/usr/bin:/bin:/usr/sbin:/sbin" HOME="$T/home" DOCKER_HOST=unix:///nonexistent \
    STUB_T="$T" STUB_LOG="$T/appels" TASKORA_PROJECT="$PROJ" TASKORA_CHECKOUT="$T/checkout" \
    TASKORA_URL=http://127.0.0.1:1 D_DC="$T/d" DC_DEPART="$TETE" PRECONTROLE_MIN_H=0 \
    bash "$OPS/$script" "$@" 2>&1 < /dev/null)
  R=$?
  L=$(cat "$T/appels")
}

# ---------------------------------------------------------------- retour : MariaDB jetable laissé par kill -9
rm -f "$T/d/dc-etat.txt"
STUB_JETABLE=1 jouer dc-retour.sh
expect "retour sans état, jetable présent : code" "$R" 0
dit "jetable retiré par son nom exact" "$L" "docker rm -f $JET"
dit "jetable reconnu à son nom exact" "$L" "name=^$JET\$"
dit "jetable reconnu à son étiquette" "$L" "label=taskora.dc-restauration=$PROJ"
dit "retrait annoncé" "$G" "$JET retiré"
jouer dc-retour.sh
expect "retour sans état, pas de jetable : code" "$R" 0
tait "rien à retirer" "$L" "docker rm"
STUB_PS_KO=jetable jouer dc-retour.sh
expect "retour, liste des conteneurs illisible (jetable) : code" "$R" 1
dit "liste illisible annoncée" "$G" "liste des conteneurs illisible"

# ---------------------------------------------------------------- retour : « docker ps » en échec = arrêt
: > "$T/d/dc-nginx-avant.conf"
: > "$T/d/board.override.yml"
printf 'releve=fait\ncommit=%s\ncommit_avant=%s\nref_avant=%s\ncompose_avant=a\ncompose_apres=a\ncc_surcouche=%s\n' \
  "$TETE" "$TETE" "$TETE" "$T/d/board.override.yml" > "$T/d/dc-etat.txt"
STUB_PS_KO=services jouer dc-retour.sh
expect "retour, docker ps en échec : code" "$R" 1
dit "retour, docker ps en échec : annoncé" "$G" "liste des conteneurs illisible"
tait "retour, docker ps en échec : checkout non entamé" "$G" "Checkout d'avant"
rm -f "$T/d/dc-etat.txt"

# ---------------------------------------------------------------- pré-contrôle
STUB_PS_KO=services jouer dc-precontrole.sh "$TETE" local sans-import
expect "pré-contrôle, docker ps en échec : code" "$R" 1
dit "pré-contrôle, docker ps en échec : arrêt" "$G" "ARRET : liste des conteneurs illisible"
tait "pré-contrôle, docker ps en échec : rien après" "$G" "== Images du commit"
STUB_JETABLE=1 jouer dc-precontrole.sh "$TETE" local sans-import
dit "pré-contrôle : jetable signalé" "$G" "ROUGE : le conteneur $JET existe"
dit "pré-contrôle : remède nommé" "$G" "dc-retour.sh"
tait "pré-contrôle : ne retire rien" "$L" "docker rm"
jouer dc-precontrole.sh "$TETE" local sans-import
tait "pré-contrôle sans jetable : pas de signalement" "$G" "le conteneur $JET existe"
dit "pré-contrôle : taille de la base et jetable" "$G" "base : 1 Mio ; MariaDB jetable : tmpfs 515 Mio, mémoire 1283 Mio"
STUB_OCTETS=2147483648 jouer dc-precontrole.sh "$TETE" local sans-import
dit "pré-contrôle : base trop grosse refusée" "$G" "ROUGE : base trop grosse"
STUB_OCTETS=524288000 STUB_DISQUE=6 jouer dc-precontrole.sh "$TETE" local sans-import
dit "pré-contrôle : disque jugé avec la base" "$G" "ROUGE : disque insuffisant pour les sauvegardes"
STUB_OCTETS=illisible jouer dc-precontrole.sh "$TETE" local sans-import
dit "pré-contrôle : taille illisible = rouge" "$G" "ROUGE : taille de la base illisible"

# ---------------------------------------------------------------- fonctions : bornes du jetable, rechargement de nginx
fonctions() { # fonctions CODE : exécute CODE avec commun-dc.sh et des bouchons en fonctions
  : > "$T/appels"
  G=$(PROJET="$PROJ" D="$T/d" CHECKOUT="$T/checkout" STUB_LOG="$T/appels" bash -c '
    set -u -o pipefail
    . "$0/commun-dc.sh"
    hors() { "$@" < /dev/null; }
    docker() {
      printf "docker %s\n" "$*" >> "$STUB_LOG"
      case "$*" in
        "inspect "*) echo sha256:base ;;
        "exec -i "*) cat > /dev/null; printf "CNT\tapp.t\t1\nTAB\tapp.t\n" ;;
        *" cat /etc/nginx/conf.d/default.conf") cat "$D/dc-nginx-avant.conf" ;;
        *"nginx -s reload"*) [ -z "${STUB_RELOAD_KO:-}" ] ;;
      esac
    }
    dbq() {
      case "$1" in
        *data_length*) echo "${STUB_OCTETS:-1048576}" ;;
        *CNT*) printf "CNT\tapp.t\t1\n" ;;
        *) echo app.t ;;
      esac
    }
    dump() { : > "$D/dump-$1.sql"; echo "dump-$1.sql : 0 octets ; Dump completed=1"; }
    '"$1" "$OPS" 2>&1)
  R=$?
  L=$(cat "$T/appels")
}
fonctions 'sauvegarde_prouvee essai'
expect "preuve de restauration : code" "$R" 0
lance=$(grep '^docker run ' <<< "$L")
dit "jetable : mémoire bornée, sans échange disque" "$lance" "--memory 1283m --memory-swap 1283m"
dit "jetable : taille du tmpfs" "$lance" "--tmpfs /var/lib/mysql:size=515m"
dit "jetable : étiquette" "$lance" "--label taskora.dc-restauration=$PROJ"
dit "jetable : sans réseau" "$lance" "--network none"
STUB_OCTETS=2147483648 fonctions 'sauvegarde_prouvee essai'
expect "base trop grosse : code" "$R" 1
tait "base trop grosse : aucun conteneur lancé" "$L" "docker run"
STUB_OCTETS=illisible fonctions 'sauvegarde_prouvee essai'
expect "taille illisible : code" "$R" 1
tait "taille illisible : aucun conteneur lancé" "$L" "docker run"

printf 'server {}\n' > "$T/d/dc-nginx-avant.conf"
fonctions 'rejouer_limite'
expect "fichier déjà bon : code" "$R" 0
dit "fichier déjà bon : nginx vérifié puis rechargé" "$L" "nginx -t -q && nginx -s reload"
tait "fichier déjà bon : rien réécrit" "$L" "docker cp"
STUB_RELOAD_KO=1 fonctions 'rejouer_limite'
expect "fichier déjà bon, rechargement en échec : code" "$R" 1

rm -rf "${T:?}"
[ "$ko" = 0 ] && echo "dc-gardes : tout vert" || echo "dc-gardes : ROUGE"
exit "$ko"
