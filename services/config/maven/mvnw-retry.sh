#!/bin/sh
# Installe la distribution du wrapper Maven avec de nouvelles tentatives (HTTP 429), puis :
#   mvnw-retry.sh --github-env   : exporte MVNW_REPOURL et MAVEN_ARGS pour les étapes suivantes ;
#   mvnw-retry.sh <arguments>    : lance ./mvnw avec ces arguments (Dockerfile).
# Seul le téléchargement du wrapper est rejoué ici : le build et les tests ne le sont jamais
# (les artefacts sont rejoués requête par requête par Maven, services/.mvn/maven.config).
# MAVEN_MIRROR_URL (facultatif) : miroir de Central essayé en premier, Central en repli. Si le miroir
# ne sert pas le wrapper, il n'est pas activé pour les artefacts (sinon chacun subirait ses attentes).
# MVNW_ATTEMPTS (5) et MVNW_RETRY_DELAY (10 s, attente croissante) règlent les tentatives.
set -eu

cd "$(dirname "$0")/../.."

attempts="${MVNW_ATTEMPTS:-5}"
delay="${MVNW_RETRY_DELAY:-10}"
mirror="${MAVEN_MIRROR_URL:-}"
mirror="${mirror%/}"
origin="${MVNW_REPOURL:-}"
settings="$PWD/config/maven/settings-mirror.xml"

# $1 : base de téléchargement du wrapper (vide : distributionUrl telle quelle).
fetch() {
  MVNW_REPOURL="$1" ./mvnw -B -q --version >/dev/null
}

attempt=1
while :; do
  if [ -n "$mirror" ] && fetch "$mirror"; then
    repo="$mirror"
    break
  fi
  if fetch "$origin"; then
    repo="$origin"
    break
  fi
  if [ "$attempt" -ge "$attempts" ]; then
    echo "Distribution Maven indisponible après $attempts tentatives." >&2
    exit 1
  fi
  wait=$((attempt * delay))
  echo "Distribution Maven indisponible (tentative $attempt/$attempts), nouvel essai dans ${wait} s." >&2
  sleep "$wait"
  attempt=$((attempt + 1))
done

if [ "${1:-}" = --github-env ]; then
  {
    echo "MVNW_REPOURL=$repo"
    if [ -n "$mirror" ] && [ "$repo" = "$mirror" ]; then
      echo "MAVEN_ARGS=${MAVEN_ARGS:+$MAVEN_ARGS }-s $settings"
    fi
  } >>"$GITHUB_ENV"
  exit 0
fi

export MVNW_REPOURL="$repo"
if [ -n "$mirror" ] && [ "$repo" = "$mirror" ]; then
  exec ./mvnw -s "$settings" "$@"
fi
exec ./mvnw "$@"
