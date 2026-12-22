#!/usr/bin/env bash
# SC-IMPORT-031 (docs/ci/requests/import-t0.md IC2) : la clé et le jeton Trello SYNTHÉTIQUES des tests
# (constantes de TrelloTestCredentials, source unique) ne doivent figurer dans aucun des fichiers ou
# dossiers donnés (journaux de la pile, rapports Surefire/Failsafe). Aucune valeur n'est affichée.
# Usage (depuis la racine du dépôt) : .github/scripts/import-trello-leak-check.sh <chemin>...
set -euo pipefail

SOURCE=services/import-service/src/test/java/com/taskora/imports/support/TrelloTestCredentials.java
[ "$#" -gt 0 ] || { echo "usage : $0 <chemin>..." >&2; exit 2; }
targets=()
for path in "$@"; do
  if [ -e "$path" ]; then targets+=("$path"); else echo "absent, non contrôlé : $path"; fi
done

leak=0
for name in KEY TOKEN; do
  value="$(sed -nE "s/.*public static final String $name = \"([^\"]+)\";.*/\\1/p" "$SOURCE")"
  [ -n "$value" ] || { echo "::error::constante $name introuvable dans $SOURCE"; exit 1; }
  [ "${#targets[@]}" -gt 0 ] || continue
  files="$(grep -rlF -- "$value" "${targets[@]}" || true)"
  if [ -n "$files" ]; then
    leak=1
    echo "::error::Identifiant Trello synthétique ($name) présent dans : $(tr '\n' ' ' <<<"$files")"
  fi
done
[ "$leak" -eq 0 ] || exit 1
echo "Identifiants Trello synthétiques : 0 occurrence (${#targets[@]} chemin(s) contrôlé(s))."
