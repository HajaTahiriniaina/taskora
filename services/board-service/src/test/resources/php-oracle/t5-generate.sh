#!/bin/sh
# Regenere t5-threshold.json (oracle PHP de la tranche T5, ordre de travail T5 §2 point 4, B-ADR-17 point 9).
#
# Lance par BackTesteur en local seulement, SOUS LE VERROU DOCKER de l'ordre de travail (§1.2) ; la CI ne relance
# jamais PHP : les tests lisent le fichier JSON versionne, jamais edite a la main.
#
# Conteneur jetable de l'image `api` locale (taskora-api:latest, ou ORACLE_IMAGE), `--network none`, AUCUNE variable
# d'environnement (ni -e ni --env-file), AUCUNE base : seul ce repertoire est monte, en lecture seule. t5-oracle.php
# execute le vrai code de Symfony et de Doctrine present dans l'image (/app/src, /app/vendor), avec le
# date.timezone de l'image (Europe/Paris, backend/docker/php.ini).
#
# Controle prealable : les sources de l'image doivent etre identiques octet pour octet a celles du depot ; sinon
# sortie 1 (l'image ne correspond pas au depot : la reconstruire n'est pas du ressort de ce script).
#
# Usage : sh t5-generate.sh
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
REPO=${REPO:-$(cd "$HERE/../../../../../.." && pwd)}
IMAGE=${ORACLE_IMAGE:-taskora-api:latest}
SOURCES="src/Service/Trash.php src/Command/TrashPurgeCommand.php src/Controller/TrashController.php
src/Entity/Board.php src/Entity/BoardList.php src/Entity/Card.php composer.lock docker/php.ini"
RUN="docker run --rm --network none --read-only --tmpfs /tmp:size=16m --cap-drop ALL --security-opt no-new-privileges --user 65534:65534"

for f in $SOURCES; do
  host=$(shasum -a 256 "$REPO/backend/$f" | cut -d' ' -f1)
  case "$f" in
    docker/php.ini) inimg=/usr/local/etc/php/conf.d/zz-taskora.ini ;;
    *) inimg="/app/$f" ;;
  esac
  image=$($RUN --entrypoint sha256sum "$IMAGE" "$inimg" | cut -d' ' -f1)
  if [ "$host" != "$image" ]; then
    echo "$f : image $image, depot $host — l'image $IMAGE ne correspond pas a backend/" >&2
    exit 1
  fi
done

ID=$(docker image inspect --format '{{.Id}}' "$IMAGE")

$RUN --entrypoint php -v "$HERE":/oracle:ro "$IMAGE" \
  /oracle/t5-oracle.php /oracle/t5-cases.json "$ID" > "$HERE/t5-threshold.json.tmp"
mv "$HERE/t5-threshold.json.tmp" "$HERE/t5-threshold.json"
echo "t5-threshold.json regenere depuis $IMAGE ($ID)"
