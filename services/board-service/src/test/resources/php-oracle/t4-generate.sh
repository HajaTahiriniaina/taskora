#!/bin/sh
# Regenere t4-comments.json (oracle PHP de la tranche T4, ordre de travail T4 §2 point 3, B-ADR-16 point 10).
#
# Lance par BackTesteur en local seulement, SOUS LE VERROU DOCKER de l'ordre de travail (§1.2) ; la CI ne relance
# jamais PHP (backend.md §B10 point 9) : les tests lisent le fichier JSON versionne, jamais edite a la main.
#
# Conteneur jetable de l'image `api` locale (taskora-api:latest), `--network none`, AUCUNE variable d'environnement
# (ni -e ni --env-file), AUCUNE base : seul ce repertoire est monte, en lecture seule. t4-oracle.php execute le vrai
# code de Symfony present dans l'image (/app/src, /app/config, /app/vendor).
#
# Controle prealable : les sources Symfony de l'image doivent etre identiques octet pour octet a celles du depot
# (backend/src, backend/config) ; sinon sortie 1 (l'image ne correspond pas au depot : la reconstruire n'est pas du
# ressort de ce script).
#
# Usage : sh t4-generate.sh
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../../../../../.." && pwd)
IMAGE=taskora-api:latest
SOURCES="src/Controller/CardController.php src/Controller/ApiController.php src/Service/CommentAttachments.php
src/Service/Uploads.php src/Service/RichText.php src/Service/Notifier.php src/Service/ActivityLogger.php
src/Repository/AttachmentRepository.php src/Entity/Comment.php src/Entity/Attachment.php
config/packages/html_sanitizer.yaml"

for f in $SOURCES; do
  host=$(shasum -a 256 "$REPO/backend/$f" | cut -d' ' -f1)
  image=$(docker run --rm --network none --entrypoint sha256sum "$IMAGE" "/app/$f" | cut -d' ' -f1)
  if [ "$host" != "$image" ]; then
    echo "$f : image $image, depot $host — l'image $IMAGE ne correspond pas a backend/" >&2
    exit 1
  fi
done

ID=$(docker image inspect --format '{{.Id}}' "$IMAGE")

docker run --rm --network none --entrypoint php -v "$HERE":/oracle:ro "$IMAGE" \
  -d memory_limit=1G /oracle/t4-oracle.php /oracle/t4-corpus.json "$ID" > "$HERE/t4-comments.json.tmp"
mv "$HERE/t4-comments.json.tmp" "$HERE/t4-comments.json"
echo "t4-comments.json regenere depuis $IMAGE ($ID)"
