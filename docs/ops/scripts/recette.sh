#!/bin/bash
# Compte de recette (G-R) sans saisie : le mot de passe vient du trousseau macOS.
# À SOURCER : `source docs/ops/scripts/recette.sh`. Aucun secret affiché, écrit sur disque ni passé en argument.
# Prérequis (une fois, par l'utilisateur, hors session d'agent) :
#   security add-generic-password -s taskora-recette   -a "$RECETTE_EMAIL"   -w      # (mot de passe demandé par security)
#   security add-generic-password -s taskora-recette-2 -a "$RECETTE_EMAIL_2" -w      # second compte, facultatif
BASE="${BASE:-http://127.0.0.1:8080}"
# Noms d'entrées du trousseau, paramétrables (répétition sur pile jetable : RECETTE_SERVICE=taskora-recette-rep).
RECETTE_SERVICE="${RECETTE_SERVICE:-taskora-recette}"; RECETTE_SERVICE_2="${RECETTE_SERVICE_2:-taskora-recette-2}"

# jeton_recette [2] : exporte TOKEN (compte 1, service taskora-recette, compte $RECETTE_EMAIL)
# ou TOKEN2 (variante `2` : service taskora-recette-2, compte $RECETTE_EMAIL_2). Code 0 si un jeton non vide est obtenu.
jeton_recette() {
  local svc=$RECETTE_SERVICE email="${RECETTE_EMAIL:-}" var=TOKEN tok
  if [ "${1:-}" = 2 ]; then svc=$RECETTE_SERVICE_2; email="${RECETTE_EMAIL_2:-}"; var=TOKEN2; fi
  [ -n "$email" ] || { echo "jeton_recette: RECETTE_EMAIL$([ "$var" = TOKEN2 ] && echo _2) non défini" >&2; return 1; }
  # security -w écrit le mot de passe sur son stdout ; jq le lit sur stdin et construit le JSON ; curl lit le corps sur stdin.
  tok=$(security find-generic-password -s "$svc" -a "$email" -w 2> /dev/null \
    | jq -R --arg e "$email" '{email:$e,password:.}' \
    | curl -s -m 10 -X POST -H 'Content-Type: application/json' -d @- "$BASE/api/auth/login" \
    | jq -r '.token // empty')
  [ -n "$tok" ] || { echo "jeton_recette: échec (entrée du trousseau $svc absente, ou identifiants refusés)" >&2; return 1; }
  export "$var=$tok"; echo "jeton_recette: $var obtenu (non affiché)" >&2
}

# api [-t TOKENVAR] ARGS... : curl avec l'en-tête d'autorisation passé par un descripteur anonyme (invisible dans ps).
# Le corps éventuel se donne sur stdin (-d @-). Sortie : corps ; le code HTTP est dans $API_CODE si `api_c` est utilisé.
api() { curl -s -m 15 --config <(printf 'header = "Authorization: Bearer %s"\n' "${TOKEN:?jeton_recette d abord}") "$@"; }
