#!/usr/bin/env bash
# Analyse Trivy d'une image (SC-PROD-207 et 208) : vulnérabilités HIGH et CRITICAL corrigeables, paquets du
# système et bibliothèques. Mêmes réglages que les jobs *-image des services Java.
# Usage : trivy-image.sh <nom> <image locale>           nos images : une seule trouvée = échec ;
#         trivy-image.sh --tiers <nom> <image@empreinte> image tierce, telle qu'épinglée : signalée ; échec
#           seulement si l'étiquette publiée en amont en corrige (empreinte à mettre à jour ici).
# Exceptions de nos images : .github/trivy/<nom>.trivyignore (justification et « exp: », docs/ci/README.md).
# Une analyse impossible est un échec. Rapports dans $TRIVY_WORK ; bases gardées dans $TRIVY_CACHE.
# Prérequis : docker, jq.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
# aquasec/trivy:0.76.2 ; même index multi-architecture sur Docker Hub et sur GHCR (comme les services Java).
DIGEST=sha256:8f6bb947dbc528902e11f2f5be52f7b519f6a39d5d148f41166f2040499768fb
REFS="docker.io/aquasec/trivy:0.76.2 ghcr.io/aquasecurity/trivy:0.76.2"
WORK="${TRIVY_WORK:?dossier des rapports}"
CACHE="${TRIVY_CACHE:?dossier des bases}"
PAUSE="${TRIVY_PAUSE:-15}" # secondes, entre deux tentatives

tiers=
if [ "${1:-}" = --tiers ]; then
  tiers=oui
  shift
fi
name="${1:?nom}"
image="${2:?image}"
[[ "$name" =~ ^[a-z0-9-]+$ ]] || { echo "nom invalide : $name" >&2; exit 2; }
fail() {
  echo "::error::Trivy, $name : $*"
  exit 1
}
retry() { # commande… : trois tentatives
  local attempt
  for attempt in 1 2 3; do
    if "$@"; then return 0; fi
    sleep $((attempt * PAUSE))
  done
  return 1
}

mkdir -p "$WORK" "$CACHE"
pull_trivy() {
  local ref
  for ref in $REFS; do
    if docker pull -q "$ref@$DIGEST" > /dev/null; then
      TRIVY="$ref@$DIGEST"
      return 0
    fi
  done
  return 1
}
retry pull_trivy || fail "image Trivy introuvable (Docker Hub et GHCR)"
trivy() {
  docker run --rm --user "$(id -u):$(id -g)" -v "$CACHE":/cache -v "$WORK":/work -v "$ROOT":/repo:ro \
    -e TRIVY_CACHE_DIR=/cache -e TRIVY_NO_PROGRESS=true \
    -e TRIVY_DB_REPOSITORY=mirror.gcr.io/aquasec/trivy-db:2,ghcr.io/aquasecurity/trivy-db:2 \
    -e TRIVY_JAVA_DB_REPOSITORY=mirror.gcr.io/aquasec/trivy-java-db:1,ghcr.io/aquasecurity/trivy-java-db:1 \
    "$TRIVY" "$@"
}
retry trivy image --download-db-only || fail "base des vulnérabilités indisponible"
retry trivy image --download-java-db-only || fail "base Java indisponible"

scan() { # nom du rapport, image locale, fichier d'exceptions (chemin du conteneur, ou vide) → COUNT
  local report="${1:?nom du rapport}" json
  json="$WORK/trivy-$report.json"
  docker save -o "$WORK/$report.tar" "$2" || fail "archive de l'image impossible"
  trivy image --input "/work/$report.tar" --timeout 30m --scanners vuln --pkg-types os,library \
    --severity HIGH,CRITICAL --ignore-unfixed --ignorefile "$3" --skip-db-update --skip-java-db-update \
    --format json --output "/work/trivy-$report.json" || fail "analyse en échec"
  rm -f "${WORK:?}/${report:?}.tar"
  COUNT="$(jq -e 'if .Results then [.Results[].Vulnerabilities[]?] | length else error("rapport sans résultat") end' "$json")" \
    || fail "rapport illisible"
  trivy convert --scanners vuln --format table --output "/work/trivy-$report.txt" "/work/trivy-$report.json" \
    || fail "rapport illisible"
}

if [ -z "$tiers" ]; then
  ignore=
  [ ! -f "$ROOT/.github/trivy/$name.trivyignore" ] || ignore="/repo/.github/trivy/$name.trivyignore"
  scan "$name" "$image" "$ignore"
  cat "$WORK/trivy-$name.txt"
  [ "$COUNT" = 0 ] || fail "$COUNT vulnérabilité(s) HIGH ou CRITICAL corrigeable(s) (docs/ci/README.md)"
  echo "OK : $name, aucune vulnérabilité HIGH ou CRITICAL corrigeable."
  exit 0
fi

[[ "$image" == *:*@sha256:* ]] || fail "image tierce sans étiquette ou sans empreinte : $image"
retry docker pull -q "$image" > /dev/null || fail "image introuvable"
scan "$name" "$image" ""
pinned="$COUNT"
if [ "$pinned" = 0 ]; then
  echo "OK : $name, aucune vulnérabilité HIGH ou CRITICAL corrigeable."
  exit 0
fi
# Tableau complet dans l'artefact ; ici, un résumé.
jq -r '[.Results[].Vulnerabilities[]?] | group_by(.PkgName)[] | "\(.[0].PkgName) \(.[0].InstalledVersion) : \(length)"' \
  "$WORK/trivy-$name.json" | sort -u | awk 'NR <= 40'
tag="${image%@*}"
retry docker pull -q "$tag" > /dev/null || fail "étiquette amont illisible : $tag"
if [ "$(docker image inspect -f '{{.Id}}' "$tag")" != "$(docker image inspect -f '{{.Id}}' "$image")" ]; then
  scan "$name-amont" "$tag" ""
  if [ "$COUNT" -lt "$pinned" ]; then
    fail "$pinned trouvée(s), $COUNT dans la dernière $tag : mettre à jour l'empreinte"
  fi
fi
echo "::warning::Trivy, $name : $pinned vulnérabilité(s) HIGH ou CRITICAL, aucune image amont plus saine que $image."
