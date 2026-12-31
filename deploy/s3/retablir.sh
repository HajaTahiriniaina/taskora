#!/bin/bash
# Rétablit les fichiers joints supprimés depuis une date, dans un bucket qui garde ses versions
# (docs/production.md, « Sauvegardes ») : utile après la restauration d'une base plus ancienne. À lancer avec une clé
# d'administration, jamais celle du serveur. Ne supprime que des marqueurs de suppression.
# Usage : deploy/s3/retablir.sh <bucket> <AAAA-MM-JJTHH:MM:SS, UTC> [--oui]   sans --oui : compte seulement
set -euo pipefail

[ "$#" -ge 2 ] && [[ "$2" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}$ ]] \
  || { echo "usage : retablir.sh <bucket> <AAAA-MM-JJTHH:MM:SS, UTC> [--oui]" >&2; exit 2; }
list="$(aws s3api list-object-versions --bucket "$1" --output json \
  | jq -r --arg since "$2" '.DeleteMarkers[]? | select(.IsLatest and .LastModified >= $since) | [.Key, .VersionId] | @tsv')"
count=0
while IFS=$'\t' read -r key version; do
  [ -n "$key" ] || continue
  if [ "${3:-}" = --oui ]; then
    aws s3api delete-object --bucket "$1" --key "$key" --version-id "$version" > /dev/null
  fi
  count=$((count + 1))
done <<< "$list"
if [ "${3:-}" = --oui ]; then
  echo "$count fichier(s) rétabli(s)"
else
  echo "$count fichier(s) supprimé(s) depuis cette date ; ajouter --oui pour les rétablir"
fi
