#!/bin/bash
# Prépare le tableau de recette « RECETTE-T2-T5 » (preuves d'amont T2 à T5, runbook §2.7). IDEMPOTENT : réutilise ce qui existe.
# Écrit sur la pile visée par $BASE (production par défaut) : à n'exécuter qu'avec l'accord prévu pour G-R.
# Usage : RECETTE_EMAIL=... bash docs/ops/scripts/recette-prepare.sh     (mot de passe : trousseau, voir recette.sh)
# Sortie (sans secret) : des lignes `export RECETTE_*=id` à évaluer. Aucun secret n'est écrit.
set -u -o pipefail
here=$(cd "$(dirname "$0")" && pwd); . "$here/recette.sh"
NOM="${RECETTE_BOARD_NAME:-RECETTE-T2-T5}"
case "$NOM" in RECETTE-*) ;; *) echo "le nom doit commencer par RECETTE-" >&2; exit 2 ;; esac
jeton_recette || exit 1
J() { api -H 'Content-Type: application/json' "$@"; }
trouve() { jq -r --arg t "$1" --arg k "${2:-title}" '[.. | objects | select(.[$k]==$t) | .id][0] // empty'; }

# 1. tableau
B=$(api "$BASE/api/boards" | trouve "$NOM")
[ -n "$B" ] || B=$(printf '{"title":"%s","background":"#0ea5e9","description":"Tableau de recette des bascules board. Ne pas utiliser."}' "$NOM" | J -X POST -d @- "$BASE/api/boards" | jq -r '.id // empty')
[ -n "$B" ] || { echo "création du tableau impossible" >&2; exit 1; }

# 2. liste
L=$(api "$BASE/api/boards/$B" | trouve "RECETTE-liste" title)
[ -n "$L" ] || L=$(printf '{"title":"RECETTE-liste"}' | J -X POST -d @- "$BASE/api/boards/$B/lists" | jq -r '.id // empty')
[ -n "$L" ] || { echo "création de la liste impossible" >&2; exit 1; }

# 3. carte principale (échéance 2026-12-01T16:00:00.000Z : preuve T2, dueDate en +00:00 si board sert)
# les cartes ne sont pas dans GET /api/boards/{id} : liste paginée par liste (corrigé à la répétition du 16/12, doublon à chaque passe sinon)
C=$(api "$BASE/api/boards/$B/cards?lists=$L&limit=100" | trouve "RECETTE-carte" title)
if [ -z "$C" ]; then
  C=$(printf '{"title":"RECETTE-carte"}' | J -X POST -d @- "$BASE/api/lists/$L/cards" | jq -r '.id // empty')
  [ -n "$C" ] || { echo "création de la carte impossible" >&2; exit 1; }
fi
# 4. étiquette (T3), champ personnalisé (T3), checklist (T3)
LB=$(api "$BASE/api/boards/$B" | trouve "RECETTE-etiquette" name)
[ -n "$LB" ] || LB=$(printf '{"name":"RECETTE-etiquette","color":"#22c55e"}' | J -X POST -d @- "$BASE/api/boards/$B/labels" | jq -r '.id // empty')
CF=$(api "$BASE/api/boards/$B" | trouve "RECETTE-champ" name)
[ -n "$CF" ] || CF=$(printf '{"name":"RECETTE-champ","type":"text"}' | J -X POST -d @- "$BASE/api/boards/$B/custom-fields" | jq -r '.id // empty')
printf '{"dueDate":"2026-12-01T16:00:00.000Z","labelIds":[%s]}' "${LB:-}" | J -X PATCH -d @- "$BASE/api/cards/$C" > /dev/null
[ -z "$CF" ] || printf '{"value":"recette"}' | J -X PUT -d @- "$BASE/api/cards/$C/custom-fields/$CF" > /dev/null
if ! api "$BASE/api/cards/$C" | grep -q 'RECETTE-tache'; then
  printf '{"content":"RECETTE-tache"}' | J -X POST -d @- "$BASE/api/cards/$C/checklist" > /dev/null
fi
# 5. commentaire avec image collée (T4) : PNG 1x1 envoyé par stdin (aucun fichier), puis commentaire qui la référence
if ! api "$BASE/api/cards/$C" | grep -q 'RECETTE-commentaire'; then
  URL=$(printf 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR4nGNgYGD4DwABBAEAHnOcQAAAAABJRU5ErkJggg==' | base64 -d \
    | api -X POST -F 'file=@-;filename=recette.png;type=image/png' "$BASE/api/uploads" | jq -r '.url // empty')
  if [ -n "$URL" ]; then
    jq -n --arg u "$URL" '{content:("<p>RECETTE-commentaire</p><img src=\"" + $u + "\" alt=\"recette.png\">")}' | J -X POST -d @- "$BASE/api/cards/$C/comments" > /dev/null
  else echo "AVERTISSEMENT : téléversement refusé, commentaire sans image non créé" >&2; fi
fi
# 6. élément en corbeille (T5) : carte jetable, remise à la corbeille si elle n'y est plus (la preuve T5 la supprime définitivement)
if ! api "$BASE/api/boards/$B/trash" | grep -q 'RECETTE-corbeille'; then
  T=$(printf '{"title":"RECETTE-corbeille"}' | J -X POST -d @- "$BASE/api/lists/$L/cards" | jq -r '.id // empty')
  [ -z "$T" ] || api -X DELETE "$BASE/api/cards/$T" > /dev/null
fi
T=$(api "$BASE/api/boards/$B/trash" | trouve "RECETTE-corbeille" title)
echo "export RECETTE_BOARD=$B RECETTE_LIST=$L RECETTE_CARD=$C RECETTE_LABEL=${LB:-} RECETTE_FIELD=${CF:-} RECETTE_TRASHED_CARD=${T:-}"
