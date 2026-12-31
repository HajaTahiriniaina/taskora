#!/bin/bash
# Tests du pré-contrôle (REDEMARRAGE_VOULU) avec des bouchons : aucune commande Docker réelle, aucun secret,
# tout est dans un dossier temporaire créé ici. A jouer sous macOS (date BSD, bash 3.2) :
#   /bin/bash test-precontrole.sh   ; code 0 si tout est vert.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les bouchons
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
date -j -f %s 0 +%s > /dev/null 2>&1 || { echo "ECHEC date BSD (macOS) requise"; exit 1; }
T=$(mktemp -d "${TMPDIR:-/tmp}/test-precontrole.XXXXXX") || exit 1
ko=0
ok() { echo "OK    $*"; }
bad() { echo "ECHEC $*"; ko=1; }
expect() { if [ "$2" = "$3" ]; then ok "$1"; else bad "$1 : « $2 », attendu « $3 »"; fi; }
dit() { if grep -qF -- "$3" <<< "$2"; then ok "$1"; else bad "$1 : « $3 » absent"; fi; }
tait() { if grep -qF -- "$3" <<< "$2"; then bad "$1 : « $3 » présent"; else ok "$1"; fi; }

PROJ=taskora-pc-test
mkdir -p "$T/shims" "$T/checkout" "$T/d" "$T/home"

# ---------------------------------------------------------------- bouchons en tête du PATH
cat > "$T/shims/docker" << 'STUB'
#!/bin/sh
a="$*"
case "$1" in
  version) exit 0 ;;
  info) echo 17179869184; exit 0 ;;
  ps)
    [ -z "${STUB_PS_KO:-}" ] || exit 1
    case "$a" in
      *"-api-1"*)
        case "${STUB_API:-marche}" in
          marche) echo abc123 ;;
          arrete) case "$a" in "ps -aq "*) echo abc123 ;; esac ;;
        esac ;;
    esac
    for s in ${STUB_EXTRA:-}; do
      case "$a" in *"-$s-1"*) echo abc123 ;; esac
    done
    exit 0 ;;
  inspect)
    case "$a" in
      *"--format {{.State.StartedAt}}"*) echo "$STUB_DEMON" ;;
      *"started="*)
        h=healthy r=0
        case "$2" in *"-${STUB_MALADE:-aucun}-1") h=${STUB_SANTE:-healthy} r=${STUB_RESTARTS:-0} ;; esac
        echo "/$2 started=x running=true restarts=$r health=$h" ;;
      *) echo x ;;
    esac
    exit 0 ;;
  *) exit 0 ;;
esac
STUB
cat > "$T/shims/curl" << 'STUB'
#!/bin/sh
for u in "$@"; do :; done
case "$u" in
  */api/health) printf '%s' "${STUB_H:-200}" ;;
  */api/boards) printf '%s' "${STUB_B:-401}" ;;
  *) printf 000 ;;
esac
STUB
printf '#!/bin/sh\necho "{ sec = $STUB_BOOT, usec = 0 }"\n' > "$T/shims/sysctl"
printf '#!/bin/sh\necho "Filesystem 1G-blocks Used Available"; echo "x 500 100 400"\n' > "$T/shims/df"
printf '#!/bin/sh\nshift\nexec "$@"\n' > "$T/shims/timeout"
chmod +x "$T/shims/docker" "$T/shims/curl" "$T/shims/sysctl" "$T/shims/df" "$T/shims/timeout"

git -C "$T/checkout" init -q && git -C "$T/checkout" -c user.name=t -c user.email=t@exemple.test commit -q --allow-empty -m depart || exit 1

NOW=$(date +%s)
M=60
H=3600
heure() { date -r "$1" '+%Y-%m-%d %H:%M'; } # heure du Mac, forme de la déclaration
utc() { date -u -r "$1" '+%Y-%m-%dT%H:%M:%S.123456789Z'; }

# jouer DEMARRAGE_MACHINE DEMARRAGE_DEMON [DECLARATION] ; sortie dans $G, code dans $R
SCRIPT=precontrole.sh
ARGS=()
jouer() {
  local boot=$1 demon
  local voulu=(-u REDEMARRAGE_VOULU)
  demon=$(utc "$2")
  [ $# -lt 3 ] || voulu=(REDEMARRAGE_VOULU="$3")
  G=$(env "${voulu[@]}" PATH="$T/shims:/usr/bin:/bin:/usr/sbin:/sbin" HOME="$T/home" \
    DOCKER_HOST=unix:///nonexistent STUB_BOOT="$boot" STUB_DEMON="$demon" \
    TASKORA_PROJECT="$PROJ" TASKORA_CHECKOUT="$T/checkout" TASKORA_URL=http://127.0.0.1:1 \
    D_DC="$T/d" D_GATEWAY="$T/d/gw" D_IMPORT="$T/d/i" \
    bash "$OPS/$SCRIPT" ${ARGS[@]+"${ARGS[@]}"} 2>&1 < /dev/null)
  R=$?
}
vert() { expect "$1 : code" "$R" 0; dit "$1 : verdict" "$G" "PRE-CONTROLE VERT"; }
rouge() { expect "$1 : code" "$R" 1; dit "$1 : motif" "$G" "$2"; }

# ---------------------------------------------------------------- sans déclaration : règle des 24 h inchangée
jouer $((NOW - 30 * H)) $((NOW - 30 * H))
vert "sans déclaration, 30 h"
jouer $((NOW - 2 * H)) $((NOW - 2 * H))
rouge "sans déclaration, 2 h" "moins de 24 h sans redémarrage du démon"
STUB_H=500 jouer $((NOW - 30 * H)) $((NOW - 30 * H))
vert "sans déclaration, /api/health 500 seulement affiché"
jouer $((NOW - 30 * H)) $((NOW - 30 * H)) ""
vert "déclaration vide = absente"

# ---------------------------------------------------------------- voulu juste
B=$((NOW - 2 * H))
jouer "$B" $((B + 2 * M)) "$(heure "$B")"
vert "voulu juste (machine et démon ensemble)"
dit "voulu juste : déclaration affichée" "$G" "redémarrage voulu déclaré : $(heure "$B")"
dit "voulu juste : /api/boards relevé" "$G" "/api/boards: 401"
jouer "$B" $((B + 29 * M)) "$(heure "$B")"
vert "démon 29 min après l'heure déclarée"
jouer "$B" $((B + 31 * M)) "$(heure "$B")"
rouge "démon 31 min après l'heure déclarée" "démon non déclaré"
jouer $((NOW - 40 * H)) "$B" "$(heure "$B")"
vert "Docker seul redémarré, machine de plus de 24 h"

# ---------------------------------------------------------------- voulu périmé, redémarrage postérieur
jouer "$B" "$B" "$(heure $((NOW - 26 * H)))"
rouge "voulu périmé" "sans démarrage correspondant"
jouer $((NOW - 40 * H)) $((NOW - 40 * H)) "$(heure $((NOW - 70 * H)))"
rouge "voulu périmé, même sans redémarrage récent" "sans démarrage correspondant"
jouer $((NOW - 40 * H)) $((NOW - 1 * H)) "$(heure $((NOW - 5 * H)))"
rouge "Docker redémarré après la déclaration" "démon non déclaré"
jouer $((NOW - 1 * H)) $((NOW - 1 * H)) "$(heure $((NOW - 5 * H)))"
rouge "Mac redémarré après la déclaration" "machine non déclaré"

# ---------------------------------------------------------------- deux déclarations (cas du 28/12)
# Mac relancé deux fois à 5 min d'écart, puis Docker seul redémarré plus tard.
B1=$((NOW - 6 * H - 5 * M))
B2=$((NOW - 6 * H))
DK=$((NOW - 2 * H))
jouer "$B2" "$DK" "$(heure "$B2"),$(heure "$DK")"
vert "deux déclarations"
jouer "$B2" "$DK" "$(heure "$DK"), $(heure "$B1")"
vert "deux déclarations, premier des deux démarrages du Mac, ordre inverse"
jouer "$B2" "$DK" "$(heure "$DK")"
rouge "Mac récent non déclaré" "machine non déclaré"
jouer "$B2" "$DK" "$(heure "$B2")"
rouge "Docker redémarré ensuite, non déclaré" "démon non déclaré"
jouer "$B2" "$DK" "$(heure "$DK"),$(heure $((NOW - 30 * H)))"
rouge "seconde déclaration périmée" "sans démarrage correspondant"
jouer "$B2" "$DK" "$(heure "$B2"),$(heure "$DK"),$(heure "$DK")"
rouge "trois déclarations" "illisible"

# ---------------------------------------------------------------- valeur illisible
J=$(date -r "$B" +%Y-%m-%d)
for v in oui "$J" "07:16" "$J 7:16" "$J 07:16:00" "2026-13-01 07:00" "2026-02-31 07:00" "$J 25:00" \
  "$(heure "$B")," "$(heure "$B") ; $(heure "$B")" "$(heure "$B")
$(heure "$B")"; do
  jouer "$B" "$B" "$v"
  rouge "illisible « $v »" "REDEMARRAGE_VOULU illisible"
done
jouer $((NOW - 30 * H)) $((NOW - 30 * H)) oui
rouge "illisible même sans redémarrage récent" "REDEMARRAGE_VOULU illisible"

# ---------------------------------------------------------------- critères stricts avec l'option
D1=$(heure "$B")
STUB_H=500 jouer "$B" "$B" "$D1"
rouge "strict : /api/health 500" "/api/health à 500"
STUB_H=000 jouer "$B" "$B" "$D1"
rouge "strict : /api/health muet" "/api/health à 000"
STUB_B=200 jouer "$B" "$B" "$D1"
rouge "strict : /api/boards 200" "/api/boards à 200"
STUB_MALADE=board STUB_SANTE=unhealthy jouer "$B" "$B" "$D1"
rouge "strict : conteneur non sain" "board non sain"
STUB_MALADE=api STUB_SANTE=starting jouer "$B" "$B" "$D1"
rouge "strict : conteneur en démarrage" "api non sain"
STUB_MALADE=web STUB_RESTARTS=1 jouer "$B" "$B" "$D1"
rouge "strict : conteneur redémarré" "web a redémarré"
STUB_EXTRA="attachment import gateway" jouer "$B" "$B" "$D1"
vert "strict : services ajoutés sains"
STUB_EXTRA=attachment STUB_MALADE=attachment STUB_SANTE=unhealthy jouer "$B" "$B" "$D1"
rouge "strict : service ajouté non sain" "attachment non sain"
STUB_PS_KO=1 jouer "$B" "$B" "$D1"
rouge "strict : liste des conteneurs illisible" "liste des conteneurs illisible"

# ---------------------------------------------------------------- retrait de Symfony : api présent, arrêté, supprimé
jouer "$B" "$B" "$D1"
dit "api en marche : contrôlé" "$G" "/$PROJ-api-1 started="
STUB_API=absent STUB_MALADE=api STUB_SANTE=unhealthy jouer "$B" "$B" "$D1"
vert "api supprimé"
tait "api supprimé : non contrôlé" "$G" "/$PROJ-api-1 started="
STUB_API=arrete STUB_MALADE=api STUB_SANTE=unhealthy jouer "$B" "$B" "$D1"
vert "api arrêté (geste 4)"
dit "api arrêté : annoncé" "$G" "$PROJ-api-1 arrêté"
STUB_PS_KO=1 jouer $((NOW - 30 * H)) $((NOW - 30 * H))
rouge "liste illisible, sans déclaration" "liste des conteneurs illisible"

# ---------------------------------------------------------------- les appelants laissent passer la variable
for f in "$OPS"/go-*.sh; do
  # Sans script de go (go-maj-web.sh retiré), le motif reste tel quel : rien à contrôler, aucun « OK ».
  [ -e "$f" ] || continue
  l=$(cat "$f")
  tait "${f##*/} : environnement non vidé" "$l" "env -i"
  # Une valeur écrite par un script vaudrait valeur par défaut : seul le texte d'aide peut montrer la forme.
  l=$(grep -E '^[[:space:]]*(export[[:space:]]+)?REDEMARRAGE_VOULU=|unset REDEMARRAGE_VOULU' "$f")
  expect "${f##*/} : aucune valeur posée" "$l" ""
done

rm -rf "${T:?}"
[ "$ko" = 0 ] && echo "precontrole : tout vert" || echo "precontrole : ROUGE"
exit "$ko"
