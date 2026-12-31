#!/usr/bin/env bash
# SC-PROD-101 à 108 sur une pile de production JETABLE déjà démarrée (CI seulement), passée en mode
# invitation : refus sans jeton, commandes serveur, lien rendu à un inviteur listé et à lui seul, mot de
# passe changé par lien une seule fois, aucun jeton dans les journaux des services.
# Lancé depuis la racine du dépôt, avec son .env jetable, qu'il MODIFIE : à lancer en dernier.
# Aucun jeton, mot de passe ni corps de réponse n'est affiché.
set -euo pipefail

[ "${CI:-}" = true ] || { echo "invitation-check.sh : réservé à la CI" >&2; exit 1; }
PROJECT="$(sed -n 's/^COMPOSE_PROJECT_NAME=//p' .env)"
[ -n "$PROJECT" ] && [ "$PROJECT" != taskora ] || { echo "projet jetable exigé" >&2; exit 1; }
# Déploiement par images : version en service (deploy/taskora.sh), exigée par docker-compose.images.yml.
if [ -f var/courant ]; then
  TASKORA_SHA="$(cat var/courant)"
  export TASKORA_SHA
fi

DOMAIN=taskora.exemple.test
BASE="https://$DOMAIN"
REFUSAL="L'inscription se fait sur invitation. Demandez un nouveau lien à la personne qui vous a invité."
REJECTED="Ce lien n'est plus valable. Demandez-en un nouveau."
work="$(mktemp -d)"
trap 'rm -rf "${work:?}"' EXIT
body="$work/body"

fail=0
bad() {
  echo "::error::$1"
  fail=1
}
die() {
  echo "::error::$1"
  exit 1
}
check() { # libellé, obtenu, attendu
  if [ "$2" = "$3" ]; then echo "OK : $1"; else bad "$1 : « $2 », attendu « $3 »"; fi
}
mask() { echo "::add-mask::$1"; }

api() { # méthode, chemin, jeton de session ou vide, corps JSON ou vide ; rend le code, corps dans $body
  local options=(-sk --max-time 30 --resolve "$DOMAIN:443:127.0.0.1" -X "$1" -o "$body" -w '%{http_code}')
  [ -z "$3" ] || options+=(-H "Authorization: Bearer $3")
  [ -z "$4" ] || options+=(-H 'Content-Type: application/json' --data "$4")
  : > "$body"
  curl "${options[@]}" "$BASE$2" || true
}
field() { jq -r "$1 // empty" "$body" 2> /dev/null || true; }
account() { # e-mail, mot de passe, jeton d'inscription ou vide ; rend le code
  api POST /api/auth/register "" "$(jq -nc --arg e "$1" --arg p "$2" --arg t "$3" \
    '{email: $e, name: "Essai", password: $p} + (if $t == "" then {} else {inviteToken: $t} end)')"
}
login() { # e-mail, mot de passe ; rend le code
  api POST /api/auth/login "" "$(jq -nc --arg e "$1" --arg p "$2" '{email: $e, password: $p}')"
}
new_board() { # jeton, titre ; rend l'identifiant
  local code
  code="$(api POST /api/boards "$1" "$(jq -nc --arg t "$2" '{title: $t}')")"
  [ "$code" = 201 ] || die "création d'un tableau : HTTP $code"
  field .id
}
invite() { # jeton, tableau, e-mail ; rend le code
  api POST "/api/boards/$2/members" "$1" "$(jq -nc --arg e "$3" '{email: $e, role: "member"}')"
}
# Lien demandé au serveur, comme dans docs/production.md : sortie 0 et un seul lien.
link() { # option, chemin attendu ; rend le jeton
  local out="$work/commande" links
  docker compose run --rm -T identity "$1" > "$out" 2> "$work/commande.err" \
    || die "commande ${1%%=*} en échec"
  links="$(grep -oE "$BASE/$2=[A-Za-z0-9_.-]+" "$out" || true)"
  [ -n "$links" ] && [ "$(printf '%s\n' "$links" | wc -l)" -eq 1 ] \
    || die "commande ${1%%=*} : un lien attendu sur la sortie"
  printf '%s' "${links#*=}"
}

echo "--- passage en mode invitation"
inviter="inviteur-$(openssl rand -hex 4)@exemple.test"
invited="invitee-$(openssl rand -hex 4)@exemple.test"
other="autre-$(openssl rand -hex 4)@exemple.test"
password="$(openssl rand -hex 16)"
changed="$(openssl rand -hex 16)"
mask "$password"
mask "$changed"
grep -v -e '^TASKORA_REGISTRATION=' -e '^TASKORA_PUBLIC_REGISTRATION_ACCEPTED=' -e '^TASKORA_INVITERS=' .env \
  > "$work/env"
{
  echo "TASKORA_REGISTRATION=invitation"
  # En majuscules : la liste est comparée sans tenir compte de la casse.
  echo "TASKORA_INVITERS=$(printf '%s' "$inviter" | tr '[:lower:]' '[:upper:]')"
} >> "$work/env"
cat "$work/env" > .env
deploy/check-config.sh .env
docker compose up -d --no-deps identity board
deadline=$((SECONDS + 600))
until [ "$(docker compose ps --format '{{.Health}}' identity board | grep -c '^healthy$')" = 2 ] \
  && [ "$(api GET /api/auth/config "" "")" = 200 ] && [ "$(field .registration)" = invitation ]; do
  [ "$SECONDS" -lt "$deadline" ] || die "identity et board pas prêts en mode invitation après 10 min"
  sleep 5
done
echo "OK : GET /api/auth/config annonce invitation"

echo "--- sans jeton (SC-PROD-101 et 103)"
check "inscription sans jeton" "$(account "$inviter" "$password" "")" 403
check "message du refus" "$(field .error)" "$REFUSAL"

echo "--- commande --identity.invite (SC-PROD-107)"
token="$(link "--identity.invite=$inviter" 'register#invite')"
mask "$token"
invite_token="$token"
check "inscription avec le jeton de la commande" "$(account "$inviter" "$password" "$invite_token")" 201
inviter_session="$(field .token)"
[ -n "$inviter_session" ] || die "pas de session pour l'inviteur"
mask "$inviter_session"
check "e-mail déjà inscrit, sans jeton : même refus" "$(account "$inviter" "$password" "")" 403
check "message du refus, compte existant" "$(field .error)" "$REFUSAL"

echo "--- inviteur listé (SC-PROD-102 et 106)"
title="Invitation $(openssl rand -hex 4)"
board="$(new_board "$inviter_session" "$title")"
check "invitation d'une adresse sans compte" "$(invite "$inviter_session" "$board" "$invited")" 202
signup_token="$(field .signupToken)"
[ -n "$signup_token" ] || die "aucun signupToken rendu à un inviteur listé"
mask "$signup_token"
echo "OK : signupToken rendu à l'inviteur listé"
check "inscription avec le signupToken" "$(account "$invited" "$password" "$signup_token")" 201
invited_session="$(field .token)"
[ -n "$invited_session" ] || die "pas de session pour la personne invitée"
mask "$invited_session"
check "le nouveau compte voit le tableau" "$(api GET "/api/boards/$board" "$invited_session" "")" 200
check "titre du tableau vu" "$(jq -r --arg t "$title" '[.. | strings | select(. == $t)] | length > 0' "$body")" true

echo "--- membre non listé (SC-PROD-106)"
own="$(new_board "$invited_session" "Tableau d'un membre non listé")"
check "invitation par un membre non listé" "$(invite "$invited_session" "$own" "$other")" 202
check "statut de l'invitation" "$(field .status)" invited
check "aucun jeton dans la réponse" "$(jq 'has("signupToken")' "$body")" false

echo "--- commande --identity.reset-link (SC-PROD-107 et 108)"
reset_token="$(link "--identity.reset-link=$invited" 'reset-password#token')"
mask "$reset_token"
reset="$(jq -nc --arg t "$reset_token" --arg p "$changed" '{token: $t, password: $p}')"
check "mot de passe changé par le lien" "$(api POST /api/auth/password-reset "" "$reset")" 204
check "ancien mot de passe refusé" "$(login "$invited" "$password")" 401
check "nouveau mot de passe accepté" "$(login "$invited" "$changed")" 200
check "même lien une seconde fois" "$(api POST /api/auth/password-reset "" "$reset")" 400
check "message du lien refusé" "$(field .error)" "$REJECTED"

echo "--- journaux des services"
api GET "/api/health?marqueur=invitation" "" "" > /dev/null
sleep 2
docker compose logs --no-color > "$work/all.log" 2>&1 || die "journaux illisibles"
# Sans le témoin, un journal vide passerait pour propre.
grep -q 'marqueur=invitation' "$work/all.log" || die "requête témoin absente des journaux"
leak() { # libellé, valeur
  local code=0
  [ -n "$2" ] || die "$1 : valeur vide, contrôle impossible"
  grep -qF -- "$2" "$work/all.log" || code=$?
  case "$code" in
    0) bad "$1 dans les journaux" ;;
    1) echo "OK : $1 absent des journaux" ;;
    *) die "journaux illisibles" ;;
  esac
}
leak "jeton de la commande d'invitation" "$invite_token"
leak "signupToken" "$signup_token"
leak "jeton de mot de passe" "$reset_token"
leak "session de l'inviteur" "$inviter_session"
leak "session de la personne invitée" "$invited_session"
leak "mot de passe" "$password"
leak "nouveau mot de passe" "$changed"

exit "$fail"
