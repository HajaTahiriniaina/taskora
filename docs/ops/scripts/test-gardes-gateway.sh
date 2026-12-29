#!/bin/bash
# Tests des preuves et invariants de la gateway (commun-gateway.sh) et de l'attente d'import (session.sh),
# avec des bouchons : aucune commande Docker réelle, aucun secret. Usage : test-gardes-gateway.sh
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées par le bash lancé
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
T=$(mktemp -d "${TMPDIR:-/tmp}/test-gardes-gateway.XXXXXX") || exit 1
ko=0
ok() { echo "OK    $*"; }
bad() { echo "ECHEC $*"; ko=1; }
expect() { if [ "$2" = "$3" ]; then ok "$1"; else bad "$1 : « $2 », attendu « $3 »"; fi; }
dit() { if grep -qF -- "$3" <<< "$2"; then ok "$1"; else bad "$1 : « $3 » absent"; fi; }
mkdir -p "$T/ops/scripts" "$T/a" "$T/n" "$T/i" "$T/checkout"

jouer() { # jouer CODE [ARGS...] : CODE après commun-gateway.sh ; sortie dans $G, code dans $R
  local code=$1
  shift
  G=$(env OPS="$T/ops/scripts" D="$T" CHECKOUT="$T/checkout" PROJET=taskora-gw-test \
    D_ATTACH="$T/a" D_NOTIF="$T/n" D_IMPORT="$T/i" \
    bash -c 'set -u -o pipefail; . "$0/commun-gateway.sh"; '"$code" "$OPS" "$@" 2>&1 < /dev/null)
  R=$?
}

# ---------------------------------------------------------------- invariants de board
complet="V1.open_card_positions=3 V3.card_seq_behind=0 V3.duplicate_numbers=0 V4.owner=0 V5.assignee_not_member=0 V7.card_list_board=0 V8.outbox_failed=0"
invariants() { # fichier -> code et nom de l'invariant fautif
  jouer 'invariants_nuls board "$1"; r=$?; echo "${INVARIANT:-}"; exit $r' "$1"
}
tr ' ' '\n' <<< "$complet" > "$T/board"
invariants "$T/board"
expect "board : invariants à zéro (V1 non exigé)" "$R" 0
for v in V3.card_seq_behind V3.duplicate_numbers V4.owner V5.assignee_not_member V7.card_list_board V8.outbox_failed; do
  tr ' ' '\n' <<< "$complet" | sed "s/^$v=0\$/$v=1/" > "$T/faux"
  invariants "$T/faux"
  expect "board : $v non nul refusé" "$R $G" "1 $v"
  tr ' ' '\n' <<< "$complet" | grep -v "^$v=" > "$T/faux"
  invariants "$T/faux"
  expect "board : $v absent refusé" "$R $G" "1 $v"
done

# ---------------------------------------------------------------- preuve d'import T2
for n in 1 2 3 4; do
  echo T > "$T/a/at$n-T0.txt"
  echo T > "$T/a/at$n-conforme.txt"
done
echo T1 > "$T/n/n1-T0.txt"
echo T2 > "$T/n/nt2-T0.txt"
echo T3 > "$T/n/nt3-T0.txt"
echo I1 > "$T/i/i1-T0.txt"
registre() {
  {
    for x in identity board-T1 board-T2 board-T3 board-T4 board-T5; do echo "CONFORME $x ref"; done
    echo "CONFORME notification-T1 T0=T1 ref"
    echo "CONFORME notification-T2 T0=T2 ref"
    echo "CONFORME notification-T3 T0=T3 ref"
    echo "CONFORME import-T1 T0=I1 ref"
    [ $# = 0 ] || echo "$1"
  } > "$T/ops/conformite-tranches.md"
}
preuves() { jouer 'conformite_tranches "$1"' "$1"; }
sans=$(printf 'API_GATEWAY_UPSTREAM=legacy\nIMPORT_T2_UPSTREAM=api:80')
avec=$(printf 'API_GATEWAY_UPSTREAM=legacy\nIMPORT_T2_UPSTREAM=import:8080')
registre
preuves "$sans"
expect "T2 sur api:80 : aucune preuve exigée" "$R" 0
preuves "$avec"
expect "T2 routée sans preuve : refus" "$R" 1
dit "T2 routée sans preuve : nommée" "$G" "tranche non conforme : import-T2"
echo I2 > "$T/i/i2-T0.txt"
registre "CONFORME import-T2 T0=ancien ref"
preuves "$avec"
expect "T2 routée, preuve d'une autre bascule : refus" "$R" 1
registre "CONFORME import-T2 T0=I2 ref"
preuves "$avec"
expect "T2 routée et prouvée" "$R" 0
preuves ""
expect "amont d'import T2 illisible : refus" "$R" 1

# ---------------------------------------------------------------- attente d'import : pas quand un rouge est acquis
attendre() { # attendre INITIALISATION : un 503 « import en cours » que rien ne suit
  : > "$T/appels"
  G=$(APPELS="$T/appels" bash -c '
    set -u -o pipefail
    TASKORA_PROJECT=taskora-gw-test TASKORA_CHECKOUT="$1" TASKORA_URL=x D="$1"
    . "$0/session.sh"
    docker() {
      echo appel >> "$APPELS"
      echo "x - - [28/Dec/2026:10:00:00 +0000] \"POST /api/import/trello HTTP/1.1\" 503 69 \"-\" \"-\" rt=20.001"
    }
    '"$1"'
    IMPORT_ATTENTE_S=1 import_attendre 2026-12-28T10:00:00Z' "$OPS" "$T/checkout" 2>&1)
  R=$?
  L=$(cat "$T/appels")
}
attendre ':'
expect "ko non défini : journal relu" "${L:+oui}" oui
attendre 'ko=0; KO=0'
expect "aucun rouge : journal relu" "${L:+oui}" oui
attendre 'ko=1'
expect "rouge acquis (ko) : aucune attente" "$R ${L:-rien}" "0 rien"
attendre 'KO=1'
expect "rouge acquis (KO) : aucune attente" "$R ${L:-rien}" "0 rien"

# Le contrôle à chaud est un autre processus : le go doit lui transmettre son rouge. On rejoue la ligne qui
# précède l'appel et l'appel, avec un contrôle factice qui affiche l'attente reçue.
mkdir -p "$T/faux-ops"
for s in go-import-t1 go-notification-t1 go-notification-t2 go-notification-t3; do
  appel=$(grep -B1 -E '^bash "\$OPS/check-[a-z0-9-]+\.sh" chaud ' "$OPS/$s.sh")
  nom=$(sed -nE 's/^bash "\$OPS\/(check-[a-z0-9-]+\.sh)".*/\1/p' <<< "$appel")
  [ -n "$nom" ] || { bad "$s : appel du contrôle à chaud introuvable"; continue; }
  printf 'echo "attente=${IMPORT_ATTENTE_S:-defaut}"\n' > "$T/faux-ops/$nom"
  for k in 0 1; do
    G=$(env -u IMPORT_ATTENTE_S OPS="$T/faux-ops" T0=x bash -c 'set -u; bad() { :; }; ko=$1; eval "$2"' sh "$k" "$appel" 2>&1)
    attendu=defaut
    [ "$k" = 0 ] || attendu=0
    expect "$s, ko=$k : attente transmise au contrôle à chaud" "$G" "attente=$attendu"
  done
done

# ---------------------------------------------------------------- porte de répétition : les seuls scripts de la bascule
# La liste REP_SCRIPTS doit être exactement ce que les trois scripts lancés par l'utilisateur sourcent ou
# appellent, de proche en proche. Toute référence « $OPS/ » doit nommer son fichier (rien de calculé).
suivre() { # suivre DOSSIER ENTREE... : noms des scripts atteints, triés, sur une ligne ; code 1 si illisible
  local d=$1 f n vus=" " i=0 refs
  shift
  local file=("$@")
  while [ "$i" -lt "${#file[@]}" ]; do
    f=${file[$i]}
    i=$((i + 1))
    case "$vus" in *" $f "*) continue ;; esac
    [ -f "$d/$f" ] || { echo "absent : $f"; return 1; }
    vus="$vus$f "
    refs=$(sed -E '/^[[:space:]]*#/d' "$d/$f" | grep -oE '\$\{?OPS\}?/[^" ;)|]*') || refs=""
    while IFS= read -r n; do
      [ -n "$n" ] || continue
      n=${n#*/}
      case "$n" in
        ../conformite-tranches.md | ../../reviews/*) ;;
        *'$'* | */* | *'*'*) echo "référence non suivie dans $f : $n"; return 1 ;;
        *.sh) file+=("$n") ;;
        *) echo "référence inconnue dans $f : $n"; return 1 ;;
      esac
    done <<< "$refs"
  done
  tr ' ' '\n' <<< "$vus" | grep . | sort | tr '\n' ' '
}
ENTREES="go-gateway.sh check-gateway.sh retour-gateway.sh"
# shellcheck disable=SC2086 # liste de noms
atteints=$(suivre "$OPS" $ENTREES)
expect "scripts de la bascule suivis depuis les trois entrées" "$?" 0
jouer 'tr " " "\n" <<< "$REP_SCRIPTS" | grep . | sort | tr "\n" " "'
expect "REP_SCRIPTS est la liste suivie" "$G" "$atteints"
# Témoin : un script appelé en plus est bien vu.
mkdir -p "$T/suivi"
printf '. "$OPS/b.sh"\n' > "$T/suivi/a.sh"
printf '# bash "$OPS/commentaire.sh"\nbash "$OPS/c.sh" x\n' > "$T/suivi/b.sh"
: > "$T/suivi/c.sh"
expect "témoin : suivi de proche en proche, commentaires écartés" "$(suivre "$T/suivi" a.sh)" "a.sh b.sh c.sh "
printf 'bash "$OPS/$x.sh"\n' > "$T/suivi/c.sh"
suivre "$T/suivi" a.sh > /dev/null
expect "témoin : un nom calculé est refusé" "$?" 1

depot="$T/depot"
mkdir -p "$depot/docs/ops/scripts" "$depot/docs/reviews" "$depot/services/gateway"
g() { git -C "$depot" -c user.name=t -c user.email=t@exemple.test -c commit.gpgsign=false "$@"; }
# shellcheck disable=SC2086
for f in $atteints go-import-t2.sh; do echo "# $f" > "$depot/docs/ops/scripts/$f"; done
echo code > "$depot/services/gateway/pom.xml"
g init -q && g add -A && g commit -qm un || bad "dépôt factice"
joue=$(g rev-parse HEAD)
printf 'REPETITION_GATEWAY=REUSSIE\nREPETITION_GATEWAY_COMMIT=%s\n' "$joue" > "$depot/docs/reviews/x-repetition-gateway.md"
porte() {
  G=$(env OPS="$depot/docs/ops/scripts" CHECKOUT="$depot" D="$T" bash -c \
    'set -u -o pipefail; stop() { echo "ARRET $*"; exit 1; }; . "$0/commun-gateway.sh"; repetition' "$OPS" 2>&1)
  R=$?
}
porte
expect "porte : code et scripts joués" "$R" 0
echo change >> "$depot/docs/ops/scripts/go-import-t2.sh"
porte
expect "porte : un script étranger à la bascule modifié ne l'invalide pas" "$R" 0
for f in $atteints; do
  echo change >> "$depot/docs/ops/scripts/$f"
  porte
  expect "porte : $f modifié = refus" "$R" 1
  g checkout -q -- "docs/ops/scripts/$f"
done
rm "${depot:?}/docs/ops/scripts/precontrole.sh"
porte
expect "porte : script de la bascule supprimé = refus" "$R" 1
g checkout -q -- docs/ops/scripts/precontrole.sh
echo change >> "$depot/services/gateway/pom.xml"
porte
expect "porte : code modifié = refus" "$R" 1
g checkout -q -- services/gateway/pom.xml

# ---------------------------------------------------------------- preuve d'essai identity et board-T1 (lecture seule)
B="$T/preuve"
mkdir -p "$B/shims" "$B/checkout"
cat > "$B/shims/docker" << 'EOF'
#!/bin/bash
echo "docker $*" >> "$B/appels"
case "$*" in
  *"taskora-upstream show"*) cat "$B/amonts" ;;
  *"logs "*-web-1) cat "$B/web" ;;
  *"logs "*-identity-1) cat "$B/identity" ;;
  *"logs "*-board-1) cat "$B/board" ;;
  *) echo "commande non prévue" >&2; exit 1 ;;
esac
EOF
cat > "$B/shims/curl" << 'EOF'
#!/bin/bash
cat "$B/entetes"
EOF
chmod +x "$B/shims/docker" "$B/shims/curl"
ligne() { echo "1.2.3.4 - - [28/Dec/2026:10:00:00 +0000] \"$1 $2 HTTP/1.1\" $3 10 \"-\" \"${4:-Mozilla/5.0}\" rt=0.010"; }
essai_complet() {
  ligne POST /api/auth/login 200
  ligne PATCH /api/me 200
  ligne GET /api/boards 200
  ligne GET /api/boards/12 200
  ligne PATCH /api/boards/12 200
}
preuve_neuve() {
  essai_complet > "$B/web"
  printf 'IDENTITY_UPSTREAM=identity:8080\nBOARD_T1_UPSTREAM=board:8080\n' > "$B/amonts"
  echo "INFO rien" > "$B/identity"
  echo "INFO rien" > "$B/board"
  # En-têtes réels du refus anonyme d'identity et de board : sans « Pragma », car leur point d'entrée pose déjà
  # « Cache-Control » et Spring Security n'ajoute alors ni Pragma ni Expires.
  entetes_spring > "$B/entetes"
  : > "$B/appels"
}
entetes_spring() {
  printf '%s\r\n' 'HTTP/1.1 401 ' 'WWW-Authenticate: Bearer' 'Cache-Control: no-cache, private' \
    'Content-Type: application/json' 'X-Content-Type-Options: nosniff' 'X-XSS-Protection: 0' 'X-Frame-Options: DENY' ''
}
preuve() {
  G=$(env B="$B" PATH="$B/shims:$PATH" HOME="$B" D="$B/d" TASKORA_PROJECT=taskora-gw-test \
    TASKORA_CHECKOUT="$B/checkout" TASKORA_URL=http://x bash "$OPS/check-preuve-t1.sh" 2>&1)
  R=$?
}
preuve_neuve
preuve
expect "preuve : essai complet" "$R" 0
dit "preuve : verdict" "$G" "PREUVE identity et board-T1 : CONFORME"
if grep -qE ' (up|run|restart|stop|rm|kill|build|set) ' "$B/appels"; then bad "preuve : commande qui modifie la pile"; else ok "preuve : lecture seule"; fi
for i in 1 2 3 4 5; do
  preuve_neuve
  essai_complet | sed "${i}d" > "$B/web"
  preuve
  expect "preuve : geste $i absent = incomplet" "$R" 2
done
preuve_neuve
essai_complet | sed 's#Mozilla/5.0#curl/8.0#' > "$B/web"
preuve
expect "preuve : les requêtes curl ne comptent pas" "$R" 2
preuve_neuve
ligne GET /api/me 502 >> "$B/web"
preuve
expect "preuve : une 5xx = rouge" "$R" 1
for s in identity board; do
  preuve_neuve
  echo "2026 ERROR x" >> "$B/$s"
  preuve
  expect "preuve : ERROR dans $s = rouge" "$R" 1
  preuve_neuve
  rm "${B:?}/${s:?}"
  preuve
  expect "preuve : journal de $s illisible = rouge" "$R" 1
done
preuve_neuve
sed 's/^BOARD_T1_UPSTREAM=.*/BOARD_T1_UPSTREAM=api:80/' "$B/amonts" > "$B/a" && cat "$B/a" > "$B/amonts"
preuve
expect "preuve : board-T1 non routée = rouge" "$R" 1
# Avant la gateway : « legacy », clé absente (preuve_neuve) ou vide = vert ; déjà basculée = rouge.
for v in legacy ''; do
  preuve_neuve
  echo "API_GATEWAY_UPSTREAM=$v" >> "$B/amonts"
  preuve
  expect "preuve : API_GATEWAY_UPSTREAM=« $v » = vert" "$R" 0
done
preuve_neuve
echo "API_GATEWAY_UPSTREAM=gateway:8080" >> "$B/amonts"
preuve
expect "preuve : gateway déjà routée = rouge" "$R" 1
dit "preuve : gateway déjà routée, amont nommé" "$G" "API_GATEWAY_UPSTREAM"
preuve_neuve
printf 'HTTP/1.1 401 \r\n\r\n' > "$B/entetes"
preuve
expect "preuve : réponses qui ne viennent pas des services Spring = rouge" "$R" 1
preuve_neuve
entetes_spring | grep -vE '^X-(Content-Type-Options|XSS-Protection|Frame-Options):' > "$B/entetes"
preuve
expect "preuve : refus de Symfony (mêmes Cache-Control et WWW-Authenticate) = rouge" "$R" 1
for h in X-Content-Type-Options X-XSS-Protection X-Frame-Options; do
  preuve_neuve
  entetes_spring | grep -v "^$h:" > "$B/entetes"
  preuve
  expect "preuve : sans $h = rouge" "$R" 1
done
preuve_neuve
entetes_spring | sed 's#^HTTP/1.1 401 #HTTP/1.1 200 #' > "$B/entetes"
preuve
expect "preuve : réponse anonyme acceptée (200) = rouge" "$R" 1

# ---------------------------------------------------------------- blocs à coller de commandes-gateway.md
PAGE="$OPS/../commandes-gateway.md"
C="$T/colle"
mkdir -p "$C/blocs" "$C/shims" "$C/home" "$C/Sites/TrelloScoplan" "$C/Sites/wt-dc-go"
if [ -f "$PAGE" ]; then
  awk -v d="$C/blocs" '/^```bash$/ { n++; f = sprintf("%s/bloc-%03d", d, n); dans = 1; next } /^```/ { dans = 0 } dans { print > f }' "$PAGE"
fi
if ! command -v zsh > /dev/null; then bad "zsh absent : collage non vérifié"
elif [ ! -f "$C/blocs/bloc-001" ]; then bad "commandes-gateway.md : aucun bloc bash"
else
  faux=0
  for b in "$C/blocs"/bloc-*; do
    l=$(cat "$b")
    [ "$(wc -l < "$b" | tr -d ' ')" = 1 ] || faux=1
    case "$l" in *'#'* | *'<'* | *'>'*) faux=1 ;; esac
    for q in "'" '"'; do
      s=${l//[!$q]/}
      [ $((${#s} % 2)) = 0 ] || faux=1
    done
    for s in $(grep -oE 'docs/ops/scripts/[A-Za-z0-9_-]+\.sh' "$b"); do [ -f "$OPS/${s##*/}" ] || faux=1; done
  done
  expect "commandes-gateway : une ligne par bloc, collable, scripts présents" "$faux" 0
  for c in docker git bash; do
    printf '#!/bin/sh\nprintf "%%s\\n" "%s $*" >> "%s"\n[ "%s $3 $4" != "git rev-parse HEAD" ] || echo 16946a84b529a5e5fc88320e845e84dbbf310c60\n' \
      "$c" "$C/appels" "$c" > "$C/shims/$c"
    chmod +x "$C/shims/$c"
  done
  : > "$C/appels"
  cat "$C/blocs"/bloc-* | sed "s|/Users/macos/Sites|$C/Sites|g" > "$C/tout"
  G=$(cd "$C/home" && env -i HOME="$C/home" ZDOTDIR="$C/home" PATH="$C/shims:/usr/bin:/bin" TERM=dumb zsh -f -i < "$C/tout" 2>&1)
  faux=""
  for e in 'command not found' 'parse error' 'no matches found' 'no such file' 'unmatched' 'bad pattern'; do
    case "$G" in *"$e"*) faux="$faux $e" ;; esac
  done
  expect "commandes-gateway : collage dans zsh" "${faux:-aucune erreur}" "aucune erreur"
  A=$(cat "$C/appels")
  for x in "docker compose --profile gateway build gateway" "docker image inspect taskora-gateway" \
    "docs/ops/scripts/go-gateway.sh" "docs/ops/scripts/check-gateway.sh essai" "docs/ops/scripts/retour-gateway.sh" \
    "docs/ops/scripts/check-preuve-t1.sh" "taskora-upstream set API_GATEWAY_UPSTREAM=legacy"; do
    dit "commandes-gateway : bloc « $x »" "$A" "$x"
  done
  P=$(cat "$PAGE")
  for x in "API_GATEWAY_UPSTREAM=gateway:8080" "REDEMARRAGE_VOULU" "CONFORME notification-T3 T0=" "CONFORME import-T1 T0=" 10379169792; do
    dit "commandes-gateway : « $x »" "$P" "$x"
  done
fi

rm -rf "${T:?}"
[ "$ko" = 0 ] && echo "gardes-gateway : tout vert" || echo "gardes-gateway : ROUGE"
exit "$ko"
