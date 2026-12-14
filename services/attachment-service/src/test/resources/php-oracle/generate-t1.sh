#!/bin/sh
# Régénère l'oracle PHP de la tranche T1 d'attachment-service (attachment-migration.md §12.5) :
#   t1-*.json (sorties de O15, O17, O18, O19, et O20 par t1-oracle-json.php). Les sorties de T0 (generate.sh) et le corpus ne sont PAS régénérés.
#
# Lancé par BackTesteur en local seulement, sous le verrou Docker partagé ; la CI ne relance jamais PHP.
# Méthode identique à generate.sh : conteneur jetable de l'image `api` (défaut taskora-api:latest, ou ORACLE_IMAGE),
# SEULEMENT LUE : --network none --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges
# --user 65534:65534, AUCUNE variable d'environnement, AUCUNE base, seuls ce dossier (lecture seule) et un dossier de
# sortie temporaire sont montés. Garde des sources (sha256 dans l'image comparés à backend/) avant toute génération.
#
# Usage : sh generate-t1.sh        (ORACLE_TMP : dossier temporaire de sortie, défaut mktemp -d)
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../../../../../.." && pwd)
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
  /oracle/t1-oracle.php /oracle/t1-cases.json /out "$ID" \
  services/attachment-service/src/test/resources/php-oracle/generate-t1.sh

$RUN --entrypoint php -v "$HERE":/oracle:ro "$IMAGE" \
  /oracle/t1-oracle-json.php /oracle/t1-json-cases.json "$ID" \
  services/attachment-service/src/test/resources/php-oracle/generate-t1.sh >"$OUT/t1-json-response.json"

for f in "$OUT"/t1-*.json; do
  cp "$f" "$HERE/$(basename "$f")"
done
rm -rf "$OUT"
echo "oracle T1 régénéré depuis $IMAGE ($ID)"
