#!/bin/sh
# Regenere corpus.json (sorties attendues de Symfony) a partir de inputs.json et html_sanitizer.yaml.
#
# Conteneurs jetables (`docker run --rm`), aucun secret, aucune base :
#   1. composer:2 installe symfony/html-sanitizer 8.1.12 (version du composer.lock du backend), symfony/yaml
#      et league/uri 7.10.0 dans un repertoire de travail HORS du depot (acces reseau a Packagist seulement) ;
#   2. dunglas/frankenphp:1-php8.4-alpine (meme image de base que backend/Dockerfile ; PHP 8.4, analyseur HTML5
#      natif utilise par Symfony) execute generate.php SANS reseau.
#
# Usage : sh generate.sh [repertoire-de-travail]   (defaut : un repertoire temporaire jetable)
# Le fichier backend/src/Service/RichText.php n'est jamais monte : generate.php en contient une copie ;
# l'empreinte de l'original est passee pour verification (voir meta.richTextPhpSha256).
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
WORK=${1:-$(mktemp -d)}
mkdir -p "$WORK"
REPO=$(cd "$HERE/../../../../../.." && pwd)
SHA=$(shasum -a 256 "$REPO/backend/src/Service/RichText.php" | cut -d' ' -f1)

docker run --rm -v "$WORK:/work" -w /work composer:2 sh -c \
  "composer require --no-interaction --no-progress --ignore-platform-reqs \
   symfony/html-sanitizer:8.1.12 symfony/yaml:8.1.* league/uri:7.10.0 league/uri-interfaces:7.10.0"

docker run --rm --network none \
  -v "$WORK/vendor:/vendor:ro" -v "$HERE:/corpus" \
  -e VENDOR_DIR=/vendor -e CORPUS_DIR=/corpus -e RICHTEXT_SHA256="$SHA" \
  dunglas/frankenphp:1-php8.4-alpine php -d memory_limit=1G /corpus/generate.php
