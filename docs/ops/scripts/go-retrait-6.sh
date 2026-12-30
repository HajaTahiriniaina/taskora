#!/bin/bash
# Retrait de Symfony, GESTE 6 : identity puis board sans variables Symfony (docs/specs/phase-8-retrait-symfony.md
# §5, lot R6). Page utilisateur : docs/ops/commandes-retrait-geste-6.md. A lancer par l'utilisateur, hors du
# checkout de production, APRES les gestes 1 à 5 (go-retrait.sh) :
#   bash go-retrait-6.sh preparer <commit>   images d'identity et de board construites à part, rien n'est changé
#   bash go-retrait-6.sh sauvegarde          bases (restauration prouvée), images et compose d'avant
#   bash go-retrait-6.sh identity            checkout avancé, identity seul recréé
#   bash go-retrait-6.sh board               board seul recréé
#   bash go-retrait-6.sh retour <board|identity>    revient du DERNIER service recréé : image ET compose d'avant
# DRY=1 : portes seulement, rien n'est construit ni modifié.
# Mêmes garanties que go-retrait.sh, dont les fonctions sont reprises telles quelles (reprendre) : un point rouge,
# un Ctrl-C ou la fermeture du terminal revient à l'état d'avant ; après un arrêt brutal, relancer annule d'abord
# le service coupé. Aucune donnée modifiée, aucun autre conteneur recréé. Le .env n'est ni lu ni affiché par ce
# script (docker compose seul l'emploie) ; aucune valeur d'adresse ni de secret n'est affichée.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
export D="${D_RETRAIT:-$HOME/taskora-backups/retrait-symfony}"
USAGE="usage : go-retrait-6.sh preparer <commit> | sauvegarde | identity | board | retour <board|identity>"
REPRIS="" # service coupé par un lancement précédent, que celui-ci vient de remettre en état
stop() {
  if [ -n "$REPRIS" ]; then echo "ARRET : $* (cette commande a remis $REPRIS dans son état d'avant, et rien changé d'autre ; $REPRIS n'est PAS refait)"
  else echo "ARRET : $* (la production n'a pas été touchée par cette commande)"; fi
  exit 1
}
GESTE="${1:-}"
CIBLE="${2:-}"
case "$GESTE:$#" in
  preparer:2 | sauvegarde:1 | identity:1 | board:1) ;;
  retour:2) case "$CIBLE" in identity | board) ;; *) echo "$USAGE"; exit 1 ;; esac ;;
  *) echo "$USAGE"; exit 1 ;;
esac
# shellcheck source=session.sh
. "$OPS/session.sh" || stop "session.sh"
# shellcheck source=commun-retrait.sh
. "$OPS/commun-retrait.sh" || stop "commun-retrait.sh"
# shellcheck source=recette.sh
. "$OPS/recette.sh" || stop "recette.sh"
case "$OPS/" in "$CHECKOUT"/*) stop "lancer ce script hors du checkout de production (il le change)" ;; esac
for o in git jq curl perl awk tar; do command -v "$o" > /dev/null || stop "outil absent : $o"; done
chmod 700 "$D" || stop "dossier de travail"
SRC=$(git -C "$OPS" rev-parse --show-toplevel) || stop "dossier des scripts hors d'un dépôt git"
ETAT5="$D/retrait-etat.txt" # écrit par go-retrait.sh, lu seulement
ETAT="$D/retrait-6-etat.txt"
# Lus par les fonctions reprises de go-retrait.sh.
# shellcheck disable=SC2034
{
  PROFILS=(--profile identity --profile board --profile attachment --profile notification --profile import --profile gateway)
  ATTENTE=120
  OBSERVATION=60
  BORNE=30
  BORNE_UP=300
  BORNE_LOGS=60
}
PANNE=""
# Répétition seulement (pile jetable) : délais raccourcis et pannes provoquées.
if [ "$PROJET" != taskora ]; then
  ATTENTE="${RETRAIT_ATTENTE_S:-120}"
  OBSERVATION="${RETRAIT_OBSERVATION_S:-60}"
  PANNE="${RETRAIT_PANNE:-}"
  # shellcheck disable=SC2034
  if [ -n "${RETRAIT_BORNE_S:-}" ]; then BORNE=$RETRAIT_BORNE_S BORNE_UP=$RETRAIT_BORNE_S BORNE_LOGS=$RETRAIT_BORNE_S; fi
fi
ANCIENNES="SYMFONY_INTERNAL_URL INTERNAL_API_SECRET INTERNAL_SECRET_BOARD_TO_SYMFONY"
DURABLES="database converter web identity board attachment notification import gateway"
VOISINS="database converter web attachment notification import gateway"

# reprendre NOM... : fonctions de go-retrait.sh, sans exécuter ni modifier ce script. Une fonction tient sur une
# ligne finie par « ; } », ou va jusqu'à la première ligne « } » ou « ) » seule.
reprendre() {
  local n t
  for n; do
    t=$(awk -v n="$n() " 'index($0, n) == 1 { dans = 1; if ($0 ~ /; }$/) { print; fini = 1; exit } }
      dans { print } dans && /^[})]$/ { fini = 1; exit } END { exit !fini }' "$OPS/go-retrait.sh") || return 1
    eval "$t" || return 1
    [ "$(type -t "$n")" = function ] || return 1
  done
}
reprendre borne etat_lit etat_pose maintenant id_de image_id sante_de fichiers_de dcp code attendre_sain autres \
  amonts_lus sans_symfony adresse_ok adresses_internes etat_lu precontrole communs sauver_journal seul_touche \
  contexte_compose checkout_vers sondes_arret phase fait consigne || stop "fonctions de go-retrait.sh illisibles"

# Le compte rendu nomme le commit répété : même code déployé, mêmes scripts.
repetition() {
  local f c couvre="" reussie=0
  for f in "$OPS"/../../reviews/*repetition-geste-6*.md; do
    [ -f "$f" ] && grep -qx 'REPETITION_GESTE_6=REUSSIE' "$f" || continue
    reussie=1
    for c in $(sed -n 's/^REPETITION_GESTE_6_COMMIT=\([0-9a-f]\{40\}\)$/\1/p' "$f"); do
      if git -C "$SRC" diff --quiet "$c" "$COMMIT" -- services frontend docker 'docker-compose*.yml' .env.example 2> /dev/null &&
        git -C "$OPS" diff --quiet "$c" -- go-retrait-6.sh go-retrait.sh commun-retrait.sh session.sh precontrole.sh recette.sh 2> /dev/null; then couvre=$c; fi
    done
  done
  [ -n "$couvre" ] || {
    [ "$reussie" = 0 ] || stop "la répétition réussie ne porte pas sur ce code ou ces scripts : la rejouer"
    stop "aucun compte rendu de répétition du geste 6"
  }
  echo "répétition : réussie sur $couvre, même code déployé et mêmes scripts"
}
# Geste 5 fait (état écrit par go-retrait.sh) et confirmé (plus de conteneur api).
geste5() {
  local a
  [ "$(ETAT=$ETAT5; etat_lit supprime_api)" = fait ] || { echo "geste 5 (supprime-api) non fait, ou annulé"; return 1; }
  a=$(api_la) || { echo "liste des conteneurs illisible"; return 1; }
  [ -z "$a" ] || { echo "le conteneur d'api existe encore"; return 1; }
  echo "geste 5 : fait, aucun conteneur api"
}
# Fichiers compose d'un commit, copiés à part : ceux du checkout viennent de git, une surcouche hors du dépôt (ou
# non suivie) est employée où elle est. Pose LISTE.
composes() { # composes NOM COMMIT
  local d="$D/compose-6-$1" f r c i=0 noms
  LISTE=""
  mkdir -p "$d" && chmod 700 "$d" || return 1
  IFS=: read -r -a noms <<< "$COMPOSE_FILE"
  for f in ${noms[@]+"${noms[@]}"}; do
    i=$((i + 1))
    r=${f#"$CHECKOUT"/}
    c=$f
    if [ "$r" != "$f" ] && git -C "$CHECKOUT" cat-file -e "$2:$r" 2> /dev/null; then
      c="$d/$i-${r##*/}"
      (umask 077 && git -C "$CHECKOUT" show "$2:$r" > "$d/.copie") && [ -s "$d/.copie" ] && mv "$d/.copie" "$c" || { echo "fichier compose illisible : $r"; return 1; }
    fi
    [ -s "$c" ] || { echo "fichier compose absent : $c"; return 1; }
    LISTE="$LISTE${LISTE:+:}$c"
  done
  [ -n "$LISTE" ]
}
avec() ( # avec LISTE ARGS... : docker compose sur ces fichiers, le reste (.env, chemins relatifs) lu dans le checkout
  COMPOSE_FILE=$1
  export COMPOSE_FILE
  shift
  dcp --project-directory "$CHECKOUT" "$@"
)
recrees() { # recrees LISTE SERVICE... : services que « up -d » recréerait. Code 1 si la simulation échoue.
  local l=$1 r
  shift
  r=$(avec "$l" --dry-run up -d --no-deps --no-build "$@" 2>&1) || return 1
  { grep -E 'Recreate|Create' <<< "$r" || true; } | { grep -oE "$PROJET-[a-z-]+-[0-9]+" || true; } | sort -u | sed "s/^$PROJET-//; s/-[0-9]*\$//" | tr '\n' ' '
}
# Variables dont la valeur changerait dans SERVICE (NOMS seulement, jamais les valeurs), hors variables retirées.
# Les valeurs ne passent que par des tubes, jamais en argument.
changees() { # changees LISTE SERVICE
  jq -rn --arg s "$2" --arg a "$ANCIENNES" --slurpfile c <(avec "$1" config --format json 2> /dev/null) \
    --slurpfile e <(borne "$BORNE" docker inspect "$(cont "$2")" --format '{{json .Config.Env}}' 2> /dev/null) '
    if ($c | length) != 1 or ($e | length) != 1 or ($c[0].services[$s].environment | type) != "object" then error("illisible") else . end
    | ($e[0] | map(index("=") as $i | {key: .[:$i], value: .[$i + 1:]}) | from_entries) as $ici
    | $c[0].services[$s].environment | to_entries[] | select(.key as $k | $a | split(" ") | index($k) | not)
    | select((.value // "" | tostring | gsub("\\$\\$"; "$")) != ($ici[.key] // "")) | .key' 2> /dev/null
}
vides() { # vides LISTE SERVICE VARIABLE... : variables absentes ou vides dans la configuration compose
  local l=$1 s=$2
  shift 2
  avec "$l" config --format json 2> /dev/null |
    jq -r --arg s "$s" --arg v "$*" '.services[$s].environment as $e | if ($e | type) != "object" then error("illisible") else . end
      | $v | split(" ")[] | select((($e[.] // "") | tostring | test("^\\s*$")))' 2> /dev/null
}
# shellcheck disable=SC2034 # lues par indirection
OBLIG_identity="INVITATION_CLAIM_URL INVITATION_CLAIM_SECRET"
# shellcheck disable=SC2034 # lue par indirection
OBLIG_board="INTERNAL_SECRET_IDENTITY_TO_BOARD NOTIFICATION_INTERNAL_URL INTERNAL_SECRET_BOARD_TO_NOTIFICATION STORAGE_INTERNAL_URL INTERNAL_SECRET_BOARD_TO_ATTACHMENT"
# Dans le conteneur : aucune variable vide (ou, avec « absentes », aucune présente). Noms seulement.
dans_conteneur() { # dans_conteneur presentes|absentes SERVICE VARIABLE...
  local m=$1 s=$2 r
  shift 2
  r=$(borne "$BORNE" docker exec "$(cont "$s")" sh -c 'm=$1; shift; for v; do eval "x=\${$v:-}; y=\${$v+la}"
    if [ "$m" = presentes ]; then [ -n "$x" ] || echo "$v"; else [ -z "$y" ] || echo "$v"; fi; done; echo fin' sh "$m" "$@" 2> /dev/null) || r=""
  [ "$r" = fin ] || { echo "$s : variables non $m : $(sed '/^fin$/d' <<< "${r:-conteneur illisible}" | tr '\n' ' ')"; return 1; }
}
# Appel interne avec un corps vide : 400 = adresse et secret acceptés, rien n'est écrit ; 401 = secret refusé.
appel_interne() { # appel_interne SERVICE CHEMIN VARIABLE_ADRESSE VARIABLE_SECRET
  local r
  r=$(borne "$BORNE" docker exec "$(cont "$1")" bash -c 'u=${!2} s=${!3} h=${u#http://}; h=${h%%/*}; p=${h##*:}; [ "$p" != "$h" ] || p=80
    exec 3<> "/dev/tcp/${h%%:*}/$p" || exit 1
    printf "POST %s HTTP/1.1\r\nHost: %s\r\nX-Internal-Secret: %s\r\nContent-Type: application/json\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}" "$1" "$h" "$s" >&3
    IFS=" " read -r -t 10 _ c _ <&3 && echo "$c"' bash "$2" "$3" "$4" 2> /dev/null) || r=""
  [ "$r" = 400 ] || { echo "$1 vers $2 : réponse ${r:-absente}, 400 attendu (401 = secret refusé)"; return 1; }
  echo "$1 vers $2 : adresse et secret acceptés"
}
claim_ok() { appel_interne identity /internal/invitations/claim INVITATION_CLAIM_URL INVITATION_CLAIM_SECRET; }
sorties_board() {
  appel_interne board /internal/notifications NOTIFICATION_INTERNAL_URL INTERNAL_SECRET_BOARD_TO_NOTIFICATION &&
    appel_interne board /internal/storage/inspect STORAGE_INTERNAL_URL INTERNAL_SECRET_BOARD_TO_ATTACHMENT
}
# PENDING peut être un envoi en cours : attendu. FAILED : rouge aussitôt. HELD (événements sans courtier) est normal.
outbox_vide() {
  local fin=$((SECONDS + ATTENTE)) r p f
  while :; do
    r=$(borne "$BORNE" docker compose exec -T database sh -c 'exec mariadb -uroot -p"$MARIADB_ROOT_PASSWORD" -N -e "$0"' 'select sum(status="PENDING"),sum(status="FAILED"),count(*) from (select status from board.outbox_message union all select status from identity.outbox_message union all select "FIN") t' 2> /dev/null) || r=""
    read -r p f _ <<< "$r"
    [[ "$p" =~ ^[0-9]+$ && "$f" =~ ^[0-9]+$ ]] || { echo "outbox illisible"; return 1; }
    [ "$f" = 0 ] || { echo "outbox : $f message(s) FAILED"; return 1; }
    [ "$p" != 0 ] || { echo "outbox : aucun message PENDING ni FAILED"; return 0; }
    [ "$SECONDS" -lt "$fin" ] || { echo "outbox : $p message(s) PENDING après $ATTENTE s"; return 1; }
    sleep 2
  done
}
avec_jeton() { api -m 5 -o /dev/null -w '%{http_code}' "$BASE$1" 2> /dev/null; } # code HTTP avec le jeton d'avant
sert() { # sert CHEMIN : cinq réponses 200 de suite, par l'adresse publique
  local fin=$((SECONDS + ATTENTE)) bon=0
  while [ "$bon" -lt 5 ]; do
    [ "$SECONDS" -lt "$fin" ] || { echo "$1 ne répond pas 200 après $ATTENTE s"; return 1; }
    if [ "$(avec_jeton "$1")" = 200 ]; then bon=$((bon + 1)); else bon=0; fi
    sleep 0.3
  done
}
sert_401() { # sans jeton (retour) : cinq 401 de suite
  local fin=$((SECONDS + ATTENTE)) bon=0
  while [ "$bon" -lt 5 ]; do
    [ "$SECONDS" -lt "$fin" ] || { echo "$1 ne répond pas 401 après $ATTENTE s"; return 1; }
    if [ "$(code "$1")" = 401 ]; then bon=$((bon + 1)); else bon=0; fi
    sleep 0.3
  done
}
# Relevé juste avant la recréation, avec l'image et le compose d'AVANT : ceux du geste 6 ne la démarreraient pas.
relever_board() {
  local v
  rm -f "$D/verify-r6/baseline.json"
  # Conteneur en uid 10001 ; dossier dédié seulement (comme verify_baseline de session.sh).
  mkdir -p "$D/verify-r6" && chmod 777 "$D/verify-r6" || return 1
  (umask 077 && avec "$AVANT" run --rm --no-deps -T -v "$D/verify-r6:/verify" board --board.verify=baseline \
    --board.verify.baseline-file=/verify/baseline.json > "$D/verify-r6-baseline.log" 2>&1) && [ -s "$D/verify-r6/baseline.json" ] ||
    { echo "verify=baseline de board : échec (journal : $D/verify-r6-baseline.log)"; return 1; }
  echo "verify=baseline de board : relevé"
}
verifier_board() { # verify=check de board contre ce relevé ; nombres seulement
  local v r=0
  v=$(avec "$COMPOSE_FILE" run --rm --no-deps -T -v "$D/verify-r6:/verify" board --board.verify=check \
    --board.verify.baseline-file=/verify/baseline.json 2>&1) || r=$?
  grep -E '^(V[0-9A-Za-z_.]*|verify\.[a-z]+)=' <<< "$v" | tr '\n' ' '
  [ "$r" = 0 ] && grep -qE '^verify\.|^V[0-9]' <<< "$v" || { echo "verify=check de board : échec (code $r)"; return 1; }
  echo "verify=check de board : vert"
}
sonder() { # sonder SERVICE CHEMIN : une requête avec jeton toutes les 0,1 s environ
  (umask 077; : > "$D/sonde-6-$1.log")
  (while kill -0 $$ 2> /dev/null; do
    c=$(api -m 1 -o /dev/null -w '%{http_code}' "$BASE$2")
    perl -MTime::HiRes=time -e 'printf "%.3f %s\n", time, $ARGV[0]' "$c"
    sleep 0.1
  done > "$D/sonde-6-$1.log") &
  SONDES_M="$!"
}
coupure() { # coupure SERVICE ; seul le tout dernier échantillon peut être sans 200 (délai dépassé une fois)
  awk -v s="$1" 'NF == 2 { if ($2 != "200") { if (!debut) debut = $1; if (fin) vu = fin; fin = 0; n++; q++ } else { if (debut && !fin) fin = $1; t++; q = 0 } }
    END { if (!fin && q == 1) fin = vu;  if (!t || (debut && !fin)) exit 1; printf "coupure mesurée de %s : %.1f s (%d requêtes sans 200)\n", s, (debut ? fin - debut : 0), n }' "$D/sonde-6-$1.log"
}
# Avant tout changement : le retour a ses copies compose, son image, et le .env porte encore les anciennes lignes.
retour_possible() { # retour_possible SERVICE
  local v l i
  l=$(etat_lit compose_avant)
  i=$(etat_lit "img_$1_avant")
  [ -n "$l" ] && [ -n "$i" ] || { echo "relevé de la sauvegarde absent"; return 1; }
  [ "$(image_id "$PROJET-$1:avant-geste-6")" = "$i" ] || { echo "image d'avant de $1 non gardée"; return 1; }
  case "$1" in identity) v=INTERNAL_API_SECRET ;; *) v=INTERNAL_SECRET_BOARD_TO_SYMFONY ;; esac
  v=$(vides "$l" "$1" "$v") || { echo "compose d'avant illisible"; return 1; }
  [ -z "$v" ] || { echo "$v n'est plus dans le .env : l'ancienne image de $1 ne démarrerait pas. Remettre cette ligne"; return 1; }
  echo "retour de $1 : possible (image et compose d'avant gardés)"
}

# ---------------------------------------------------------------- journal sur disque (comme go-retrait.sh)
JOURNAL="$D/retrait-6-$(date -u +%Y%m%d-%H%M%S)-$$.log"
TUBE="$D/.tube-$$"
(umask 077; : > "$JOURNAL") && mkfifo -m 600 "$TUBE" || stop "journal"
(
  trap '' INT TERM HUP QUIT PIPE
  exec tee -a "$JOURNAL" < "$TUBE"
) &
TEE=$!
exec 3>&1 4>&2 > "$TUBE" 2>&1
exec 5>&1
rm -f "$TUBE"
CHANGE=""
# shellcheck disable=SC2034 # lue par sondes_arret (go-retrait.sh)
SONDES_M=""
VERROU=""

# ---------------------------------------------------------------- retours (rejouables, confirmés par lecture)
revenir() { # revenir SERVICE : image et compose d'avant
  local s=$1 ko=0 avant liste
  trap '' INT TERM HUP PIPE
  echo "== RETOUR de $s"
  avant=$(etat_lit "img_${s}_avant")
  liste=$(etat_lit compose_avant)
  if contexte_compose && [ -n "$avant" ] && [ -n "$liste" ]; then
    # Le checkout ne revient qu'avec identity, premier avancé et dernier revenu.
    [ "$s" != identity ] || checkout_vers "$(etat_lit head_avant)" || ko=1
    sauver_journal "$s" retour || echo "journal de $s NON sauvegardé : le retour continue"
    borne "$BORNE" docker tag "$avant" "$PROJET-$s:latest" || ko=1
    avec "$liste" up -d --no-deps --no-build --force-recreate "$s" || ko=1
    attendre_sain "$s" || ko=1
    [ "$(id_de "$s")" = "$avant" ] || { echo "$s n'a pas l'image d'avant"; ko=1; }
    if [ "$s" = identity ]; then sert_401 /api/me || ko=1; else sert_401 /api/boards || ko=1; fi
    claim_ok || ko=1
    [ "$s" = identity ] || sorties_board || ko=1
  else ko=1; fi
  if [ "$ko" != 0 ]; then
    echo "RETOUR NON CONFIRME ($s) : transmettre cette sortie avant toute autre commande. Si on vous le demande, relancer : bash $OPS/go-retrait-6.sh retour $s"
    return 1
  fi
  etat_pose "$s" retour
  echo "RETOUR CONFIRME ($s) : image et compose d'avant."
  if [ "$s" = board ]; then
    echo "INTERDIT MAINTENANT : docker compose up. Il recréerait l'ancien board avec les réglages du geste 6, et les tableaux ne démarreraient plus."
    echo "identity garde la nouvelle version. Suite : « board » (rejouer) ou « retour identity » (tout revenir) ; seule cette dernière lève l'interdiction."
  fi
}
sortie() {
  local rc=$?
  trap - EXIT
  trap '' INT TERM HUP PIPE
  sondes_arret
  if [ -n "$CHANGE" ]; then
    revenir "$CHANGE"
    [ "$rc" != 0 ] || rc=1
  fi
  [ -z "$VERROU" ] || { rm -f "$VERROU/pid"; rmdir "$VERROU" 2> /dev/null; }
  exec 1>&3 2>&4 3>&- 4>&- 5>&-
  wait "$TEE" 2> /dev/null
  exit "$rc"
}
trap sortie EXIT
trap 'trap "" INT TERM HUP; exit 130' INT TERM HUP
trap '' PIPE
echo "journal : $JOURNAL"
# Le même verrou que go-retrait.sh : jamais les deux ensemble.
if ! mkdir "$D/verrou" 2> /dev/null; then
  p=$(cat "$D/verrou/pid" 2> /dev/null)
  [ -n "$p" ] && kill -0 "$p" 2> /dev/null && stop "un autre lancement est en cours (processus $p)"
fi
VERROU="$D/verrou"
echo "$$" > "$VERROU/pid" || stop "verrou"

for g in board identity; do
  [ "$(phase "$g")" = change ] || continue
  echo "reprise : la recréation de $g a été coupée"
  [ "${DRY:-0}" != 1 ] || stop "état inachevé : relancer sans DRY (retour d'abord)"
  # En sous-shell : « revenir » ignore les signaux, ce qui ne doit pas durer pour la suite.
  (revenir "$g") || { echo "ARRET : retour de $g, coupé, non confirmé"; exit 1; }
  REPRIS=$g
  [ "$GESTE $CIBLE" != "retour $g" ] || exit 0
done

if [ "$GESTE" = retour ]; then
  fait "$CIBLE" || [ "$(phase "$CIBLE")" = retour ] || stop "$CIBLE n'a pas été recréé par ce script : rien à revenir"
  [ "$CIBLE" = board ] || ! fait board || stop "revenir d'abord de board (dans l'ordre inverse)"
  contexte_compose || stop "relevé des fichiers compose absent"
  retour_possible "$CIBLE" || stop "retour impossible en l'état"
  [ "${DRY:-0}" != 1 ] || { echo "DRY : retour de $CIBLE possible, rien n'est changé"; exit 0; }
  # Coupé à son tour, ce retour sera repris au prochain lancement.
  etat_pose "$CIBLE" change || stop "état impossible à écrire"
  revenir "$CIBLE" || exit 1
  exit 0
fi

# ---------------------------------------------------------------- portes communes
geste5 || stop "les gestes 1 à 5 d'abord (go-retrait.sh)"
if [ "$GESTE" = preparer ]; then
  COMMIT=$(git -C "$SRC" rev-parse --verify -q "$CIBLE^{commit}") || stop "commit « $CIBLE » inconnu : git -C $SRC fetch origin"
  COURT=${COMMIT:0:12}
  git -C "$SRC" fetch -q origin main || stop "git fetch origin main en échec"
  git -C "$SRC" merge-base --is-ancestor "$COMMIT" origin/main || stop "le commit $COURT n'est pas dans origin/main"
  git -C "$CHECKOUT" cat-file -e "$COMMIT^{commit}" 2> /dev/null || stop "commit absent de $CHECKOUT : git -C $CHECKOUT fetch origin"
  TETE=$(git -C "$CHECKOUT" rev-parse HEAD) || stop "git illisible dans $CHECKOUT"
  for g in identity board; do ! fait "$g" || stop "$g déjà recréé : préparer ne se relance qu'avant"; done
  c5=$(ETAT=$ETAT5; etat_lit commit)
  [ -n "$c5" ] && git -C "$CHECKOUT" merge-base --is-ancestor "$c5" "$TETE" || stop "le checkout de production ne porte pas les gestes 1 à 5"
  [ "$TETE" != "$COMMIT" ] && git -C "$SRC" merge-base --is-ancestor "$TETE" "$COMMIT" || stop "le commit $COURT ne suit pas le checkout de production ($TETE)"
  repetition
  COMPOSE_FILE=$(fichiers_de web) || stop "fichiers compose de web illisibles"
  export COMPOSE_FILE
else
  COMMIT=$(etat_lit commit)
  [ -n "$COMMIT" ] || stop "rien de préparé : go-retrait-6.sh preparer <commit>"
  COURT=${COMMIT:0:12}
  if fait "$GESTE"; then echo "DEJA FAIT : $GESTE"; exit 0; fi
  TETE=$(etat_lit head_avant)
  case "$GESTE" in
    identity) [ "$(etat_lit sauvegarde)" = fait ] || stop "sauvegarde non faite" ;;
    board) fait identity || stop "identity non fait" ;;
    sauvegarde) ! fait identity || stop "identity déjà recréé : la sauvegarde se fait avant" ;;
  esac
  h=$(git -C "$CHECKOUT" rev-parse HEAD) || stop "git illisible dans $CHECKOUT"
  if fait identity; then [ "$h" = "$COMMIT" ] || stop "le checkout de production n'est plus au commit du geste 6 ($h)"
  else [ "$h" = "$TETE" ] || stop "le checkout de production a bougé depuis « preparer » ($h)"; fi
  contexte_compose || stop "relevé des fichiers compose absent"
fi
s=$(git -C "$CHECKOUT" status --porcelain --untracked-files=no) || stop "git status en échec"
[ -z "$s" ] || stop "fichiers suivis modifiés dans $CHECKOUT ($(grep -c . <<< "$s") entrées)"
precontrole
dcp config -q 2> /dev/null || stop "configuration compose illisible"
A=$(amonts_lus) && [ -n "$A" ] || stop "amonts illisibles"
sans_symfony "$A" || stop "amonts non prêts"
for x in "/api/health 200" "/api/boards 401" "/ 200"; do
  [ "$(code "${x% *}")" = "${x#* }" ] || stop "${x% *} ne répond pas ${x#* }"
done
adresses_internes || stop "adresses internes à corriger"
composes avant "$TETE" || stop "compose d'avant"
AVANT=$LISTE
composes apres "$COMMIT" || stop "compose d'après"
APRES_C=$LISTE
v=$(avec "$APRES_C" config --format json 2> /dev/null | jq -r --arg a "$ANCIENNES" '[.services.identity, .services.board]
  | if any(.environment | type != "object") then error("illisible") else . end
  | [.[].environment | keys[]] | map(select(. as $k | $a | split(" ") | index($k))) | join(" ")' 2> /dev/null) || stop "configuration à venir illisible"
[ -z "$v" ] || stop "le commit $COURT transmet encore $v : ce n'est pas le lot R6"
# Valeurs présentes dans les conteneurs, et identiques dans la configuration à venir.
for s in identity board; do
  o="OBLIG_$s"
  # shellcheck disable=SC2086 # liste de noms
  dans_conteneur presentes "$s" ${!o} || stop "$s : variable à renseigner dans le .env"
  # shellcheck disable=SC2086 # liste de noms
  v=$(vides "$APRES_C" "$s" ${!o}) || stop "configuration à venir de $s illisible"
  [ -z "$v" ] || stop "$s : vide dans la configuration à venir : $(tr '\n' ' ' <<< "$v")"
  v=$(changees "$APRES_C" "$s") || stop "variables de $s illisibles"
  [ -z "$v" ] || stop "$s : le .env a changé depuis la création du conteneur : $(tr '\n' ' ' <<< "$v")"
done
echo "identity et board : adresses et secrets présents, inchangés dans la configuration à venir (non affichés)"
claim_ok || stop "claim d'invitation refusé avant tout changement"
sorties_board || stop "appels internes de board refusés avant tout changement"
# « up -d » ne toucherait que ce que ce lot recrée.
if ! fait identity; then
  # shellcheck disable=SC2086 # liste de services
  v=$(recrees "$AVANT" $DURABLES) || stop "simulation sur le compose en place en échec"
  [ -z "$v" ] || stop "la pile ne correspond plus au compose en place : ${v}serait recréé"
fi
# shellcheck disable=SC2086 # liste de services
v=$(recrees "$APRES_C" $VOISINS) || stop "simulation sur le compose à venir en échec"
[ -z "$v" ] || stop "le compose à venir recréerait aussi : $v"
echo "simulation : aucun autre service que identity et board n'est recréé"
outbox_vide || stop "outbox non vide"

if [ "$GESTE" = preparer ]; then
  etat_lu
  for x in frontend services/gateway services/attachment-service services/notification-service services/import-service; do
    git -C "$SRC" diff --quiet "$TETE" "$COMMIT" -- "$x" || echo "avis : $x change aussi dans $COURT ; ce geste ne le déploie pas"
  done
  [ "${DRY:-0}" != 1 ] || { echo "DRY : portes vertes, rien n'est construit"; exit 0; }
  sources="$D/src-$COURT"
  mkdir -p "$sources" && chmod 700 "$sources" || stop "dossier des sources"
  git -C "$SRC" archive "$COMMIT" services | tar -x -C "$sources" || stop "extraction du commit"
  for s in identity board; do
    echo "construction de $s"
    (umask 077; : > "$D/build-$s-$COURT.log")
    docker build --label "org.opencontainers.image.revision=$COMMIT" --build-arg "MAVEN_MIRROR_URL=${MAVEN_MIRROR_URL:-}" \
      -f "$sources/services/$s-service/Dockerfile" -t "$PROJET-$s:geste-6-$COURT" "$sources/services" > "$D/build-$s-$COURT.log" 2>&1 ||
      { tail -20 "$D/build-$s-$COURT.log"; stop "construction de $s en échec (journal : $D/build-$s-$COURT.log)"; }
  done
  [ ! -f "$ETAT" ] || mv "$ETAT" "$D/retrait-6-etat-$(date -u +%Y%m%d-%H%M%S)-$$.txt" || stop "état précédent impossible à archiver"
  etat_pose commit "$COMMIT" && etat_pose head_avant "$TETE" && etat_pose compose "$COMPOSE_FILE" || stop "état impossible à écrire"
  echo "PREPARE : images de $COURT prêtes. Production inchangée. Commande suivante : sauvegarde."
  exit 0
fi

rouge() { echo "ROUGE : $*"; exit 1; }
panne() {
  case "$PANNE" in
    "$1") echo "PANNE SIMULEE : $1"; exit 1 ;;
    "$1:coupure") echo "PANNE SIMULEE : $1:coupure"; kill -9 $$ ;;
    "$1:attente") echo "PANNE SIMULEE : $1:attente"; : > "$D/marque"; sleep 30 ;;
  esac
}

if [ "$GESTE" = sauvegarde ]; then
  for s in identity board database; do [ -n "$(id_de "$s")" ] || stop "image de $s illisible"; done
  [ "${DRY:-0}" != 1 ] || { echo "DRY : portes vertes, rien n'est sauvegardé"; exit 0; }
  sauvegarde_prouvee geste-6 || stop "sauvegarde non prouvée restaurable"
  for s in identity board; do
    id=$(id_de "$s") && [ -n "$id" ] || stop "image de $s illisible"
    borne "$BORNE" docker tag "$id" "$PROJET-$s:avant-geste-6" && [ "$(image_id "$PROJET-$s:avant-geste-6")" = "$id" ] || stop "étiquette avant-geste-6 de $s"
    etat_pose "img_${s}_avant" "$id" || stop "état impossible à écrire"
  done
  etat_pose compose_avant "$AVANT" && etat_pose sauvegarde fait || stop "état impossible à écrire"
  echo "SAUVEGARDE FAITE : bases (restauration prouvée) dans $D (0600), images et compose d'avant gardés. Rien n'a changé."
  consigne
  exit 0
fi

# ---------------------------------------------------------------- identity, puis board
S=$GESTE
case "$S" in identity) CHEMIN=/api/me ;; *) CHEMIN=/api/boards ;; esac
APRES=$(image_id "$PROJET-$S:geste-6-$COURT") && [ -n "$APRES" ] || stop "image de $S non préparée"
retour_possible "$S" || stop "retour impossible : $S n'est pas touché"
# Le conteneur en marche est bien celui que le retour remettrait.
[ "$(id_de "$S")" = "$(etat_lit "img_${S}_avant")" ] || stop "$S n'a plus l'image relevée à la sauvegarde : transmettre cette sortie"
v=$(recrees "$AVANT" "$S") || stop "simulation sur le compose d'avant en échec"
[ -z "$v" ] || stop "$S ne correspond plus au compose d'avant : transmettre cette sortie"
# Jeton d'AVANT le changement : il doit rester accepté.
jeton_recette || stop "jeton de recette indisponible (trousseau, RECETTE_EMAIL)"
for x in /api/me /api/boards; do [ "$(avec_jeton "$x")" = 200 ] || stop "$x refuse le jeton de recette"; done
[ "${DRY:-0}" != 1 ] || { echo "DRY : portes vertes, rien n'est changé"; exit 0; }
AUTRES=$(autres "$S") || stop "autres conteneurs illisibles"
sauver_journal "$S" avant || stop "journal de $S non sauvegardé"
[ "$S" = identity ] || relever_board || stop "état de référence de board non relevé"
sonder "$S" "$CHEMIN"
T0=$(maintenant)
etat_pose "$S" change || stop "état impossible à écrire"
CHANGE=$S
checkout_vers "$COMMIT" || rouge "changement de commit refusé"
borne "$BORNE" docker tag "$APRES" "$PROJET-$S:latest" || rouge "étiquette latest"
seul_touche "$S" || rouge "recréation refusée"
echo "recréation de $S (coupure d'une minute environ)"
dcp up -d --no-deps --no-build "$S" || rouge "recréation de $S"
panne "$S"
attendre_sain "$S" || rouge "$S non sain"
[ "$(id_de "$S")" = "$APRES" ] || rouge "$S n'a pas l'image préparée"
sert "$CHEMIN" || rouge "$S ne sert pas"
T1=$(maintenant)
# shellcheck disable=SC2086 # liste de noms
dans_conteneur absentes "$S" $ANCIENNES || rouge "une ancienne variable est encore transmise"
echo "$S : aucune variable Symfony dans le conteneur"
for x in /api/me /api/boards; do [ "$(avec_jeton "$x")" = 200 ] || rouge "$x refuse le jeton d'avant"; done
echo "jeton d'avant le geste : accepté"
[ "$S" != identity ] || (jeton_recette) || rouge "connexion refusée par le nouvel identity"
claim_ok || rouge "claim d'invitation"
sorties_board || rouge "appels internes de board"
[ "$S" != board ] || verifier_board || rouge "invariants de board"
sleep "$OBSERVATION"
outbox_vide || rouge "outbox"
communs "$T1" || rouge "contrôles communs"
for x in /api/me /api/boards; do [ "$(avec_jeton "$x")" = 200 ] || rouge "$x ne répond plus 200 après l'observation"; done
[ "$(autres "$S")" = "$AUTRES" ] || rouge "un autre conteneur a changé ou est illisible"
sondes_arret
coupure "$S" || rouge "coupure non mesurable"
if [ "$S" = board ]; then
  # shellcheck disable=SC2086 # liste de services
  v=$(recrees "$COMPOSE_FILE" $DURABLES) || rouge "simulation de « up -d » en échec"
  [ -z "$v" ] || rouge "un « up -d » recréerait : $v"
  echo "« up -d » (simulé) : aucune recréation"
fi
etat_pose "$S" fait || rouge "état impossible à écrire"
CHANGE=""
if [ "$S" = identity ]; then
  echo "IDENTITY FAIT (depuis $T0) : version $COURT. Commande suivante : board. Retour : go-retrait-6.sh retour identity"
  consigne
else
  echo "GESTE 6 FAIT (depuis $T0) : identity et board à $COURT, sans variable Symfony. Retour : go-retrait-6.sh retour board"
  echo "LIGNES DU .env DEVENUES INUTILES (ce script ne lit pas le .env ; certaines peuvent en être absentes) :"
  echo "  $ANCIENNES APP_SECRET API_BIND API_PORT"
  echo "Les laisser tant qu'un retour reste possible : sans elles, l'ancienne version ne démarre plus."
fi
