#!/bin/bash
# Supprime les tableaux de recette (nom préfixé RECETTE-) : corbeille puis suppression définitive. Rien d'autre n'est touché.
# Usage : RECETTE_EMAIL=... bash docs/ops/scripts/recette-nettoie.sh
set -u -o pipefail
here=$(cd "$(dirname "$0")" && pwd); . "$here/recette.sh"
jeton_recette || exit 1
ids=$(api "$BASE/api/boards" | jq -r '[.. | objects | select((.title // "") | startswith("RECETTE-")) | .id] | unique[]')
for b in $ids; do
  c1=$(api -o /dev/null -w '%{http_code}' -X DELETE "$BASE/api/boards/$b")
  c2=$(api -o /dev/null -w '%{http_code}' -X DELETE "$BASE/api/trash/boards/$b")
  echo "tableau $b : corbeille=$c1 suppression=$c2"
done
[ -n "$ids" ] || echo "aucun tableau RECETTE-"
