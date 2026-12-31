#!/usr/bin/env bash
# docker-compose.legal.yml (pile locale) avec l'image web déjà construite, CI seulement : fichier absent,
# erreur qui le nomme et aucun dossier créé ; fichier présent, servi tel quel et en lecture seule.
# Projet à part (taskora-ci-legal), web seul. Lancé depuis la racine, après deploy-check.sh.
set -euo pipefail

[ "${CI:-}" = true ] || { echo "legal-local-check.sh : réservé à la CI" >&2; exit 1; }
TASKORA_SHA="$(cat var/courant)"
export TASKORA_SHA WEB_BIND=127.0.0.1 WEB_PORT=18080
work="$(mktemp -d)"
dc() {
  docker compose -p taskora-ci-legal -f docker-compose.yml -f docker-compose.legal.yml \
    -f docker-compose.images.yml "$@"
}
export TASKORA_LEGAL_FILE="$work/absent.json"
trap 'dc down -v > /dev/null 2>&1 || true; rm -rf "${work:?}"' EXIT
fail() {
  echo "::error::$1"
  exit 1
}

if dc up -d --no-deps web > "$work/up.log" 2>&1; then fail "web démarre sans legal.json"; fi
cat "$work/up.log"
grep -F "$TASKORA_LEGAL_FILE" "$work/up.log" > /dev/null || fail "l'erreur ne nomme pas le fichier absent"
[ ! -e "$TASKORA_LEGAL_FILE" ] || fail "le chemin absent a été créé"
echo "OK : fichier absent refusé, rien n'est créé"

export TASKORA_LEGAL_FILE="$PWD/docs/legal.example.json"
dc up -d --no-deps web
curl -fsS --retry 20 --retry-all-errors --retry-delay 1 -o "$work/servi.json" "http://127.0.0.1:$WEB_PORT/legal.json"
cmp "$TASKORA_LEGAL_FILE" "$work/servi.json" || fail "legal.json servi différent du fichier"
if dc exec -T web sh -c 'echo x >> /usr/share/nginx/html/legal.json' 2> /dev/null; then
  fail "legal.json inscriptible depuis web"
fi
echo "OK : legal.json servi, en lecture seule"
