#!/bin/sh
# Regenere t3-values.json et t3-options.json (oracle PHP de la tranche T3, ordre de travail T3 §2 point 3, B-ADR-15).
#
# Lance par BackTesteur en local seulement ; la CI ne relance jamais PHP (backend.md §B9 point 6) : les tests lisent
# les fichiers JSON versionnes.
#
# Conteneur jetable de l'image `api` locale (taskora-api:latest), `--network none`, AUCUNE variable d'environnement
# (ni -e ni --env-file), AUCUNE base : seul ce repertoire est monte, en lecture seule. Le script PHP execute le vrai
# code de Symfony present dans l'image (/app/src) et le vrai type `json` de Doctrine DBAL (/app/vendor).
#
# Controle prealable : les sources Symfony de l'image (CardController, CustomFieldController, ApiController,
# Entity/CustomField, Entity/Board) doivent etre identiques octet pour octet a celles de backend/src ; sinon sortie 1
# (l'image ne correspond pas au depot : la reconstruire n'est pas du ressort de ce script).
#
# Usage : sh generate.sh
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../../../../../.." && pwd)
IMAGE=taskora-api:latest
SOURCES="Controller/CardController.php Controller/CustomFieldController.php Controller/ApiController.php Entity/CustomField.php Entity/Board.php"

for f in $SOURCES; do
  host=$(shasum -a 256 "$REPO/backend/src/$f" | cut -d' ' -f1)
  image=$(docker run --rm --network none --entrypoint sha256sum "$IMAGE" "/app/src/$f" | cut -d' ' -f1)
  if [ "$host" != "$image" ]; then
    echo "src/$f : image $image, depot $host — l'image $IMAGE ne correspond pas a backend/src" >&2
    exit 1
  fi
done

ID=$(docker image inspect --format '{{.Id}}' "$IMAGE")

for mode in values options; do
  docker run --rm --network none --entrypoint php -v "$HERE":/oracle:ro "$IMAGE" \
    /oracle/t3-oracle.php /oracle/t3-corpus.json "$mode" "$ID" > "$HERE/t3-$mode.json.tmp"
  mv "$HERE/t3-$mode.json.tmp" "$HERE/t3-$mode.json"
done
echo "t3-values.json et t3-options.json regeneres depuis $IMAGE ($ID)"
