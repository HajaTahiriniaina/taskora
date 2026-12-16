#!/usr/bin/env bash
# Test du journal de l'écoute publique (mesure M12) : chaque requête sur l'écoute 80 est journalisée avec
# rt=<$request_time> en dernier champ, et ni l'en-tête Authorization ni X-Internal-Secret n'y figurent.
# Usage : nginx-public-log.sh <image web> [préfixe de la ressource jetable]
# Conteneur et volume jetables, supprimés à la fin ; aucune pile compose, aucun réseau.
set -euo pipefail

IMAGE="${1:?usage : $0 <image web> [préfixe]}"
PREFIX="${2:-taskora-public-log-test}-$$"
fail() {
  echo "ÉCHEC : $*" >&2
  exit 1
}
cleanup() {
  docker rm -f "$PREFIX" > /dev/null 2>&1 || true
  docker volume rm -f "$PREFIX-v" > /dev/null 2>&1 || true
}
trap cleanup EXIT

docker volume create "$PREFIX-v" > /dev/null
docker run -d --name "$PREFIX" --network none --add-host api:127.0.0.1 \
  -v "$PREFIX-v":/etc/nginx/taskora-upstreams "$IMAGE" > /dev/null
for _ in $(seq 1 50); do
  docker exec "$PREFIX" wget -q -O /dev/null http://127.0.0.1/ 2> /dev/null && break
  sleep 0.2
done
docker exec "$PREFIX" wget -q -O /dev/null \
  --header 'Authorization: Bearer secret-jeton-de-test' \
  --header 'X-Internal-Secret: secret-interne-de-test' http://127.0.0.1/marqueur-journal || true
sleep 1
logs="$(docker logs "$PREFIX" 2>&1)"
line="$(grep '/marqueur-journal' <<< "$logs" | head -n 1)"
[ -n "$line" ] || fail "aucune ligne de journal pour la requête de test"
grep -Eq ' rt=[0-9]+\.[0-9]{3}$' <<< "$line" || fail "« rt=<secondes> » absent en fin de ligne : $line"
if grep -q 'secret-' <<< "$logs"; then fail "un secret figure dans les journaux"; fi
echo "OK : journal de l'écoute 80 avec rt=\$request_time, sans secret : $line"
