#!/bin/sh
# Régénère l'oracle PHP de la tranche T0 de notification-service (notification-migration.md §4, liste FERMÉE O1 à O6) :
#   t0-endpoint.json (O1), t0-subscription.json (O2), t0-payload.json (O3), t0-presenter.json (O4),
#   t0-hash.json (O5), t0-webpush.json (O6), à partir des entrées de t0-cases.json.
#
# Lancé par BackTesteur en local seulement, sous le verrou Docker partagé ; la CI ne relance jamais PHP : les tests
# lisent les fichiers versionnés, et notification-compat ne recalcule que les sha256 des sources.
#
# Conteneur jetable de l'image `api` (défaut taskora-api:latest, ou ORACLE_IMAGE), SEULEMENT LUE :
#   --network none --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges --user 65534:65534,
#   AUCUNE variable d'environnement (ni -e ni --env-file), AUCUNE base, aucun volume de pile ; seuls ce dossier
#   (lecture seule) et un dossier de sortie temporaire sont montés. Les paires VAPID et « navigateur » d'O6 sont
#   générées dans le conteneur : aucune clé réelle, aucun envoi (flush() n'est jamais appelé).
#
# Garde des sources (avant toute génération) : sha256 des fichiers ci-dessous dans l'image, comparés à backend/ du
# dépôt. Un écart arrête le script (code 1) : construire alors une image depuis backend/ du dépôt
# (docker build -t taskora-notif-t0-oracle-api:local backend/, sous le verrou) et relancer avec ORACLE_IMAGE.
#
# Usage : sh generate.sh            (ORACLE_TMP : dossier temporaire de sortie, défaut mktemp -d)
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../../../../../.." && pwd)
IMAGE=${ORACLE_IMAGE:-taskora-api:latest}
SOURCES="src/Service/Notifier.php src/Service/PushSender.php src/Controller/PushController.php
src/Controller/NotificationController.php src/Controller/InternalNotificationController.php src/Service/Presenter.php
src/Controller/ApiController.php src/Entity/Notification.php src/Entity/PushSubscription.php src/Entity/User.php
src/Entity/Board.php src/Entity/Card.php composer.lock"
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
  services/notification-service/src/test/resources/php-oracle/generate.sh

for f in endpoint subscription payload presenter hash webpush; do
  cp "$OUT/t0-$f.json" "$HERE/t0-$f.json"
done
rm -rf "$OUT"
echo "oracle T0 régénéré depuis $IMAGE ($ID)"
