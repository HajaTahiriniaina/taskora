#!/bin/bash
# SC-PROD-301 : échoue si un paquet publié sur ghcr.io est lisible SANS identifiants.
# Usage : check-private.sh ghcr.io/<compte>/<paquet> <étiquette>
# Code 0 : non lisible anonymement ; 1 : PUBLIC ; 2 : contrôle impossible (jamais pris pour « privé »).
set -euo pipefail

image="${1:?image}"
tag="${2:?étiquette}"
case "$image" in ghcr.io/*/*) ;; *) echo "image ghcr.io attendue" >&2; exit 2 ;; esac
repo="${image#ghcr.io/}"
body="$(mktemp)"
trap 'rm -f "$body"' EXIT

impossible() {
  echo "::error::$image : visibilité non contrôlée ($1)" >&2
  exit 2
}
private() {
  echo "OK : $image n'est pas lisible sans identifiants"
  exit 0
}

code="$(curl -s -o "$body" -w '%{http_code}' --max-time 30 \
  "https://ghcr.io/token?service=ghcr.io&scope=repository:$repo:pull")" || impossible "ghcr.io injoignable"
case "$code" in
  401 | 403) private ;;
  200) ;;
  *) impossible "jeton anonyme : HTTP $code" ;;
esac
token="$(jq -r '.token // empty' "$body")" || impossible "réponse illisible"
[ -n "$token" ] || impossible "réponse sans jeton"

code="$(curl -s -o /dev/null -w '%{http_code}' --max-time 30 -H "Authorization: Bearer $token" \
  -H 'Accept: application/vnd.oci.image.index.v1+json, application/vnd.oci.image.manifest.v1+json, application/vnd.docker.distribution.manifest.list.v2+json, application/vnd.docker.distribution.manifest.v2+json' \
  "https://ghcr.io/v2/$repo/manifests/$tag")" || impossible "ghcr.io injoignable"
case "$code" in
  200)
    echo "::error::$image est PUBLIC (lisible sans identifiants). Le supprimer dans GitHub (Packages) : un paquet public ne redevient pas privé." >&2
    exit 1
    ;;
  401 | 403 | 404) private ;;
  *) impossible "manifeste anonyme : HTTP $code" ;;
esac
