#!/bin/bash
# SC-PROD-301 : la publication des images ne se lance qu'à la main, et sa matrice publie toute la liste de
# deploy/build-images.sh. Sans Docker ni réseau. Compatible bash 3.2.
# Usage : deploy/tests/test-publication.sh ; code 0 si tout est vert.
set -u -o pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
WORKFLOW="$ROOT/.github/workflows/publish-images.yml"
K=0
bad() {
  K=$((K + 1))
  echo "ECHEC $1"
}
[ -r "$WORKFLOW" ] || { echo "ECHEC publish-images.yml illisible"; exit 1; }

# Déclencheurs : les clés indentées de deux espaces sous « on: ».
triggers="$(awk '/^on:/ { on = 1; next } on && /^[^ #]/ { on = 0 } on && /^  [A-Za-z_]+:/ { sub(/:.*/, ""); printf "%s", $1 }' "$WORKFLOW")"
[ "$triggers" = workflow_dispatch ] || bad "déclencheurs « $triggers », attendu workflow_dispatch seul"

code=0
callers="$(grep -l 'uses: \./\.github/workflows/publish-images\.yml' "$ROOT"/.github/workflows/*.yml)" || code=$?
case "$code" in
  0) bad "publication appelée par un autre workflow : $callers" ;;
  1) ;;
  *) bad "workflows illisibles" ;;
esac

matrix="$(sed -n 's/^        image: \[\(.*\)\]$/\1/p' "$WORKFLOW" | tr -d ',')"
list="$("$ROOT/deploy/build-images.sh" --list | tr '\n' ' ' | sed 's/ $//')"
[ -n "$list" ] && [ "$matrix" = "$list" ] || bad "matrice « $matrix » différente de la liste « $list »"
case " $list " in *" db-schema "*) ;; *) bad "image db-schema absente de la liste" ;; esac

[ "$K" = 0 ] && echo "publication : manuelle, liste complète"
[ "$K" = 0 ]
