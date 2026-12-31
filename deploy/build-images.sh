#!/usr/bin/env bash
# Images de production, liste unique : publication (publish-images.yml) et pile jetable de la CI.
# Usage : build-images.sh --list
#         build-images.sh [--verify] <préfixe> <sha> [nom…]
# Sans --verify : construit <préfixe>-<nom>:<sha> (rien n'est poussé). Avec : contrôle qu'aucune image ne
# porte de fichier de secrets ni de variable de secret (SC-PROD-301).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
IMAGES="web identity board attachment notification import gateway init db-schema"

if [ "${1:-}" = --list ]; then
  for name in $IMAGES; do echo "$name"; done
  exit 0
fi
verify=""
if [ "${1:-}" = --verify ]; then
  verify=oui
  shift
fi
prefix="${1:?préfixe d images}"
sha="${2:?SHA}"
shift 2
[[ "$sha" =~ ^[0-9a-f]{40}$ ]] || { echo "SHA complet attendu" >&2; exit 2; }
names="${*:-$IMAGES}"

for name in $names; do
  case " $IMAGES " in *" $name "*) ;; *) echo "image inconnue : $name" >&2; exit 2 ;; esac
  image="$prefix-$name:$sha"
  if [ -n "$verify" ]; then
    env_names="$(docker image inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$image" | sed 's/=.*//')"
    leaked="$(grep -E 'PASSWORD|PASSPHRASE|SECRET|TOKEN|ACCESS_KEY' <<< "$env_names" || true)"
    [ -z "$leaked" ] || { echo "::error::$name : variable de secret dans l'image : $leaked" >&2; exit 1; }
    found="$(docker run --rm --network none --user 0 --entrypoint sh "$image" -c \
      'find / -xdev -type f \( -name .env -o -name ".env.*" -o -name legal.json -o -name private.pem -o -name "id_rsa*" \) 2>/dev/null; echo FIN')"
    [ "$found" = FIN ] || { echo "::error::$name : fichiers à ne pas embarquer : $found" >&2; exit 1; }
    echo "OK : $name sans secret"
    continue
  fi
  case "$name" in
    web) context=frontend dockerfile=frontend/Dockerfile ;;
    init) context=docker/attachment-init dockerfile=docker/attachment-init/Dockerfile ;;
    gateway) context=services dockerfile=services/gateway/Dockerfile ;;
    db-schema) context=docker/mariadb dockerfile=docker/mariadb/schema/Dockerfile ;;
    *) context=services dockerfile="services/$name-service/Dockerfile" ;;
  esac
  docker build -f "$ROOT/$dockerfile" -t "$image" \
    --build-arg "MAVEN_MIRROR_URL=${MAVEN_MIRROR_URL:-}" \
    --build-arg "SOURCE_REVISION=$sha" \
    --label "org.opencontainers.image.revision=$sha" \
    --label "org.opencontainers.image.source=${TASKORA_SOURCE_URL:-}" \
    "$ROOT/$context"
done
