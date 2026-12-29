#!/usr/bin/env bash
# SC-RETRAIT-016 : hors docs/, plus aucune trace active de Symfony. Chaque occurrence de « api:80 »,
# « backend/ », « bin/console » ou « SYMFONY_ » doit entrer dans la liste nommée ci-dessous : une règle =
# un motif de chemin et un motif de ligne. Aucune lecture de .env : seuls les fichiers suivis par git.
set -euo pipefail
cd "$(dirname "$0")/../.."

# chemin<TAB>ligne (expressions régulières étendues)
rules() {
  # Variables gardées jusqu'au lot R6 (identity et board) et leurs blocs compose.
  printf '%s\t%s\n' '^docker-compose\.yml$' 'SYMFONY_INTERNAL_URL: http://api:80$'
  printf '%s\t%s\n' '^services/(identity|board)-service/src/main/' 'SYMFONY_|api:80'
  # Messages de refus d'un ancien fichier d'amonts, et contrôles qui affirment l'absence.
  printf '%s\t%s\n' '^services/gateway/src/main/.*/Upstream(Settings|sFileSource)\.java$' 'api:80'
  printf '%s\t%s\n' '^frontend/docker/taskora-upstream$' 'api:80'
  printf '%s\t%s\n' '^\.github/workflows/frontend\.yml$' 'api:80'
  printf '%s\t%s\n' '^\.github/scripts/retrait-compose-check\.sh$' '.'
  printf '%s\t%s\n' '^\.github/scripts/retrait-traces-check\.sh$' '.'
  # backend/.env d'une ancienne installation : reste ignoré par git et jamais chargé.
  printf '%s\t%s\n' '^\.gitignore$' '^backend/$'
  printf '%s\t%s\n' '^docker/compat-runner/gateway-stack\.sh$' 'backend/\.env'
  # Tests : refus, variables de R6, provenance (dont php-source et les générateurs d'oracles PHP).
  printf '%s\t%s\n' '^services/[^/]+/src/test/|^frontend/docker/tests/|\.spec\.ts$' '.'
  # Configuration des agents : hors de ce lot, à mettre à jour par l'utilisateur.
  printf '%s\t%s\n' '^\.claude/' 'backend/'
  printf '%s\t%s\n' '^CLAUDE\.md$' 'backend/'
}

failures=0
ko() {
  echo "::error::$1"
  failures=$((failures + 1))
}

[ -z "$(git ls-files backend)" ] || ko "backend/ est encore suivi par git"
[ -z "$(git ls-files docs/contracts/openapi/symfony.internal.yaml)" ] || ko "symfony.internal.yaml est encore là"
git check-ignore -q --no-index backend/.env || ko "backend/.env n'est plus ignoré"

# git grep : 0 = trouvé, 1 = rien, autre = lecture en échec (rouge).
code=0
hits="$(git grep -n -I -E 'api:80|backend/|bin/console|SYMFONY_' -- . ':!docs' ':!backend')" || code=$?
[ "$code" -le 1 ] || { echo "::error::git grep en échec (code $code)"; exit 1; }

rules_list="$(rules)"
[ -n "$rules_list" ] || { echo "::error::liste d'exceptions vide"; exit 1; }
left="$(RULES="$rules_list" awk '
  BEGIN { n = split(ENVIRON["RULES"], r, "\n"); for (i = 1; i <= n; i++) { split(r[i], p, "\t"); path[i] = p[1]; line[i] = p[2] } }
  /./ {
    file = $0; sub(/:.*/, "", file)
    text = $0; sub(/^[^:]*:[0-9]+:/, "", text)
    for (i = 1; i <= n; i++) if (file ~ path[i] && text ~ line[i]) next
    print
  }' <<< "$hits")" || { echo "::error::filtre en échec"; exit 1; }
if [ -n "$left" ]; then
  echo "$left"
  ko "SC-RETRAIT-016 : occurrence hors de la liste nommée"
fi
[ "$failures" = 0 ] || exit 1
echo "SC-RETRAIT-016 : aucune trace active de Symfony hors de la liste nommée."
