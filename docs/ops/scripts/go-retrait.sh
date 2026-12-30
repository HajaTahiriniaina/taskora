#!/bin/bash
# Retrait de Symfony en production, UN GESTE PAR COMMANDE (docs/specs/phase-8-retrait-symfony.md §5, gestes 1
# à 5). Page utilisateur : docs/ops/commandes-retrait-symfony.md. A lancer par l'utilisateur, hors du checkout
# de production :
#   bash go-retrait.sh preparer <commit>   images construites à part, rien n'est changé en production
#   bash go-retrait.sh sauvegarde          geste 1 : bases (restauration prouvée), clés JWT, amonts, images
#   bash go-retrait.sh gateway             geste 2 : checkout avancé, gateway seule recréée
#   bash go-retrait.sh web                 geste 3 : web seul recréé (coupure de quelques secondes)
#   bash go-retrait.sh arret-api           geste 4 : api arrêté, conteneur gardé
#   bash go-retrait.sh supprime-api        geste 5 : conteneur d'api supprimé, aucun volume
#   bash go-retrait.sh retour <gateway|web|arret-api|supprime-api>    revient du DERNIER geste fait
# DRY=1 : portes seulement, rien n'est construit ni modifié.
# « preparer » exige un compte rendu de répétition (docs/reviews/*repetition-retrait*.md) qui porte sur le même
# code et les mêmes scripts. Entre deux gestes, ni « docker compose up » ni « --remove-orphans ».
# Un point rouge, un Ctrl-C ou la fermeture du terminal pendant un geste revient à l'état d'avant ce geste.
# Après un arrêt brutal, relancer : le geste coupé est d'abord annulé.
# Aucune donnée n'est modifiée, aucun volume supprimé, database, attachment, notification, import et converter
# ne sont jamais recréés. Le .env n'est ni lu ni affiché par ce script (docker compose seul l'emploie).
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
export D="${D_RETRAIT:-$HOME/taskora-backups/retrait-symfony}"
USAGE="usage : go-retrait.sh preparer <commit> | sauvegarde | gateway | web | arret-api | supprime-api | retour <geste>"
stop() { echo "ARRET : $* (la production n'a pas été touchée par cette commande)"; exit 1; }
GESTE="${1:-}"
CIBLE="${2:-}"
case "$GESTE:$#" in
  preparer:2 | sauvegarde:1 | gateway:1 | web:1 | arret-api:1 | supprime-api:1) ;;
  retour:2) case "$CIBLE" in gateway | web | arret-api | supprime-api) ;; *) echo "$USAGE"; exit 1 ;; esac ;;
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
ETAT="$D/retrait-etat.txt"
PROFILS=(--profile identity --profile board --profile attachment --profile notification --profile import --profile gateway)
ATTENTE=120
OBSERVATION=60
BORNE=30
BORNE_UP=300
BORNE_LOGS=60
PANNE=""
# Répétition seulement (pile jetable) : délais raccourcis et pannes provoquées.
if [ "$PROJET" != taskora ]; then
  ATTENTE="${RETRAIT_ATTENTE_S:-120}"
  OBSERVATION="${RETRAIT_OBSERVATION_S:-60}"
  PANNE="${RETRAIT_PANNE:-}"
  if [ -n "${RETRAIT_BORNE_S:-}" ]; then BORNE=$RETRAIT_BORNE_S BORNE_UP=$RETRAIT_BORNE_S BORNE_LOGS=$RETRAIT_BORNE_S; fi
fi

# borne SECONDES COMMANDE... : hors du groupe de processus du terminal, sans entrée, tuée avec ses fils passé le
# délai (code 124). Le processus qui attend ignore les signaux : le retour ne commence qu'après la commande.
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
maintenant() { date -u +%Y-%m-%dT%H:%M:%SZ; }
id_de() { borne "$BORNE" docker inspect "$(cont "$1")" --format '{{.Image}}' 2> /dev/null; }
image_id() { borne "$BORNE" docker image inspect "$1" --format '{{.Id}}' 2> /dev/null; }
sante_de() { borne "$BORNE" docker inspect "$(cont "$1")" --format '{{.State.Running}} {{if .State.Health}}{{.State.Health.Status}}{{else}}-{{end}}' 2> /dev/null; }
fichiers_de() { # fichiers compose qui ont créé le conteneur, séparés par « : »
  local f
  f=$(borne "$BORNE" docker inspect "$(cont "$1")" --format '{{index .Config.Labels "com.docker.compose.project.config_files"}}' 2> /dev/null) && [ -n "$f" ] || return 1
  echo "${f//,/:}"
}
volume_de() { # volume_de SERVICE DESTINATION
  borne "$BORNE" docker inspect "$(cont "$1")" --format "{{range .Mounts}}{{if eq .Destination \"$2\"}}{{.Name}}{{end}}{{end}}" 2> /dev/null
}
volumes() { borne "$BORNE" docker volume ls -q --filter "label=com.docker.compose.project=$PROJET" | sort | tr '\n' ' '; }
dcp() { borne "$BORNE_UP" docker compose -p "$PROJET" "${PROFILS[@]}" "$@"; }
code() { local c=$1; shift; curl -s -m 5 -o /dev/null -w '%{http_code}' "$@" "$BASE$c"; }
attendre_sain() { # attendre_sain SERVICE
  local fin=$((SECONDS + ATTENTE)) s=""
  while [ "$SECONDS" -lt "$fin" ]; do
    s=$(sante_de "$1") || s=""
    case "$s" in "true healthy" | "true -") return 0 ;; esac
    sleep 1
  done
  echo "$1 pas sain après $ATTENTE s (${s:-absent})"
  return 1
}
# Les conteneurs que le geste ne doit ni recréer ni redémarrer. Code 1 au premier illisible.
autres() { # autres SERVICE_EXCLU
  local s l r=0 a
  a=$(api_la) || { echo "api illisible"; r=1; }
  for s in web gateway board identity database converter notification attachment import $a; do
    [ "$s" != "$1" ] || continue
    l=$(borne "$BORNE" docker inspect "$(cont "$s")" --format '{{.Id}} {{.State.StartedAt}}' 2> /dev/null) || { l=illisible; r=1; }
    echo "$s $l"
  done
  return "$r"
}
amonts_lus() { borne "$BORNE" docker compose exec -T web taskora-upstream show 2> /dev/null; }
fichier_amonts() { borne "$BORNE" docker compose exec -T web cat /etc/nginx/taskora-upstreams/upstreams.conf 2> /dev/null; }
poser_amont() { # poser_amont CLE=VALEUR : posé, relu, et laissé 5 s à la gateway
  borne "$BORNE" docker compose exec -T web taskora-upstream set "$1" > /dev/null || return 1
  local a
  a=$(amonts_lus) || return 1
  grep -qx "$1" <<< "$a" || return 1
  sleep 5
}
# Aucun amont Symfony dans le fichier : la nouvelle image de web le refuserait, et api va s'arrêter.
sans_symfony() { # sans_symfony AMONTS
  local x
  x=$(grep -E '^([A-Z0-9_]+_UPSTREAM=api(:80)?|TRASH_PURGE_OWNER=api)$' <<< "$1" || true)
  [ -z "$x" ] || { echo "amonts encore sur Symfony : $(tr '\n' ' ' <<< "$x")"; return 1; }
  [ "$(grep -c '_UPSTREAM=' <<< "$1")" -ge 16 ] || { echo "liste des amonts incomplète"; return 1; }
  grep -qx 'ATTACHMENT_T1_UPSTREAM=attachment:8080' <<< "$1" || { echo "/uploads/ n'est pas servi par attachment"; return 1; }
}
# Lignes du .env qui portent encore une valeur Symfony : les CLÉS seulement, jamais les valeurs. N'a de sens
# qu'après l'avance du checkout : avant, les défauts de l'ancien compose désignent eux-mêmes Symfony.
avis_env() {
  local j k
  j=$(borne "$BORNE" docker compose -p "$PROJET" "${PROFILS[@]}" config --format json 2> /dev/null) || { echo "avis .env : configuration compose illisible"; return 0; }
  k=$(jq -r '.services.web.environment | to_entries[]
    | select((.value == "api:80" or .value == "api") or (.key == "API_GATEWAY_UPSTREAM" and .value == "legacy"))
    | .key' <<< "$j" 2> /dev/null | tr '\n' ' ')
  if [ -n "$k" ]; then
    echo "A CHANGER PAR VOUS dans le .env racine (ligne à retirer, la valeur par défaut est la bonne) : $k"
  else echo "avis .env : aucune clé de web ne désigne encore Symfony"; fi
}
consigne() { echo "ENTRE DEUX GESTES : ne pas lancer docker compose up ni --remove-orphans avant la fin."; }
# adresse_ok SERVICE VARIABLE VALEUR... : comparée dans le conteneur, la valeur n'en sort pas.
adresse_ok() {
  local s=$1 r
  shift
  r=$(borne "$BORNE" docker exec "$(cont "$s")" sh -c 'eval "x=\${$1:-}"; shift
    for v; do [ "$x" != "$v" ] || { echo oui; exit 0; }; done; echo non' sh "$@" 2> /dev/null) || return 1
  [ "$r" = oui ]
}
# Sans elles, board et identity rappellent Symfony : à vérifier avant de l'arrêter.
adresses_internes() {
  local ko=0 v
  for v in NOTIFICATION_INTERNAL_URL STORAGE_INTERNAL_URL; do
    adresse_ok board "$v" http://web:8088 || { echo "board : $v ne vaut pas http://web:8088 (ou conteneur illisible)"; ko=1; }
  done
  adresse_ok identity INVITATION_CLAIM_URL http://web:8088 http://board:8080 ||
    { echo "identity : INVITATION_CLAIM_URL ne désigne pas board (ou conteneur illisible)"; ko=1; }
  return "$ko"
}
annonce_adresses() {
  adresses_internes || echo "AVERTISSEMENT : le geste 4 refusera tant que ce n'est pas corrigé. Transmettre cette sortie."
}
etat_lu() { # lecture seule : ce que la production porte au moment de « preparer »
  local s r
  echo "état lu : checkout de production : ${TETE:0:12}"
  for s in web gateway identity board attachment notification import; do
    r=$(borne "$BORNE" docker inspect "$(cont "$s")" --format '{{index .Config.Labels "org.opencontainers.image.revision"}}' 2> /dev/null) || r=""
    if [[ "$r" =~ ^[0-9a-f]{40}$ ]]; then echo "  image de $s : ${r:0:12}"; else echo "  image de $s : sans étiquette de révision"; fi
  done
}
# Le compte rendu nomme le commit répété : la cible (commit de fusion compris) doit porter le même code
# déployé, et les scripts lancés être ceux répétés.
repetition() {
  local f c couvre="" reussie=0
  for f in "$OPS"/../../reviews/*repetition-retrait*.md; do
    [ -f "$f" ] && grep -qx 'REPETITION_RETRAIT=REUSSIE' "$f" || continue
    reussie=1
    for c in $(sed -n 's/^REPETITION_RETRAIT_COMMIT=\([0-9a-f]\{40\}\)$/\1/p' "$f"); do
      if git -C "$SRC" diff --quiet "$c" "$COMMIT" -- services frontend docker 'docker-compose*.yml' .env.example 2> /dev/null &&
        git -C "$OPS" diff --quiet "$c" -- go-retrait.sh commun-retrait.sh session.sh precontrole.sh recette.sh 2> /dev/null; then couvre=$c; fi
    done
  done
  [ -n "$couvre" ] || {
    [ "$reussie" = 0 ] || stop "la répétition réussie ne porte pas sur ce code ou ces scripts : la rejouer"
    stop "aucun compte rendu de répétition du retrait"
  }
  echo "répétition : réussie sur $couvre, même code déployé et mêmes scripts"
}
# Copies des fichiers compose qui ont créé api, prises au geste 1 (checkout encore d'avant), surcouches hors
# du dépôt comprises : le retour du geste 5 n'emploie qu'elles.
copier_compose_api() { # copier_compose_api LISTE ; pose COPIES
  local d="$D/compose-api" f c i=0 noms
  COPIES=""
  mkdir -p "$d" && chmod 700 "$d" || return 1
  IFS=: read -r -a noms <<< "$1"
  for f in ${noms[@]+"${noms[@]}"}; do
    i=$((i + 1))
    c="$d/$i-${f##*/}"
    (umask 077 && cat "$f" > "$d/.copie") 2> /dev/null && [ -s "$d/.copie" ] && mv "$d/.copie" "$c" ||
      { echo "fichier compose d'api illisible : $f"; return 1; }
    COPIES="$COPIES${COPIES:+:}$c"
  done
  [ -n "$COPIES" ]
}
# « up » d'api depuis les copies, le reste (.env, chemins relatifs) lu dans le checkout.
compose_api() ( # compose_api ARGS...
  COMPOSE_FILE=$(etat_lit compose_api)
  export COMPOSE_FILE
  dcp --project-directory "$CHECKOUT" "$@" up -d --no-deps --no-build api
)
# Avant « docker rm » : les copies sont là, l'image est gardée et la recréation se simule.
retour_api_possible() {
  local f noms liste j="$D/retour-api-simulation.log"
  liste=$(etat_lit compose_api)
  [ -n "$liste" ] || { echo "liste des fichiers compose d'api absente"; return 1; }
  IFS=: read -r -a noms <<< "$liste"
  for f in ${noms[@]+"${noms[@]}"}; do
    [ -s "$f" ] || { echo "copie compose d'api absente : $f"; return 1; }
  done
  [ -n "$(image_id "$PROJET-api:avant-retrait")" ] || { echo "image d'api non gardée (étiquette avant-retrait)"; return 1; }
  (umask 077 && compose_api --dry-run > "$j" 2>&1) || { echo "simulation de la recréation d'api en échec (journal : $j)"; return 1; }
  echo "retour du geste 5 : possible (copies compose, image gardée, recréation simulée)"
}
# Les conteneurs qu'un « up -d » de la pile recréerait, simulé : un nom par ligne, triés. Sans dépendances :
# avec elles, la simulation attend sans fin les services à exécution unique. Code 1 si elle échoue ou ne se lit pas.
recrees_simules() {
  local r
  r=$(dcp --dry-run up -d --no-deps --no-build database converter web identity board attachment notification import gateway 2>&1) || return 1
  grep -qE "Container $PROJET-[a-z-]+-[0-9]+ " <<< "$r" || return 1
  awk -v p="$PROJET-" '/Recreate/ { n = ""; for (i = 1; i < NF; i++) if ($i == "Container") n = $(i + 1)
    if (index(n, p) != 1) exit 1; print n }' <<< "$r" | sort -u
}
precontrole() { SHOW=1 bash "$OPS/precontrole.sh" || stop "pré-contrôle rouge"; }
# Contrôles communs de fin de geste.
communs() { # communs DEPUIS
  local x c w q occ a
  for x in "/api/health 200" "/api/boards 401" "/ 200" "/uploads/retrait-absent 404"; do
    c=$(code "${x% *}")
    [ "$c" = "${x#* }" ] || { echo "${x% *} : $c au lieu de ${x#* }"; return 1; }
    echo "${x% *} : $c"
  done
  a=$(amonts_lus) && grep -qx 'ATTACHMENT_T1_UPSTREAM=attachment:8080' <<< "$a" || { echo "/uploads/ non servi par attachment, ou amonts illisibles"; return 1; }
  w=$(borne "$BORNE_LOGS" docker logs --since "$1" "$(cont web)" 2>&1) || { echo "journal de web illisible"; return 1; }
  q=$(grep -cE '" [0-9]{3} ' <<< "$w")
  [ "$q" -ge 1 ] || { echo "aucune requête dans le journal de web : rien n'est contrôlé"; return 1; }
  occ=$(import_occupe <<< "$w") || { echo "journal de web illisible"; return 1; }
  x=$(($(grep -cE '" 5[0-9]{2} ' <<< "$w") - occ))
  [ "$x" = 0 ] || { echo "$x réponses 5xx"; return 1; }
  echo "depuis $1 : $q requêtes, 0 réponse 5xx"
}
sauver_journal() { # sauver_journal SERVICE ETIQUETTE : la recréation efface le journal
  local f
  f="$D/$1-$2-$(date -u +%Y%m%d-%H%M%S)-$$.log"
  (umask 077 && borne "$BORNE_LOGS" docker logs --timestamps "$(cont "$1")" > "$f" 2>&1) && [ -s "$f" ] || return 1
  echo "journal de $1 sauvegardé : $f"
}
seul_touche() { # seul_touche SERVICE : la simulation ne recrée que ce conteneur
  local r n
  r=$(dcp --dry-run up -d --no-deps --no-build "$1" 2>&1) || { echo "simulation de la recréation en échec"; return 1; }
  n=$(grep -vi orphan <<< "$r" | grep -oE "$PROJET-[a-z-]+-[0-9]+" | sort -u | tr '\n' ' ')
  [ "$n" = "$(cont "$1") " ] || { echo "la recréation toucherait : ${n:-rien}"; return 1; }
}

# ---------------------------------------------------------------- journal sur disque
# tee ignore les signaux et le tube fermé : la sortie, retour compris, y reste si le terminal disparaît.
JOURNAL="$D/retrait-$(date -u +%Y%m%d-%H%M%S)-$$.log"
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
SONDES_M=""
VERROU=""
sondes_arret() {
  # shellcheck disable=SC2086 # liste de numéros de processus
  [ -z "$SONDES_M" ] || kill $SONDES_M 2> /dev/null
  SONDES_M=""
}

# ---------------------------------------------------------------- retours (rejouables, confirmés par lecture)
non_confirme() {
  echo "RETOUR NON CONFIRME ($1) : transmettre cette sortie. Retour à relancer : bash $OPS/go-retrait.sh retour $1"
  return 1
}
contexte_compose() { # pose COMPOSE_FILE d'après le relevé
  COMPOSE_FILE=$(etat_lit compose)
  export COMPOSE_FILE
  [ -n "$COMPOSE_FILE" ]
}
checkout_vers() { # checkout_vers COMMIT : seulement depuis l'un des deux commits connus
  local h
  h=$(hors git -C "$CHECKOUT" rev-parse HEAD) || return 1
  [ "$h" = "$1" ] && return 0
  [ "$h" = "$(etat_lit commit)" ] || [ "$h" = "$(etat_lit head_avant)" ] || { echo "checkout à un commit inconnu (${h:0:12}) : non touché"; return 1; }
  hors git -C "$CHECKOUT" checkout -q --detach "$1"
}
revenir_gateway() {
  local ko=0 avant
  avant=$(etat_lit img_gateway_avant)
  contexte_compose && [ -n "$avant" ] || { non_confirme gateway; return 1; }
  # legacy d'abord : aucune requête ne passe par la gateway pendant sa recréation.
  poser_amont API_GATEWAY_UPSTREAM=legacy || { echo "legacy non posé"; non_confirme gateway; return 1; }
  checkout_vers "$(etat_lit head_avant)" || ko=1
  sauver_journal gateway retour || echo "journal de gateway NON sauvegardé : le retour continue"
  borne "$BORNE" docker tag "$avant" "$PROJET-gateway:latest" || ko=1
  dcp up -d --no-deps --no-build --force-recreate gateway || ko=1
  if attendre_sain gateway && [ "$(id_de gateway)" = "$avant" ]; then
    poser_amont API_GATEWAY_UPSTREAM=gateway:8080 || { echo "gateway:8080 non reposé"; ko=1; }
  else
    echo "gateway d'avant non saine : /api/ reste en legacy (nginx sert les tranches)"
    ko=1
  fi
  [ "$(code /api/health)" = 200 ] && [ "$(code /api/boards)" = 401 ] || { echo "/api/ ne répond pas comme attendu"; ko=1; }
  [ "$ko" = 0 ] || { non_confirme gateway; return 1; }
  etat_pose gateway retour
  echo "RETOUR CONFIRME (gateway) : image d'avant, checkout d'avant, /api/ par la gateway."
}
web_sert() {
  local fin=$((SECONDS + ATTENTE)) bon=0
  while [ "$bon" -lt 5 ]; do
    [ "$SECONDS" -lt "$fin" ] || { echo "web ne sert pas après $ATTENTE s"; return 1; }
    if [ "$(code /api/health)" = 200 ] && [ "$(code /)" = 200 ]; then bon=$((bon + 1)); else bon=0; fi
    sleep 0.5
  done
}
revenir_web() {
  local ko=0 avant
  avant=$(etat_lit img_web_avant)
  contexte_compose && [ -n "$avant" ] || { non_confirme web; return 1; }
  sauver_journal web retour || echo "journal de web NON sauvegardé : le retour continue"
  borne "$BORNE" docker tag "$avant" "$PROJET-web:latest" || ko=1
  # Le checkout reste au commit cible (gateway nouvelle) : seule l'image de web revient, elle lit le même fichier.
  dcp up -d --no-deps --no-build --force-recreate web || ko=1
  web_sert || ko=1
  [ "$(id_de web)" = "$avant" ] || { echo "web n'a pas l'image d'avant"; ko=1; }
  [ "$ko" = 0 ] || { non_confirme web; return 1; }
  etat_pose web retour
  echo "RETOUR CONFIRME (web) : image d'avant, même fichier d'amonts."
}
revenir_arret_api() {
  borne "$BORNE_UP" docker start "$(cont api)" > /dev/null || { non_confirme arret-api; return 1; }
  attendre_sain api || { non_confirme arret-api; return 1; }
  etat_pose arret_api retour
  echo "RETOUR CONFIRME (arret-api) : api relancé et sain."
}
# api recréé depuis les fichiers compose d'AVANT et l'image gardée ; arrêté ensuite, comme après le geste 4.
revenir_supprime_api() {
  local ko=0
  contexte_compose && [ -n "$(etat_lit compose_api)" ] || { non_confirme supprime-api; return 1; }
  borne "$BORNE" docker tag "$PROJET-api:avant-retrait" "$PROJET-api:latest" || ko=1
  compose_api || ko=1
  attendre_sain api || ko=1
  # Sain, puis arrêté : c'est l'état d'avant le geste 5. « retour arret-api » le relance.
  borne "$BORNE_UP" docker stop "$(cont api)" > /dev/null || ko=1
  [ "$ko" = 0 ] || { non_confirme supprime-api; return 1; }
  etat_pose supprime_api retour
  echo "RETOUR CONFIRME (supprime-api) : api recréé depuis l'image gardée, contrôlé sain, arrêté."
}
revenir() { # revenir GESTE
  trap '' INT TERM HUP PIPE
  echo "== RETOUR du geste $1"
  case "$1" in
    gateway) revenir_gateway ;;
    web) revenir_web ;;
    arret-api) revenir_arret_api ;;
    supprime-api) revenir_supprime_api ;;
  esac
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
if ! mkdir "$D/verrou" 2> /dev/null; then
  p=$(cat "$D/verrou/pid" 2> /dev/null)
  [ -n "$p" ] && kill -0 "$p" 2> /dev/null && stop "un autre lancement est en cours (processus $p)"
fi
VERROU="$D/verrou"
echo "$$" > "$VERROU/pid" || stop "verrou"

phase() { etat_lit "${1//-/_}"; }
fait() { [ "$(phase "$1")" = fait ]; }
apres_de() { case "$1" in gateway) echo web ;; web) echo arret-api ;; arret-api) echo supprime-api ;; *) echo "" ;; esac; }

# Un geste coupé (kill -9, machine éteinte) est d'abord annulé.
for g in gateway web arret-api supprime-api; do
  [ "$(phase "$g")" = change ] || continue
  echo "reprise : le geste $g a été coupé"
  [ "${DRY:-0}" != 1 ] || stop "état inachevé : relancer sans DRY (retour d'abord)"
  # En sous-shell : « revenir » ignore les signaux, ce qui ne doit pas durer pour la suite.
  (revenir "$g") || { echo "ARRET : retour du geste coupé non confirmé"; exit 1; }
done

if [ "$GESTE" = retour ]; then
  fait "$CIBLE" || [ "$(phase "$CIBLE")" = retour ] || stop "geste $CIBLE non fait : rien à revenir"
  s=$(apres_de "$CIBLE")
  [ -z "$s" ] || ! fait "$s" || stop "revenir d'abord du geste $s (dans l'ordre inverse)"
  [ "${DRY:-0}" != 1 ] || { echo "DRY : retour du geste $CIBLE possible, rien n'est changé"; exit 0; }
  revenir "$CIBLE" || exit 1
  exit 0
fi

# ---------------------------------------------------------------- préparer
if [ "$GESTE" = preparer ]; then
  COMMIT=$(git -C "$SRC" rev-parse --verify -q "$CIBLE^{commit}") || stop "commit « $CIBLE » inconnu : git -C $SRC fetch origin"
  COURT=${COMMIT:0:12}
  git -C "$SRC" fetch -q origin main || stop "git fetch origin main en échec"
  git -C "$SRC" merge-base --is-ancestor "$COMMIT" origin/main || stop "le commit $COURT n'est pas dans origin/main"
  git -C "$CHECKOUT" cat-file -e "$COMMIT^{commit}" 2> /dev/null || stop "commit absent de $CHECKOUT : git -C $CHECKOUT fetch origin"
  TETE=$(git -C "$CHECKOUT" rev-parse HEAD) || stop "git illisible dans $CHECKOUT"
  git -C "$SRC" merge-base --is-ancestor "$TETE" "$COMMIT" || stop "le commit $COURT ne descend pas du checkout de production ($TETE)"
  for g in gateway web arret-api supprime-api; do
    ! fait "$g" || stop "geste $g déjà fait : préparer ne se relance qu'avant les gestes"
  done
  repetition
  precontrole
  etat_lu
  annonce_adresses
  [ "${DRY:-0}" != 1 ] || { echo "DRY : portes vertes, rien n'est construit"; exit 0; }
  sources="$D/src-$COURT"
  mkdir -p "$sources" && chmod 700 "$sources" || stop "dossier des sources"
  git -C "$SRC" archive "$COMMIT" services frontend docker/attachment-init | tar -x -C "$sources" || stop "extraction du commit"
  construire() { # construire SERVICE CONTEXTE DOCKERFILE [options]
    local s=$1 c=$2 f=$3
    shift 3
    echo "construction de $s"
    docker build --label "org.opencontainers.image.revision=$COMMIT" "$@" -f "$sources/$f" -t "$PROJET-$s:retrait-$COURT" \
      "$sources/$c" > "$D/build-$s-$COURT.log" 2>&1 || { tail -20 "$D/build-$s-$COURT.log"; stop "construction de $s en échec (journal : $D/build-$s-$COURT.log)"; }
  }
  construire gateway services services/gateway/Dockerfile --build-arg "SOURCE_REVISION=$COMMIT" \
    --build-arg "MAVEN_MIRROR_URL=${MAVEN_MIRROR_URL:-}"
  construire web frontend frontend/Dockerfile
  construire jwt-keys docker/attachment-init docker/attachment-init/Dockerfile
  # Seulement pour qu'un « up » ultérieur ne construise rien ; aucun conteneur n'emploie encore ce nom.
  docker tag "$PROJET-jwt-keys:retrait-$COURT" "$PROJET-jwt-keys:latest" || stop "étiquette de jwt-keys"
  [ ! -f "$ETAT" ] || mv "$ETAT" "$D/retrait-etat-$(date -u +%Y%m%d-%H%M%S)-$$.txt" || stop "état précédent impossible à archiver"
  etat_pose commit "$COMMIT" && etat_pose head_avant "$TETE" || stop "état impossible à écrire"
  echo "PREPARE : images de $COURT prêtes. Production inchangée. Geste suivant : sauvegarde."
  exit 0
fi

# ---------------------------------------------------------------- portes communes aux gestes
COMMIT=$(etat_lit commit)
[ -n "$COMMIT" ] || stop "rien de préparé : go-retrait.sh preparer <commit>"
COURT=${COMMIT:0:12}
if fait "$GESTE"; then echo "DEJA FAIT : geste $GESTE"; exit 0; fi
case "$GESTE" in
  gateway) [ "$(etat_lit sauvegarde)" = fait ] || stop "geste 1 (sauvegarde) non fait" ;;
  web) fait gateway || stop "geste 2 (gateway) non fait" ;;
  arret-api) fait web || stop "geste 3 (web) non fait" ;;
  supprime-api) fait arret-api || stop "geste 4 (arret-api) non fait" ;;
esac
h=$(git -C "$CHECKOUT" rev-parse HEAD) || stop "git illisible dans $CHECKOUT"
if fait gateway; then [ "$h" = "$COMMIT" ] || stop "le checkout de production n'est plus au commit du retrait ($h)"
else [ "$h" = "$(etat_lit head_avant)" ] || stop "le checkout de production a bougé depuis « preparer » ($h)"; fi
s=$(git -C "$CHECKOUT" status --porcelain --untracked-files=no) || stop "git status en échec"
[ -z "$s" ] || stop "fichiers suivis modifiés dans $CHECKOUT ($(grep -c . <<< "$s") entrées)"
precontrole
if [ "$GESTE" = sauvegarde ]; then COMPOSE_FILE=$(fichiers_de web) || stop "fichiers compose de web illisibles"; export COMPOSE_FILE
else contexte_compose || stop "relevé des fichiers compose absent"; fi
dcp config -q 2> /dev/null || stop "configuration compose illisible"
A=$(amonts_lus) && [ -n "$A" ] || stop "amonts illisibles"
sans_symfony "$A" || stop "amonts non prêts"
grep -qx 'API_GATEWAY_UPSTREAM=gateway:8080' <<< "$A" || stop "la gateway n'est pas routée (API_GATEWAY_UPSTREAM)"
for x in "/api/health 200" "/api/boards 401" "/ 200"; do
  [ "$(code "${x% *}")" = "${x#* }" ] || stop "${x% *} ne répond pas ${x#* }"
done
! fait gateway || avis_env

rouge() { echo "ROUGE : $*"; exit 1; }
panne() {
  case "$PANNE" in
    "$1") echo "PANNE SIMULEE : $1"; exit 1 ;;
    "$1:coupure") echo "PANNE SIMULEE : $1:coupure"; kill -9 $$ ;;
    "$1:attente") echo "PANNE SIMULEE : $1:attente"; : > "$D/marque"; sleep 30 ;;
  esac
}
commence() { etat_pose "${1//-/_}" change || stop "état impossible à écrire"; CHANGE=$1; }
termine() { etat_pose "${1//-/_}" fait || rouge "état impossible à écrire"; CHANGE=""; }

case "$GESTE" in
  # ---------------------------------------------------------------- geste 1
  sauvegarde)
    for g in api gateway web identity database; do
      [ -n "$(id_de "$g")" ] || stop "image de $g illisible"
    done
    n=$(dbq "select count(*) from information_schema.tables where table_schema='taskora' and table_type='BASE TABLE'") || stop "base illisible"
    [ "$n" = 20 ] || stop "$n tables dans taskora, 20 attendues"
    V_JWT=$(volume_de api /app/config/jwt) && [ -n "$V_JWT" ] || stop "volume jwt_keys introuvable"
    CA=$(fichiers_de api) || stop "fichiers compose d'api illisibles"
    copier_compose_api "$CA" || stop "retour d'api impossible à préparer"
    annonce_adresses
    [ "${DRY:-0}" != 1 ] || { echo "DRY : portes vertes, rien n'est sauvegardé"; exit 0; }
    sauvegarde_prouvee retrait || stop "sauvegarde non prouvée restaurable"
    (umask 077 && borne "$BORNE_LOGS" docker run --rm --network none -v "$V_JWT:/k:ro" --entrypoint tar "$(id_de database)" -C /k -cf - . > "$D/jwt-keys.tar") &&
      [ -s "$D/jwt-keys.tar" ] && tar -tf "$D/jwt-keys.tar" | grep -c 'private\.pem$' > /dev/null || stop "copie de jwt_keys en échec"
    (umask 077 && fichier_amonts > "$D/upstreams.conf") && [ -s "$D/upstreams.conf" ] || stop "copie du fichier d'amonts en échec"
    for g in api gateway web; do
      id=$(id_de "$g") && [ -n "$id" ] || stop "image de $g illisible"
      borne "$BORNE" docker tag "$id" "$PROJET-$g:avant-retrait" && [ "$(image_id "$PROJET-$g:avant-retrait")" = "$id" ] || stop "étiquette avant-retrait de $g"
      etat_pose "img_${g}_avant" "$id" || stop "état impossible à écrire"
    done
    etat_pose compose "$COMPOSE_FILE" && etat_pose compose_api "$COPIES" || stop "état impossible à écrire"
    etat_pose sauvegarde fait || stop "état impossible à écrire"
    echo "GESTE 1 FAIT : bases (restauration prouvée), jwt-keys.tar et upstreams.conf dans $D (0600) ; images étiquetées avant-retrait. Rien n'a changé."
    consigne
    ;;
  # ---------------------------------------------------------------- geste 2
  gateway)
    NOUVELLE="$PROJET-gateway:retrait-$COURT"
    APRES=$(image_id "$NOUVELLE") && [ -n "$APRES" ] || stop "image de gateway non préparée"
    # Jeton de recette AVANT tout changement : sans lui, le 404 exact ne peut pas être contrôlé.
    jeton_recette || stop "jeton de recette indisponible (trousseau, RECETTE_EMAIL)"
    [ "${DRY:-0}" != 1 ] || { echo "DRY : portes vertes, rien n'est changé"; exit 0; }
    AUTRES=$(autres gateway) || stop "autres conteneurs illisibles"
    sauver_journal gateway avant || stop "journal de gateway non sauvegardé"
    T0=$(maintenant)
    commence gateway
    poser_amont API_GATEWAY_UPSTREAM=legacy || rouge "legacy non posé"
    hors git -C "$CHECKOUT" checkout -q --detach "$COMMIT" || rouge "changement de commit refusé par git"
    borne "$BORNE" docker tag "$APRES" "$PROJET-gateway:latest" || rouge "étiquette latest"
    seul_touche gateway || rouge "recréation refusée"
    dcp up -d --no-deps --no-build gateway || rouge "recréation de la gateway"
    panne gateway
    attendre_sain gateway || rouge "gateway non saine"
    [ "$(id_de gateway)" = "$APRES" ] || rouge "gateway n'a pas l'image préparée"
    T1=$(maintenant)
    poser_amont API_GATEWAY_UPSTREAM=gateway:8080 || rouge "gateway:8080 non posé"
    r=$(api -w ' %{http_code}' "$BASE/api/retrait-route-inconnue") || rouge "route inconnue sans réponse"
    [ "$r" = '{"error":"Ressource introuvable."} 404' ] || rouge "route inconnue : réponse différente du 404 attendu (${r##* })"
    echo "route inconnue : 404 exact"
    communs "$T1" || rouge "contrôles communs"
    g=$(borne "$BORNE_LOGS" docker logs --since "$T1" "$(cont gateway)" 2>&1) || rouge "journal de la gateway illisible"
    [ "$(grep -cE ' GET /api/health 200 ' <<< "$g")" -ge 1 ] || rouge "/api/health n'est pas compté par la gateway"
    [ "$(autres gateway)" = "$AUTRES" ] || rouge "un autre conteneur a changé ou est illisible"
    termine gateway
    avis_env
    echo "GESTE 2 FAIT (depuis $T0) : gateway à $COURT, checkout avancé. Retour : go-retrait.sh retour gateway"
    consigne
    ;;
  # ---------------------------------------------------------------- geste 3
  web)
    NOUVELLE="$PROJET-web:retrait-$COURT"
    APRES=$(image_id "$NOUVELLE") && [ -n "$APRES" ] || stop "image de web non préparée"
    V=$(volume_de web /etc/nginx/taskora-upstreams) && [ -n "$V" ] || stop "volume des amonts introuvable"
    n=$(borne "$BORNE_LOGS" docker run --rm --network none -v "$V:/etc/nginx/taskora-upstreams:ro" --entrypoint taskora-upstream "$NOUVELLE" show 2> /dev/null) || n=""
    [ "$n" = "$A" ] || stop "la nouvelle image ne lit pas les mêmes amonts"
    borne "$BORNE_LOGS" docker run --rm --network none -v "$V:/etc/nginx/taskora-upstreams:ro" --entrypoint nginx "$NOUVELLE" -t -q > "$D/nginx-t-$COURT.log" 2>&1 ||
      stop "configuration nginx refusée par la nouvelle image (journal : $D/nginx-t-$COURT.log)"
    echo "ATTENTION : personne ne doit importer ni téléverser pendant la recréation de web."
    [ "${DRY:-0}" != 1 ] || { echo "DRY : portes vertes, rien n'est changé"; exit 0; }
    AUTRES=$(autres web) || stop "autres conteneurs illisibles"
    F=$(fichier_amonts | cksum) || stop "fichier d'amonts illisible"
    sauver_journal web avant || stop "journal de web non sauvegardé"
    : > "$D/sonde-page.log"
    sonder() {
      while kill -0 $$ 2> /dev/null; do
        c=$(curl -s -m 1 -o /dev/null -w '%{http_code}' "$BASE/api/health")
        perl -MTime::HiRes=time -e 'printf "%.3f %s\n", time, $ARGV[0]' "$c"
        sleep 0.1
      done > "$D/sonde-page.log"
    }
    sonder &
    SONDES_M="$!"
    commence web
    borne "$BORNE" docker tag "$APRES" "$PROJET-web:latest" || rouge "étiquette latest"
    seul_touche web || rouge "recréation refusée"
    dcp up -d --no-deps --no-build web || rouge "recréation de web"
    panne web
    web_sert || rouge "web ne sert pas"
    T1=$(maintenant)
    [ "$(id_de web)" = "$APRES" ] || rouge "web n'a pas l'image préparée"
    [ "$(fichier_amonts | cksum)" = "$F" ] || rouge "le fichier d'amonts a changé"
    echo "fichier d'amonts identique à l'octet près"
    sleep "$OBSERVATION"
    communs "$T1" || rouge "contrôles communs"
    [ "$(autres web)" = "$AUTRES" ] || rouge "un autre conteneur a changé ou est illisible"
    sondes_arret
    awk 'NF == 2 { if ($2 != "200") { if (!debut) debut = $1; fin = 0; n++ } else { if (debut && !fin) fin = $1; t++ } }
      END { if (!t) exit 1; if (debut && !fin) exit 1; printf "coupure mesurée : %.1f s (%d requêtes sans 200)\n", (debut ? fin - debut : 0), n }' "$D/sonde-page.log" ||
      rouge "coupure non mesurable"
    etat_pose t3 "$(maintenant)" || rouge "état"
    termine web
    echo "GESTE 3 FAIT : web à $COURT. Faire l'essai à l'écran. Retour : go-retrait.sh retour web"
    consigne
    ;;
  # ---------------------------------------------------------------- geste 4
  arret-api)
    adresses_internes || stop "adresses internes à corriger avant d'arrêter api"
    T3=$(etat_lit t3)
    [ -n "$T3" ] || stop "heure du geste 3 absente"
    w=$(borne "$BORNE_LOGS" docker logs --since "$T3" "$(cont web)" 2>&1) || stop "journal de web illisible"
    [ "$(grep -cE 'upstream=[^ ]*api:80|upstream: "http://api' <<< "$w")" = 0 ] || stop "web a encore appelé api depuis le geste 3"
    # api ne tient pas de journal d'accès : on regarde son journal d'erreurs ET les connexions reçues d'ailleurs.
    j=$(borne "$BORNE_LOGS" docker logs --since "$T3" "$(cont api)" 2>&1) || stop "journal d'api illisible"
    [ "$(grep -cE '"channel":"request"|"channel":"app"|Uncaught' <<< "$j")" = 0 ] || stop "le journal d'api porte des requêtes depuis le geste 3"
    fin=$((SECONDS + OBSERVATION))
    while :; do
      t=$(borne "$BORNE" docker exec "$(cont api)" cat /proc/net/tcp /proc/net/tcp6) || stop "connexions d'api illisibles"
      n=$(awk '$1 == "sl" { e++; next }
        ($4 == "01" || $4 == "06") { split($2, l, ":"); split($3, r, ":")
          if (l[2] == "0050" && r[1] != "0100007F" && r[1] !~ /^0+1000000$/ && r[1] !~ /FFFF00000100007F$/) n++ }
        END { if (!e) exit 1; print n + 0 }' <<< "$t") || stop "connexions d'api illisibles"
      [ "$n" = 0 ] || stop "api reçoit encore des connexions d'un autre conteneur ($n)"
      [ "$SECONDS" -lt "$fin" ] || break
      sleep 5
    done
    echo "api : aucune requête d'un autre conteneur pendant $OBSERVATION s"
    f=$(dbq 'select (select count(*) from board.outbox_message where status<>"DELIVERED" and destination like "symfony%")+(select count(*) from identity.outbox_message where status<>"DELIVERED" and destination="symfony-users")') || stop "outbox illisible"
    [[ "$f" =~ ^[0-9]+$ ]] || stop "outbox illisible"
    [ "$f" = 0 ] || echo "outbox : $f message(s) encore destinés à Symfony (information, traités au geste 6)"
    [ "${DRY:-0}" != 1 ] || { echo "DRY : portes vertes, rien n'est changé"; exit 0; }
    AUTRES=$(autres api) || stop "autres conteneurs illisibles"
    T0=$(maintenant)
    commence arret-api
    borne "$BORNE_UP" docker stop "$(cont api)" > /dev/null || rouge "arrêt d'api"
    panne arret-api
    case "$(sante_de api)" in "false "*) ;; *) rouge "api n'est pas arrêté" ;; esac
    sleep "$OBSERVATION"
    communs "$T0" || rouge "contrôles communs"
    [ "$(autres api)" = "$AUTRES" ] || rouge "un autre conteneur a changé ou est illisible"
    termine arret-api
    echo "GESTE 4 FAIT : api arrêté, conteneur gardé. Faire la recette complète à l'écran. Retour : go-retrait.sh retour arret-api"
    consigne
    ;;
  # ---------------------------------------------------------------- geste 5
  supprime-api)
    case "$(sante_de api)" in "false "*) ;; *) stop "api n'est pas arrêté" ;; esac
    retour_api_possible || stop "retour impossible : api n'est pas supprimé"
    # Ce qui diffère déjà de la configuration avant le geste n'en est pas un effet : seul le neuf sera rouge.
    DEJA=$(recrees_simules) || stop "simulation de « up -d » en échec ou illisible : api n'est pas supprimé"
    [ -z "$DEJA" ] ||
      echo "déjà différents avant le geste, non touchés : ${DEJA//$'\n'/ } ; ils seraient recréés par un futur docker compose up -d (données gardées sur leur volume)"
    [ "${DRY:-0}" != 1 ] || { echo "DRY : portes vertes, rien n'est changé"; exit 0; }
    AUTRES=$(autres api) || stop "autres conteneurs illisibles"
    VOLS=$(volumes) && [ -n "$VOLS" ] || stop "liste des volumes illisible"
    sauver_journal api avant || echo "journal d'api vide : rien à sauvegarder"
    T0=$(maintenant)
    commence supprime-api
    borne "$BORNE_UP" docker rm "$(cont api)" > /dev/null || rouge "suppression d'api"
    panne supprime-api
    r=$(recrees_simules) || rouge "simulation de « up -d » en échec ou illisible"
    n=$(comm -13 <(printf '%s\n' "$DEJA") <(printf '%s\n' "$r") | tr '\n' ' ') || rouge "comparaison des simulations impossible"
    [ -z "${n// /}" ] || rouge "un « up -d » recréerait : $n"
    if [ -z "$r" ]; then echo "« up -d » (simulé) : aucune recréation"
    else echo "« up -d » (simulé) : aucune nouvelle recréation"; fi
    [ "$(volumes)" = "$VOLS" ] || rouge "la liste des volumes a changé"
    echo "volumes identiques"
    sleep 5
    communs "$T0" || rouge "contrôles communs"
    [ "$(autres api)" = "$AUTRES" ] || rouge "un autre conteneur a changé ou est illisible"
    termine supprime-api
    echo "GESTE 5 FAIT : conteneur d'api supprimé, image gardée. Retour : go-retrait.sh retour supprime-api"
    consigne
    ;;
esac
