#!/usr/bin/env bash
# SC-PROD-205 : la CSP de web autorise l'origine vers laquelle attachment-service redirige /uploads/ (cadre
# PDF, vidéo, audio). Chaque cas de storage-origins.csv, vérifié côté service par S3DeliveryOriginTest, passe
# par « docker compose config » (surcouche attachment-s3), puis par le script d'en-têtes de web, avec
# l'environnement que compose lui donne. Aucun conteneur, aucun .env lu, valeurs factices.
# Usage (depuis la racine du dépôt) : .github/scripts/entetes-stockage-compose-check.sh
set -euo pipefail

CASES=services/attachment-service/src/test/resources/storage-origins.csv
HEADERS=frontend/docker/16-taskora-headers.sh
DC=(docker compose --env-file /dev/null -p taskora-ci-entetes-cfg)
S3=(-f docker-compose.yml -f docker-compose.attachment-s3.yml)
unset TASKORA_STORAGE_ORIGIN AWS_S3_BUCKET AWS_S3_REGION AWS_S3_ENDPOINT AWS_S3_PUBLIC_URL COMPOSE_FILE

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
errors=0
checks=0
check() { # libellé, obtenu, attendu
  checks=$((checks + 1))
  if [ "$2" != "$3" ]; then
    errors=$((errors + 1))
    if [ -n "${GITHUB_ACTIONS:-}" ]; then echo "::error::$1 : « $2 », attendu « $3 »"; else echo "KO : $1 : « $2 », attendu « $3 »"; fi
  fi
}
render() { # fichiers compose → app.conf écrit par le script avec l'environnement résolu de web
  local env=() line
  while IFS= read -r line; do env+=("$line"); done < <(
    "${DC[@]}" "$@" config --format json | jq -r '.services.web.environment | to_entries[] | "\(.key)=\(.value // "")"')
  rm -rf "$tmp/out"
  env -i PATH="$PATH" "${env[@]}" sh "$HEADERS" "$tmp/out" 2> "$tmp/err"
}
directive() { sed -n "s/.*[ ;]$1 \([^;\"]*\)[;\"].*/\1/p" "$tmp/out/app.conf"; }
csp() { # libellé, origines attendues (précédées d'une espace)
  check "$1 : frame-src" "$(directive frame-src)" "'self'$2"
  check "$1 : media-src" "$(directive media-src)" "'self' blob:$2"
}

n=0
while IFS=';' read -r bucket region endpoint public presigned public_origin; do
  case "$bucket" in '' | '#'*) continue ;; esac
  n=$((n + 1))
  export AWS_S3_BUCKET="$bucket" AWS_S3_REGION="$region" AWS_S3_ENDPOINT="$endpoint" AWS_S3_PUBLIC_URL="$public"
  render "${S3[@]}"
  csp "cas $n ($bucket, $region, $endpoint, $public)" "${public_origin:+ $public_origin} $presigned"
done < "$CASES"
check "cas lus" "$([ "$n" -ge 7 ] && echo oui)" oui

export AWS_S3_BUCKET=exemple AWS_S3_REGION=eu-west-3 AWS_S3_ENDPOINT='' AWS_S3_PUBLIC_URL=''
export TASKORA_STORAGE_ORIGIN='https://a.exemple.test https://b.exemple.test'
render "${S3[@]}"
csp "TASKORA_STORAGE_ORIGIN prime sur la déduction" " https://a.exemple.test https://b.exemple.test"
TASKORA_STORAGE_ORIGIN='https://a.exemple.test; script-src *'
if render "${S3[@]}"; then refused=non; else refused=oui; fi
check "TASKORA_STORAGE_ORIGIN invalide : démarrage refusé" "$refused" oui
unset TASKORA_STORAGE_ORIGIN

# Une valeur S3 douteuse n'entre jamais dans la CSP ; web démarre quand même et l'écrit dans son journal.
for bad in 'AWS_S3_PUBLIC_URL=https://x.test;script-src' 'AWS_S3_PUBLIC_URL=https://u:p@x.test/' \
  'AWS_S3_ENDPOINT=https://x.test"' 'AWS_S3_REGION=eu west;'; do
  (export "${bad?}"; render "${S3[@]}")
  case "$bad" in AWS_S3_PUBLIC_URL=*) kept=" https://exemple.s3.eu-west-3.amazonaws.com" ;; *) kept="" ;; esac
  csp "valeur douteuse ${bad%%=*}" "$kept"
  check "valeur douteuse ${bad%%=*} : journal" "$(grep -c "${bad%%=*}" "$tmp/err")" 1
done

AWS_S3_BUCKET=''
render "${S3[@]}"
csp "surcouche S3 sans bucket" ""
AWS_S3_BUCKET=exemple
render -f docker-compose.yml -f docker-compose.attachment-local.yml
csp "stockage local" ""

# Aucun identifiant S3 n'arrive dans web.
check "clés S3 absentes de web" \
  "$(ATTACHMENT_AWS_ACCESS_KEY_ID=sonde ATTACHMENT_AWS_SECRET_ACCESS_KEY=sonde "${DC[@]}" "${S3[@]}" config --format json \
    | jq '[.services.web.environment | to_entries[] | select(.value == "sonde" or (.key | test("ACCESS_KEY")))] | length')" 0

echo "entetes-stockage-compose-check : $checks contrôles, $errors en échec."
[ "$errors" -eq 0 ]
