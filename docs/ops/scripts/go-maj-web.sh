#!/bin/bash
# Mise à jour de « web » SEUL en production : image construite à part depuis un commit de origin/main, puis
# recréation de web, contrôles à chaud, et le checkout de production avancé à ce commit. Aucun autre service,
# aucune route, aucune base. Page utilisateur : docs/ops/commandes-maj-web.md. A lancer par l'utilisateur,
# hors du checkout de production :
#   bash go-maj-web.sh <commit>      ;  DRY=1 : portes seulement (rien n'est construit ni modifié)
#   bash go-maj-web.sh retour        ;  remet l'image et le checkout d'avant la dernière mise à jour
# Un point rouge, un Ctrl-C ou la fermeture du terminal après le premier changement revient à l'état d'avant.
# Après un arrêt brutal, relancer la même commande : elle revient d'abord à l'état d'avant, puis reprend.
#
# Le checkout de production est AVANCE au commit : un « docker compose build » y reconstruit le front en
# service (et non l'ancien), et les portes qui comparent le code de l'image de web à celui du checkout
# (go-import-t2.sh) restent vraies. Seuls frontend/ et la documentation changent, ce qu'une porte vérifie.
# Ce script ne change jamais le format du fichier d'amonts (porte « frontend/docker ») : le passage aux quatre
# clés (D-AMONTS-FIXES) met à jour web ET la gateway, et ne passe pas par lui. Une gateway d'avant, redémarrée
# sur le nouveau fichier, resterait en 503.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
export D="${D_MAJ:-$HOME/taskora-backups/maj-web}"
D_IMPORT="${D_IMPORT:-$HOME/taskora-backups/bascule-import}"
USAGE="usage : go-maj-web.sh <commit> | retour"
stop() { echo "ARRET : $* (web n'a pas été touché)"; exit 1; }
[ "$#" = 1 ] && [ -n "$1" ] || { echo "$USAGE"; exit 1; }
CIBLE=$1
# shellcheck source=session.sh
. "$OPS/session.sh" || stop "session.sh"
case "$OPS/" in "$CHECKOUT"/*) stop "lancer ce script hors du checkout de production (il le change)" ;; esac
for o in git jq curl perl awk; do command -v "$o" > /dev/null || stop "outil absent : $o"; done
chmod 700 "$D" || stop "dossier de travail"
SRC=$(git -C "$OPS" rev-parse --show-toplevel) || stop "dossier des scripts hors d'un dépôt git"
ETAT="$D/maj-etat.txt"
WEB="$PROJET-web-1"
IMAGE="$PROJET-web"
ATTENTE=90
OBSERVATION=30
# Bornes des appels docker, en secondes : lecture et étiquette, recréation, journal.
BORNE=30
BORNE_UP=180
BORNE_LOGS=60
PANNE=""
# Répétition seulement (pile jetable) : délais raccourcis et pannes provoquées.
if [ "$PROJET" != taskora ]; then
  ATTENTE="${MAJ_ATTENTE_S:-90}"
  OBSERVATION="${MAJ_OBSERVATION_S:-30}"
  PANNE="${MAJ_PANNE:-}"
  if [ -n "${MAJ_BORNE_S:-}" ]; then BORNE=$MAJ_BORNE_S BORNE_UP=$MAJ_BORNE_S BORNE_LOGS=$MAJ_BORNE_S; fi
fi

# borne SECONDES COMMANDE... : comme « hors » (hors du groupe de processus du terminal, sans entrée), et tuée
# avec ses fils passé le délai (code 124). Le processus qui attend ignore les signaux : un Ctrl-C ne le tue pas,
# et le retour ne commence qu'après la fin de la commande. Pas de « timeout » GNU sur macOS. Le délai dépassé est dit sur le
# descripteur 5 (l'écran et le journal), même quand l'appelant tait les erreurs.
borne() {
  local r=0
  perl -e 'my $t = shift; my $p = fork(); defined $p or die "fork: $!\n";
    if (!$p) { setpgrp(0, 0); exec @ARGV or die "exec: $!\n" }
    setpgrp($p, $p);
    $SIG{$_} = "IGNORE" for qw(INT TERM HUP QUIT PIPE);
    $SIG{ALRM} = sub { kill "KILL", -$p; waitpid($p, 0); exit 124 };
    alarm $t; waitpid($p, 0); exit($? & 127 ? 128 + ($? & 127) : $? >> 8)' "$@" < /dev/null || r=$?
  [ "$r" != 124 ] || echo "délai dépassé ($1 s) : ${*:2}" >&5
  return "$r"
}
etat_lit() { sed -n "s/^$1=//p" "$ETAT" 2> /dev/null | tail -n 1; }
etat_pose() { (umask 077; printf '%s=%s\n' "$1" "$2" >> "$ETAT"); }
image_de_web() { borne "$BORNE" docker inspect "$WEB" --format '{{.Image}}' 2> /dev/null; }
revision_de() { borne "$BORNE" docker image inspect "$1" --format '{{index .Config.Labels "org.opencontainers.image.revision"}}' 2> /dev/null; }
# Fichiers compose qui ont créé le conteneur en service (jamais supposés d'après le shell ou le .env).
fichiers_de_web() {
  local f
  f=$(borne "$BORNE" docker inspect "$WEB" --format '{{index .Config.Labels "com.docker.compose.project.config_files"}}' 2> /dev/null) && [ -n "$f" ] || return 1
  echo "${f//,/:}"
}
# code CHEMIN [options curl...] : code HTTP, 000 sans réponse.
code() {
  local c=$1
  shift
  curl -s -m 5 -o /dev/null -w '%{http_code}' "$@" "$BASE$c"
}
# web en marche, sans redémarrage, santé et page à 200 cinq fois de suite, dans les $1 secondes.
WEB_DIT=""
web_sert() {
  local fin=$((SECONDS + $1)) bon=0 l=""
  while [ "$bon" -lt 5 ]; do
    [ "$SECONDS" -lt "$fin" ] || { echo "web ne sert pas après $1 s (état : ${l:-absent})"; return 1; }
    l=$(borne "$BORNE" docker inspect "$WEB" --format 'running={{.State.Running}} restarts={{.RestartCount}}' 2> /dev/null) || l=""
    WEB_DIT=$l
    if [ "$l" = "running=true restarts=0" ] && [ "$(code /api/health)" = 200 ] && [ "$(code /)" = 200 ]; then
      bon=$((bon + 1))
    else
      bon=0
      case "$l" in *restarts=0 | "") ;; *) echo "web redémarre en boucle ($l)"; return 1 ;; esac
    fi
    sleep 0.5
  done
}
# Marche, redémarrages et heure de démarrage : un redémarrage, même déjà revenu, en change la valeur.
vie_de_web() { borne "$BORNE" docker inspect "$WEB" --format '{{.State.Running}} {{.RestartCount}} {{.State.StartedAt}}' 2> /dev/null; }
# sauver_journal avant|retour : la recréation de web efface son journal. Code 1 s'il n'est pas sur le disque.
sauver_journal() {
  local f
  f="$D/web-$1-$(date -u +%Y%m%d-%H%M%S)-$$.log"
  (umask 077 && borne "$BORNE_LOGS" docker logs --timestamps "$WEB" > "$f" 2>&1) && [ -s "$f" ] || return 1
  echo "journal de web sauvegardé : $f"
}

# ---------------------------------------------------------------- journal sur disque
# tee ignore les signaux et le tube fermé : la sortie, retour compris, y reste si le terminal disparaît.
JOURNAL="$D/maj-$(date -u +%Y%m%d-%H%M%S)-$$.log"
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

CHANGE=0
SONDES_M=""
VERROU=""
sondes_arret() {
  # shellcheck disable=SC2086 # liste de numéros de processus
  [ -z "$SONDES_M" ] || kill $SONDES_M 2> /dev/null
  SONDES_M=""
}

# ---------------------------------------------------------------- retour
RETOUR_SCRIPT="bash $OPS/go-maj-web.sh retour"
retour_manuel() {
  echo "Retour à la main : $RETOUR_SCRIPT"
  # Le checkout avant l'image ; fichiers compose et projet nommés, pour ne rien devoir au shell.
  echo "à défaut : cd $CHECKOUT && git checkout --detach $(etat_lit head_avant) && docker tag $IMAGE:$(etat_lit etiquette) $IMAGE:latest && COMPOSE_FILE='$(etat_lit compose)' docker compose -p $PROJET up -d --no-deps --no-build web"
}
# Remet l'étiquette, le conteneur et le checkout d'avant, puis le confirme par lecture. Rejouable.
revenir() {
  trap '' INT TERM HUP PIPE
  local avant tete cible apres en_service avant_amonts="" ko=0 muet="" h
  avant=$(etat_lit img_avant)
  tete=$(etat_lit head_avant)
  cible=$(etat_lit commit)
  apres=$(etat_lit img_apres)
  COMPOSE_FILE=$(etat_lit compose)
  export COMPOSE_FILE
  echo "== RETOUR à l'image et au checkout d'avant"
  [ -n "$avant" ] && [ -n "$tete" ] && [ -n "$COMPOSE_FILE" ] || { echo "RETOUR NON CONFIRME : relevé illisible ($ETAT)"; return 1; }
  en_service=$(image_de_web) || en_service=""
  if [ -n "$en_service" ] && [ "$en_service" != "$avant" ] && [ "$en_service" != "$apres" ]; then
    echo "RETOUR NON CONFIRME : web porte une image que ce script n'a pas posée ; rien n'est changé"
    return 1
  fi
  sauver_journal retour || echo "journal de web NON sauvegardé ($D) : le retour continue"
  avant_amonts=$(borne "$BORNE" docker compose exec -T web taskora-upstream show 2> /dev/null) || avant_amonts=""
  h=$(hors git -C "$CHECKOUT" rev-parse HEAD) || h=""
  if [ "$h" = "$cible" ]; then
    hors git -C "$CHECKOUT" checkout -q --detach "$tete" || { echo "checkout non remis à ${tete:0:12}"; ko=1; }
  elif [ "$h" != "$tete" ]; then
    echo "checkout de production à ${h:-illisible}, ni ${tete:0:12} ni le commit posé : non touché"
    ko=1
  fi
  borne "$BORNE" docker tag "$avant" "$IMAGE:latest" || { echo "étiquette latest non remise"; ko=1; }
  if [ "$en_service" != "$avant" ] || [ "$(borne "$BORNE" docker inspect "$WEB" --format '{{.State.Running}} {{.RestartCount}}' 2> /dev/null)" != "true 0" ]; then
    borne "$BORNE_UP" docker compose up -d --no-deps --no-build --force-recreate web || { echo "recréation de web en échec"; ko=1; }
  fi
  web_sert "$ATTENTE" || {
    ko=1
    muet="RIEN NE PROUVE QUE WEB SERT (conteneur : ${WEB_DIT:-illisible} ; /api/health : $(code /api/health) ; / : $(code /)). Le site est peut-être coupé : ouvrir $BASE et vérifier."
  }
  [ "$(image_de_web)" = "$avant" ] || { echo "web n'a pas l'image d'avant"; ko=1; }
  [ "$(hors git -C "$CHECKOUT" rev-parse HEAD)" = "$tete" ] || { echo "checkout : commit différent de celui d'avant"; ko=1; }
  h=$(borne "$BORNE" docker compose exec -T web taskora-upstream show 2> /dev/null) || h=""
  [ -n "$h" ] || { echo "amonts illisibles"; ko=1; }
  [ -z "$avant_amonts" ] || [ "$h" = "$avant_amonts" ] || { echo "un amont a changé pendant le retour"; ko=1; }
  if [ "$ko" != 0 ]; then
    echo "RETOUR NON CONFIRME (voir les lignes ci-dessus)."
    [ -z "$muet" ] || echo "$muet"
    retour_manuel
    return 1
  fi
  etat_pose phase retour
  echo "RETOUR CONFIRME : web sert l'image d'avant (révision $(revision_de "$avant")), checkout à ${tete:0:12}, /api/health 200."
}
sortie() {
  local rc=$?
  trap - EXIT
  trap '' INT TERM HUP PIPE
  sondes_arret
  if [ "$CHANGE" = 1 ]; then
    revenir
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

# Un seul lancement à la fois ; un verrou laissé par un processus mort est repris.
if ! mkdir "$D/verrou" 2> /dev/null; then
  p=$(cat "$D/verrou/pid" 2> /dev/null)
  [ -n "$p" ] && kill -0 "$p" 2> /dev/null && stop "un autre lancement est en cours (processus $p)"
fi
VERROU="$D/verrou"
echo "$$" > "$VERROU/pid" || stop "verrou"

if [ "$CIBLE" = retour ]; then
  case "$(etat_lit phase)" in
    change | fini) ;;
    retour) echo "retour déjà fait : état d'avant contrôlé de nouveau" ;;
    *) stop "aucune mise à jour enregistrée dans $D : rien à revenir" ;;
  esac
  # Demandé à la main, le retour ne part que d'un checkout connu : celui de la mise à jour ou celui d'avant.
  h=$(hors git -C "$CHECKOUT" rev-parse HEAD) || h=""
  [ -n "$h" ] || { echo "RETOUR REFUSE, rien n'est changé : git illisible dans $CHECKOUT"; exit 1; }
  [ "$h" = "$(etat_lit commit)" ] || [ "$h" = "$(etat_lit head_avant)" ] || {
    echo "RETOUR REFUSE, rien n'est changé : checkout de production à ${h:0:12}, ni au commit mis à jour ni à celui d'avant ($(etat_lit head_avant))"
    exit 1
  }
  revenir || exit 1
  exit 0
fi

# ---------------------------------------------------------------- portes
echo "== 1. Commit"
COMMIT=$(git -C "$SRC" rev-parse --verify -q "$CIBLE^{commit}") || stop "commit « $CIBLE » inconnu : git -C $SRC fetch origin"
COURT=${COMMIT:0:12}
git -C "$SRC" fetch -q origin main || stop "git fetch origin main en échec"
git -C "$SRC" merge-base --is-ancestor "$COMMIT" origin/main || stop "le commit $COURT n'est pas dans origin/main"
echo "commit $COMMIT, dans origin/main"

if [ "$(etat_lit phase)" = change ]; then
  echo "reprise : un essai précédent a été coupé (commit $(etat_lit commit))"
  [ "${DRY:-0}" != 1 ] || stop "état inachevé : relancer sans DRY (retour d'abord), ou $RETOUR_SCRIPT"
  # En sous-shell : « revenir » ignore les signaux, ce qui ne doit pas durer pour la suite (Ctrl-C sans effet,
  # et sondes impossibles à arrêter, le script ne se terminant plus).
  (revenir) || { echo "ARRET : retour de l'essai coupé non confirmé"; exit 1; }
fi
if [ "$(etat_lit phase)" = fini ] && [ "$(etat_lit commit)" = "$COMMIT" ] &&
  [ "$(image_de_web)" = "$(etat_lit img_apres)" ] && [ "$(git -C "$CHECKOUT" rev-parse HEAD)" = "$COMMIT" ]; then
  [ "$(code /api/health)" = 200 ] || stop "déjà mis à jour, mais /api/health ne répond pas 200"
  echo "DEJA TERMINE : web sert $COURT, checkout à ce commit."
  exit 0
fi

echo "== 2. Pré-contrôle (services, redémarrages, disque)"
SHOW=1 bash "$OPS/precontrole.sh" || stop "pré-contrôle rouge"

echo "== 3. Rien d'autre que le front ne change"
TETE=$(git -C "$CHECKOUT" rev-parse HEAD) || stop "git illisible dans $CHECKOUT"
AVANT=$(image_de_web) && [ -n "$AVANT" ] || stop "image de web illisible"
REV=$(revision_de "$AVANT") || REV=""
[[ "$REV" =~ ^[0-9a-f]{40}$ ]] || stop "image de web sans étiquette de révision : son code n'est pas connu"
echo "checkout : $TETE ; image de web : $REV"
git -C "$CHECKOUT" cat-file -e "$COMMIT^{commit}" 2> /dev/null || stop "commit absent de $CHECKOUT : git -C $CHECKOUT fetch origin"
git -C "$SRC" merge-base --is-ancestor "$REV" "$COMMIT" 2> /dev/null || stop "le commit $COURT ne descend pas du code de web en service ($REV)"
for base in "$TETE" "$REV"; do
  l=$(git -C "$SRC" diff --name-only --no-renames "$base" "$COMMIT") || stop "différences illisibles depuis $base"
  # frontend/docker tient le format du fichier d'amonts persistant : le changer rendrait le retour incertain.
  x=$(awk 'NF && (/^frontend\/docker\// || (!/^(frontend|docs|\.github)\// && !/^[^\/]*\.md$/))' <<< "$l") || stop "différences illisibles"
  [ -z "$x" ] || stop "changements hors de frontend/ et de la documentation depuis ${base:0:12} : $(tr '\n' ' ' <<< "$x")"
done
l=$(git -C "$SRC" diff --name-only --no-renames "$TETE" "$COMMIT") || stop "différences illisibles"
s=$(git -C "$CHECKOUT" status --porcelain --untracked-files=all -- frontend backend services docker) || stop "git status en échec"
# Une surcouche compose locale non suivie n'est pas lue : seuls les fichiers de web en service le sont (§6).
s="$s$(git -C "$CHECKOUT" status --porcelain --untracked-files=no -- 'docker-compose*.yml')" || stop "git status en échec"
if [ -n "$l" ]; then
  # shellcheck disable=SC2086 # liste de chemins du dépôt, sans espace
  s="$s$(git -C "$CHECKOUT" status --porcelain --untracked-files=all -- $l)" || stop "git status en échec"
fi
[ -z "$s" ] || stop "sources modifiées ou non suivies dans $CHECKOUT ($(grep -c . <<< "$s") entrées)"

echo "== 4. Import T2 conforme, gateway routée"
A=$(amonts) && [ -n "$A" ] || stop "amonts illisibles"
grep -qx 'API_GATEWAY_UPSTREAM=gateway:8080' <<< "$A" || stop "la gateway n'est pas routée (API_GATEWAY_UPSTREAM) : état non répété"
t=$(cat "$D_IMPORT/i2-T0.txt" 2> /dev/null)
[ -n "$t" ] && awk -v p="CONFORME import-T2 T0=$t " 'index($0, p) == 1 && length($0) > length(p) { v = 1 } END { exit !v }' "$OPS/../conformite-tranches.md" 2> /dev/null ||
  stop "import T2 non conforme : T0 absent, ou ligne « CONFORME import-T2 T0=${t:-…} » absente de docs/ops/conformite-tranches.md"
echo "import T2 : conforme (T0=$t)"

echo "== 5. Répétition"
couvre=""
reussie=0
for f in "$OPS"/../../reviews/*repetition-maj-web*.md; do
  [ -f "$f" ] && grep -qx 'REPETITION_MAJ_WEB=REUSSIE' "$f" || continue
  reussie=1
  for c in $(sed -n 's/^REPETITION_MAJ_WEB_COMMIT=\([0-9a-f]\{40\}\)$/\1/p' "$f"); do
    if git -C "$SRC" diff --quiet "$c" "$COMMIT" -- frontend 2> /dev/null &&
      git -C "$OPS" diff --quiet "$c" -- go-maj-web.sh session.sh precontrole.sh 2> /dev/null; then couvre=$c; fi
  done
done
[ -n "$couvre" ] || {
  [ "$reussie" = 0 ] || stop "la répétition réussie ne porte pas sur ce front ou ces scripts : la rejouer"
  stop "aucun compte rendu de répétition de la mise à jour de web"
}
echo "répétition : réussie sur $couvre, même front et mêmes scripts"

echo "== 6. Fichiers compose et activité"
COMPOSE_FILE=$(fichiers_de_web) || stop "fichiers compose de web illisibles"
export COMPOSE_FILE
docker compose config -q 2> /dev/null || stop "configuration compose illisible"
# Connexions de web vers un service (8080) ou Symfony (80) présentes à 3 s d'écart : une requête longue
# (import, transfert, envoi déjà transmis) est en cours. nginx n'en garde aucune ouverte entre deux requêtes.
connexions() {
  local t
  t=$(docker compose exec -T web cat /proc/net/tcp /proc/net/tcp6 < /dev/null) || return 1
  awk '$1 == "sl" { entetes++; next }
    $4 == "01" { split($2, l, ":"); split($3, r, ":")
      if ((r[2] == "1F90" || r[2] == "0050") && l[2] != "0050" && l[2] != "1F98" &&
          r[1] != "0100007F" && r[1] !~ /^0+1000000$/ && r[1] !~ /FFFF00000100007F$/) print $2 ">" $3 }
    END { if (!entetes) exit 1 }' <<< "$t"
}
activite() {
  local a b x n
  a=$(connexions) || stop "connexions de web illisibles"
  sleep 3
  b=$(connexions) || stop "connexions de web illisibles"
  x=$(awk 'NR == FNR { v[$0] = 1; next } NF && ($0 in v)' <(printf '%s\n' "$a") <(printf '%s\n' "$b")) || stop "connexions de web illisibles"
  [ -z "$x" ] || stop "requête en cours depuis 3 s au moins ($(grep -c . <<< "$x")) : import, transfert ou téléversement ; relancer quand elle est finie"
  n=$(dbq 'select count(*) from `import`.file_claim where claimed_until > utc_timestamp(3)') || stop "transferts en cours illisibles (base)"
  [[ "$n" =~ ^[0-9]+$ ]] || stop "transferts en cours illisibles (base)"
  [ "$n" = 0 ] || stop "transfert de fichiers en cours ($n fichier(s) pris) : relancer quand il est fini"
  echo "aucune requête longue ni transfert en cours lisible"
}
activite
echo "ATTENTION : un fichier encore en cours d'envoi depuis un navigateur ne se voit pas ; personne ne doit importer ni téléverser pendant la mise à jour (la recréation de web le couperait)."
[ "${DRY:-0}" = 1 ] && { echo "DRY : portes vertes, arrêt avant construction"; exit 0; }

# ---------------------------------------------------------------- construction à part, sans toucher au conteneur
echo "== 7. Image de web au commit $COURT"
NOUVELLE="$IMAGE:maj-$COURT"
if [ "$(revision_de "$NOUVELLE")" != "$COMMIT" ]; then
  sources="$D/src-$COURT"
  mkdir -p "$sources" && chmod 700 "$sources" || stop "dossier des sources"
  git -C "$SRC" archive "$COMMIT" frontend | tar -x -C "$sources" || stop "extraction du commit"
  docker build --label "org.opencontainers.image.revision=$COMMIT" --label "taskora.commit=$COMMIT" \
    -f "$sources/frontend/Dockerfile" -t "$NOUVELLE" "$sources/frontend" > "$D/build-$COURT.log" 2>&1 || {
    tail -20 "$D/build-$COURT.log"
    stop "construction en échec (journal : $D/build-$COURT.log)"
  }
fi
APRES=$(docker image inspect "$NOUVELLE" --format '{{.Id}}') && [ -n "$APRES" ] || stop "image construite illisible"
[ "$(revision_de "$APRES")" = "$COMMIT" ] || stop "l'image construite ne porte pas la révision $COURT"
# La nouvelle image lit le volume des amonts comme l'actuelle, et sa configuration nginx est valide.
A=$(amonts) && [ -n "$A" ] || stop "amonts illisibles"
V=$(docker inspect "$WEB" --format '{{range .Mounts}}{{if eq .Destination "/etc/nginx/taskora-upstreams"}}{{.Name}}{{end}}{{end}}') && [ -n "$V" ] || stop "volume des amonts introuvable"
n=$(docker run --rm --network none -v "$V:/etc/nginx/taskora-upstreams:ro" --entrypoint taskora-upstream "$NOUVELLE" show 2> /dev/null) || n=""
[ "$n" = "$A" ] || stop "la nouvelle image ne lit pas les mêmes amonts"
docker run --rm --network none -v "$V:/etc/nginx/taskora-upstreams:ro" --entrypoint nginx "$NOUVELLE" -t -q > "$D/nginx-t-$COURT.log" 2>&1 ||
  stop "configuration nginx refusée par la nouvelle image (journal : $D/nginx-t-$COURT.log)"
INDEX=$(docker run --rm --network none --entrypoint cat "$NOUVELLE" /usr/share/nginx/html/index.html) && [ -n "$INDEX" ] || stop "index de la nouvelle image illisible"
echo "image $NOUVELLE prête, rien n'est encore changé"

echo "== 8. Relevés et étiquette de retour"
activite
autres() {
  local s l r=0 a
  a=$(api_la) || { echo "api illisible"; r=1; }
  for s in $a board identity database converter notification attachment import gateway; do
    l=$(docker inspect "$PROJET-$s-1" --format '{{.Id}} {{.Image}} {{.State.StartedAt}} {{.RestartCount}}') || { l=illisible; r=1; }
    echo "$s $l"
  done
  return "$r"
}
AUTRES=$(autres) || stop "autres conteneurs illisibles"
A=$(amonts) && [ -n "$A" ] || stop "amonts illisibles"
f=$(dbq 'select (select count(*) from board.outbox_message where status="FAILED")+(select count(*) from identity.outbox_message where status="FAILED")') || f=""
[ "$f" = 0 ] || stop "envois en échec avant la mise à jour (outbox FAILED : ${f:-illisible})"
ETIQUETTE="retour-maj-$COURT"
docker tag "$AVANT" "$IMAGE:$ETIQUETTE" || stop "étiquette de retour"
[ "$(docker image inspect "$IMAGE:$ETIQUETTE" --format '{{.Id}}')" = "$AVANT" ] || stop "étiquette de retour non relue"
# Avant l'état : en cas d'échec, celui de la mise à jour précédente reste.
sauver_journal avant || stop "journal de web non sauvegardé ($D) : la recréation l'effacerait"
[ ! -f "$ETAT" ] || mv "$ETAT" "$D/maj-etat-$(date -u +%Y%m%d-%H%M%S)-$$.txt" || stop "état précédent impossible à archiver"
for kv in "commit=$COMMIT" "head_avant=$TETE" "img_avant=$AVANT" "img_apres=$APRES" "etiquette=$ETIQUETTE" "compose=$COMPOSE_FILE" "phase=releve"; do
  etat_pose "${kv%%=*}" "${kv#*=}" || stop "état impossible à écrire"
done
retour_manuel

# ---------------------------------------------------------------- à partir d'ici, tout rouge revient en arrière
echo "== 9. Recréation de web seul"
rouge() { echo "ROUGE : $*"; exit 1; }
panne() {
  case "$PANNE" in
    "$1") echo "PANNE SIMULEE : $1"; exit 1 ;;
    "$1:coupure") echo "PANNE SIMULEE : $1:coupure"; kill -9 $$ ;;
    "$1:attente") echo "PANNE SIMULEE : $1:attente"; : > "$D/marque"; sleep 30 ;;
  esac
}
CHANGE=1
etat_pose phase change || rouge "état"
borne "$BORNE" docker tag "$APRES" "$IMAGE:latest" || rouge "étiquette latest"
r=$(docker compose --dry-run up -d --no-deps --no-build web 2>&1) || rouge "simulation de la recréation"
n=$(grep -vi orphan <<< "$r" | grep -oE "$PROJET-[a-z-]+-[0-9]+" | sort -u | tr '\n' ' ')
[ "$n" = "$WEB " ] || rouge "la recréation toucherait : ${n:-rien}"
[[ "$r" == *Recreate* ]] || rouge "la simulation ne recrée pas web"
# Sondes 10/s, « instant code » ; elles s'arrêtent d'elles-mêmes si le script disparaît.
: > "$D/sonde-page.log"
: > "$D/sonde-api.log"
sonder() {
  while kill -0 $$ 2> /dev/null; do
    c=$(curl -s -m 1 -o /dev/null -w '%{http_code}' "$BASE$1")
    perl -MTime::HiRes=time -e 'printf "%.3f %s\n", time, $ARGV[0]' "$c"
    sleep 0.1
  done > "$2"
}
sonder / "$D/sonde-page.log" &
SONDES_M="$!"
sonder /api/health "$D/sonde-api.log" &
SONDES_M="$SONDES_M $!"
sleep 2
T0=$(date -u +%Y-%m-%dT%H:%M:%SZ)
echo "T0=$T0"
borne "$BORNE_UP" docker compose up -d --no-deps --no-build web || rouge "recréation de web"
panne apres-recreation
web_sert "$ATTENTE" || rouge "web ne sert pas"
VIE=$(vie_de_web) || VIE=""
[[ "$VIE" == "true 0 "* ]] || rouge "état de web illisible ou déjà redémarré (${VIE:-illisible})"
T1=$(date -u +%Y-%m-%dT%H:%M:%SZ)

echo "== 10. Contrôles à chaud ($OBSERVATION s d'observation)"
[ "$(image_de_web)" = "$APRES" ] || rouge "web n'a pas l'image construite"
n=$(amonts) && [ "$n" = "$A" ] || rouge "les amonts ont changé ou sont illisibles"
grep -qx 'API_GATEWAY_UPSTREAM=gateway:8080' <<< "$n" || rouge "la gateway n'est plus routée"
echo "amonts identiques, gateway routée"
n=$(autres) && [ "$n" = "$AUTRES" ] || rouge "un autre conteneur a changé ou est illisible"
echo "autres conteneurs inchangés"
for x in "/api/health 200" "/api/boards 401" "/ 200"; do
  c=$(code "${x% *}")
  [ "$c" = "${x#* }" ] || rouge "${x% *} : $c au lieu de ${x#* }"
  echo "${x% *} : $c"
done
c=$(code /api/boards/1 -X PATCH -H 'Content-Type: application/x-www-form-urlencoded' -H 'Content-Length: 3000000' --data-binary '')
[ "$c" = 413 ] || rouge "limite de 2 Mo absente : $c au lieu de 413"
echo "limite de 2 Mo : 413"
c=$(docker compose exec -T web curl -s -m 5 -o /dev/null -w '%{http_code}' -X POST http://web:8088/internal/imports/files < /dev/null) || c=000
[ "$c" = 401 ] || rouge "écoute interne 8088 : $c au lieu de 401"
echo "écoute interne 8088 : 401 sans secret"
servi=$(curl -s -m 5 "$BASE/") || rouge "page illisible"
[ "$servi" = "$INDEX" ] || rouge "la page servie n'est pas celle de la nouvelle image"
js=$(grep -oE 'main-[A-Za-z0-9_-]+\.js' <<< "$servi" | head -n 1)
[ -n "$js" ] || rouge "bundle principal introuvable dans la page"
c=$(code "/$js")
[ "$c" = 200 ] || rouge "bundle $js : $c"
echo "page servie avec le bundle de la nouvelle image : $js"
sleep "$OBSERVATION"
n=$(vie_de_web) && [ "$n" = "$VIE" ] || rouge "web a redémarré pendant l'observation, ou son état est illisible (avant : $VIE ; après : ${n:-illisible})"
g=$(docker logs --since "$T0" "$PROJET-gateway-1" 2>&1) || rouge "journal de la gateway illisible"
[ "$(grep -cE ' GET /api/boards 401 ' <<< "$g")" -ge 1 ] || rouge "le 401 de /api/boards ne vient pas de la gateway"
echo "401 de /api/boards rendu par la gateway (Spring)"
w=$(docker logs --since "$T1" "$WEB" 2>&1) || rouge "journal de web illisible"
q=$(grep -cE '" [0-9]{3} ' <<< "$w")
[ "$q" -ge 1 ] || rouge "aucune requête dans le journal de web : rien n'est contrôlé"
occ=$(import_occupe <<< "$w") || rouge "journal de web illisible"
x=$(($(grep -cE '" 5[0-9]{2} ' <<< "$w") - occ))
[ "$x" = 0 ] || rouge "$x réponses 5xx depuis le retour de web"
echo "depuis le retour de web : $q requêtes, 0 réponse 5xx"
f=$(dbq 'select (select count(*) from board.outbox_message where status="FAILED")+(select count(*) from identity.outbox_message where status="FAILED")') || f=""
[ "$f" = 0 ] || rouge "envois en échec (outbox FAILED : ${f:-illisible})"
sondes_arret
# Coupure : de la première réponse autre que 200 à la première 200 qui suit la dernière.
coupure() {
  awk 'NF == 2 { if ($2 != "200") { if (!debut) debut = $1; fin = 0; n++ } else { if (debut && !fin) fin = $1; t++ } }
    END { if (!t) exit 1; if (debut && !fin) exit 1; printf "%.1f s (%d requêtes sans 200)\n", (debut ? fin - debut : 0), n }' "$1"
}
c=$(coupure "$D/sonde-page.log") || rouge "coupure de la page non mesurable"
echo "coupure mesurée : page $c"
c=$(coupure "$D/sonde-api.log") || rouge "coupure de l'API non mesurable"
echo "coupure mesurée : /api/health $c"

echo "== 11. Checkout de production avancé à $COURT"
hors git -C "$CHECKOUT" checkout -q --detach "$COMMIT" || rouge "changement de commit refusé par git"
[ "$(git -C "$CHECKOUT" rev-parse HEAD)" = "$COMMIT" ] || rouge "checkout non avancé"
etat_pose phase fini || rouge "état"
CHANGE=0

echo
echo "WEB MIS A JOUR : $COMMIT, contrôles à chaud verts."
echo "Faire l'essai à l'écran (docs/ops/commandes-maj-web.md)."
retour_manuel
