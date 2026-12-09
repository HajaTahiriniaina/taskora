#!/bin/sh
# Régénère l'oracle PHP de la tranche T0 d'attachment-service (attachment-migration.md §12) :
#   t0-*.json (sorties de O1 à O14), t0-corpus.json (description du corpus) et ../corpus/* (fichiers synthétiques).
#
# Lancé par BackTesteur en local seulement, sous le verrou Docker partagé ; la CI ne relance jamais PHP (backend.md
# AT2) : les tests lisent les fichiers versionnés, et attachment-compat ne recalcule que les sha256 des sources.
#
# Conteneur jetable de l'image `api` (défaut taskora-api:latest, ou ORACLE_IMAGE), SEULEMENT LUE :
#   --network none --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges --user 65534:65534,
#   AUCUNE variable d'environnement (ni -e ni --env-file), AUCUNE base, aucun volume de pile ; seuls ce dossier
#   (lecture seule) et un dossier de sortie temporaire sont montés.
#
# Garde des sources (avant toute génération) : sha256 des fichiers ci-dessous dans l'image, comparés à backend/ du
# dépôt. Un écart arrête le script (code 1) : construire alors une image depuis backend/ du dépôt
# (docker build -t taskora-att-t0-oracle-api:local backend/, sous le verrou) et relancer avec ORACLE_IMAGE.
#
# Usage : sh generate.sh            (ORACLE_TMP : dossier temporaire de sortie, défaut mktemp -d)
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../../../../../.." && pwd)
CORPUS="$HERE/../corpus"
IMAGE=${ORACLE_IMAGE:-taskora-api:latest}
SOURCES="src/Service/Uploads.php src/Entity/Attachment.php src/Service/DocumentPreview.php src/Service/Presenter.php
src/Repository/AttachmentRepository.php src/Controller/AttachmentController.php src/Controller/ApiController.php
src/Controller/UploadController.php src/Storage/S3FileStorage.php src/Storage/LocalFileStorage.php
src/Storage/StorageFactory.php composer.lock"
RUN="docker run --rm --network none --read-only --tmpfs /tmp:size=64m --cap-drop ALL --security-opt no-new-privileges --user 65534:65534"

for f in $SOURCES; do
  host=$(shasum -a 256 "$REPO/backend/$f" | cut -d' ' -f1)
  image=$($RUN --entrypoint sha256sum "$IMAGE" "/app/$f" | cut -d' ' -f1)
  if [ "$host" != "$image" ]; then
    echo "$f : image $image, dépôt $host — l'image $IMAGE ne correspond pas à backend/ (garde des sources)" >&2
    exit 1
  fi
done

ID=$(docker image inspect --format '{{.Id}}' "$IMAGE")
OUT=${ORACLE_TMP:-$(mktemp -d)}
mkdir -p "$OUT"
chmod 0777 "$OUT"

$RUN --entrypoint php -v "$HERE":/oracle:ro -v "$OUT":/out "$IMAGE" \
  /oracle/t0-oracle.php /oracle/t0-cases.json /out "$ID" \
  services/attachment-service/src/test/resources/php-oracle/generate.sh

for f in "$OUT"/t0-*.json; do
  cp "$f" "$HERE/$(basename "$f")"
done
rm -rf "$CORPUS"
mkdir -p "$CORPUS"
cp "$OUT"/corpus/* "$CORPUS/"
rm -rf "$OUT"
echo "oracle T0 régénéré depuis $IMAGE ($ID)"
