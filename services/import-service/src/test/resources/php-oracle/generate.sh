#!/bin/sh
# Régénère l'oracle PHP de la tranche T0 d'import-service (backend-hexagonal.md I-ADR-8, liste FERMÉE) :
#   t0-norm.json, t0-colors.json, t0-date-from-id.json, t0-history.json, t0-links.json, t0-file-url.json,
#   t0-credentials.json, t0-import.json (projection de l'import complet : fixture de référence de SC-IMPORT-001,
#   cas de SC-IMPORT-029 et cas limites), à partir de t0-cases.json et des exports du dossier exports/.
#
# Lancé par BackTesteur en local seulement, sous le verrou Docker partagé ; la CI ne relance JAMAIS PHP : les tests
# lisent les fichiers versionnés, et import-compat ne recalcule que les sha256 des sources (garde ci-dessous).
#
# Image jetable (défaut taskora-import-t0-oracle-api:local, ou ORACLE_IMAGE), construite depuis backend/ du dépôt puis
# supprimée après génération (le verrou est un répertoire créé par mkdir, voir docs/specs/phase-3-board-workorder-t5.md §1.2) :
#   L=<dossier>/docker-build.lock; until mkdir "$L" 2>/dev/null; do sleep 30; done; trap 'rmdir "$L"' EXIT
#   docker build -t taskora-import-t0-oracle-api:local backend/ && sh generate.sh ; docker rmi taskora-import-t0-oracle-api:local
#
# Conteneur : --network none --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges --user 65534:65534,
# AUCUNE variable d'environnement (ni -e ni --env-file), AUCUN volume de pile, AUCUNE base de pile : seuls ce dossier
# (lecture seule) et un dossier de sortie temporaire sont montés ; l'import tourne sur SQLite dans /tmp du conteneur.
#
# Garde des sources (avant toute génération) : sha256 des fichiers ci-dessous dans l'image, comparés à backend/ du
# dépôt. Un écart arrête le script (code 1).
#
# Usage : sh generate.sh            (ORACLE_TMP : dossier temporaire de sortie, défaut mktemp -d)
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../../../../../.." && pwd)
IMAGE=${ORACLE_IMAGE:-taskora-import-t0-oracle-api:local}
SOURCES="src/Service/TrelloImporter.php src/Service/TrelloFileTransfer.php src/Controller/ImportController.php
src/Entity/TrelloImportFile.php src/Service/ActivityLogger.php composer.lock"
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
  /oracle/t0-oracle.php /oracle /out "$ID" \
  services/import-service/src/test/resources/php-oracle/generate.sh

for f in norm colors date-from-id history links file-url credentials import; do
  cp "$OUT/t0-$f.json" "$HERE/t0-$f.json"
done
rm -rf "$OUT"
echo "oracle T0 régénéré depuis $IMAGE ($ID)"
