#!/bin/bash
# Construit les images du déploiement commun à partir d'un commit, étiquetées « dc-<commit> », SANS rien
# recréer : aucun conteneur, aucune étiquette « latest », aucun checkout n'est touché. Reprenable : une image
# déjà construite pour ce commit n'est pas refaite. A lancer par l'utilisateur : bash dc-construire.sh <commit>
# (réseau requis ; le Mac peut rester en service).
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
SRC=$(cd "$OPS/../../.." && pwd)
export D="${D_DC:-$HOME/taskora-backups/deploiement-commun}"
stop() { echo "ARRET : $* (aucun conteneur touché)"; exit 1; }
[ "$#" = 1 ] || stop "usage : dc-construire.sh <commit>"
# shellcheck source=session.sh
. "$OPS/session.sh" || stop "session.sh"
# shellcheck source=commun-dc.sh
. "$OPS/commun-dc.sh" || stop "commun-dc.sh"

COMMIT=$(git -C "$SRC" rev-parse --verify -q "$1^{commit}") || stop "commit « $1 » inconnu de $SRC : git -C $SRC fetch origin"
COURT=${COMMIT:0:12}
if [ "$PROJET" = taskora ]; then
  git -C "$SRC" fetch -q origin main || stop "git fetch"
  git -C "$SRC" merge-base --is-ancestor "$COMMIT" origin/main || stop "le commit $COURT n'est pas dans origin/main"
fi
git -C "$CHECKOUT" cat-file -e "$COMMIT^{commit}" 2> /dev/null || stop "commit absent de $CHECKOUT : git -C $CHECKOUT fetch origin"
libre=$(df -g /System/Volumes/Data | awk 'NR==2{print $4}')
[ "${libre:-0}" -ge 15 ] || stop "moins de 15 Gio libres (${libre:-?} Gio)"
# Changer la mémoire redémarre Docker, à déclarer ensuite (REDEMARRAGE_VOULU) : à faire AVANT de construire.
memoire() {
  local m
  m=$(docker info --format '{{.MemTotal}}' 2> /dev/null) || m=0
  m=$((m / 1048576))
  [ "$m" -ge 9472 ] ||
    echo "ATTENTION : mémoire de Docker $m Mio ; le déploiement avec import en exige 9472 (allouer 10 Gio), sans import 7168. L'augmenter AVANT de construire."
}
memoire

source_dir="$D/src-$COURT"
if [ ! -f "$source_dir/.complet" ]; then
  mkdir -p "$source_dir" && chmod 700 "$D" "$source_dir" || stop "dossier des sources"
  git -C "$SRC" archive "$COMMIT" backend frontend services docker | tar -x -C "$source_dir" || stop "extraction du commit"
  : > "$source_dir/.complet"
fi

construite() { [ "$(docker image inspect "$PROJET-$1:dc-$COURT" --format '{{index .Config.Labels "taskora.commit"}}' 2> /dev/null)" = "$COMMIT" ]; }
for s in $DC_IMAGES; do
  if construite "$s"; then echo "$s : déjà construite pour $COURT"; continue; fi
  case "$s" in
    api) contexte="$source_dir/backend" fichier="$source_dir/backend/Dockerfile" ;;
    web) contexte="$source_dir/frontend" fichier="$source_dir/frontend/Dockerfile" ;;
    jwt-public | uploads-acl) contexte="$source_dir/docker/attachment-init" fichier="$source_dir/docker/attachment-init/Dockerfile" ;;
    *) contexte="$source_dir/services" fichier="$source_dir/services/$s-service/Dockerfile" ;;
  esac
  echo "$s : construction..."
  debut=$SECONDS
  # SOURCE_REVISION et l'étiquette OCI : porte de go-attachment-t4.sh (A-ATT-27).
  docker build --build-arg MAVEN_MIRROR_URL="${MAVEN_MIRROR_URL:-}" --build-arg SOURCE_REVISION="$COMMIT" \
    --label "taskora.commit=$COMMIT" --label "org.opencontainers.image.revision=$COMMIT" \
    -f "$fichier" -t "$PROJET-$s:dc-$COURT" "$contexte" > "$D/build-$COURT-$s.log" 2>&1 || {
    tail -20 "$D/build-$COURT-$s.log"
    stop "construction de $s en échec (journal : $D/build-$COURT-$s.log) ; relancer reprend ici"
  }
  construite "$s" || stop "image $PROJET-$s:dc-$COURT absente après construction"
  echo "$s : construite en $((SECONDS - debut)) s"
done
# I-ADR-11 : la limite de 1024 Mio de board ne vaut qu'avec le tas à 60 %.
e=$(docker image inspect "$PROJET-board:dc-$COURT" --format '{{range .Config.Env}}{{println .}}{{end}}') || stop "image de board illisible"
grep -qE '^JAVA_TOOL_OPTIONS=.*-XX:MaxRAMPercentage=60( |$)' <<< "$e" || stop "l'image de board de ce commit n'a pas le tas à 60 %"
memoire
echo "IMAGES CONSTRUITES pour $COURT, rien n'est recréé. Suite : bash $OPS/dc-precontrole.sh $COURT <s3|local> <avec-import|sans-import>"
