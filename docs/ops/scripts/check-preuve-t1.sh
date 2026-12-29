#!/bin/bash
# Atteste l'essai dans le navigateur d'identity et de board-T1 (commandes-gateway.md §4), avant de s'appuyer
# sur leurs lignes du registre. LECTURE SEULE : journaux de web, identity et board, amonts, et deux requêtes
# anonymes. Aucun contenu, jeton ni adresse n'est affiché.
# Usage : check-preuve-t1.sh [MINUTES]   (défaut 15 : durée écoulée depuis le début de l'essai)
# Code de sortie : 0 conforme ; 2 essai incomplet (finir les gestes et relancer) ; 1 rouge.
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
MIN="${1:-15}"
case "$MIN" in '' | *[!0-9]* | 0) echo "usage : check-preuve-t1.sh [MINUTES]"; exit 1 ;; esac
export D="${D_PREUVE:-$HOME/taskora-backups/preuve-t1}"
# shellcheck source=session.sh
. "$OPS/session.sh" || exit 1
ko=0
incomplet=0
bad() { echo "ROUGE : $*"; ko=1; }

if A=$(amonts) && [ -n "$A" ]; then
  for k in IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 API_GATEWAY_UPSTREAM=legacy; do
    # Clé de la gateway absente ou vide : rien n'est routé vers elle, ce n'est pas un écart.
    [ "$k" != API_GATEWAY_UPSTREAM=legacy ] || grep -q '^API_GATEWAY_UPSTREAM=.' <<< "$A" || continue
    grep -qx "$k" <<< "$A" || bad "route attendue absente : $k"
  done
else bad "amonts illisibles"; fi

# Sans jeton, seul Spring Security répond 401 avec ces trois en-têtes ; Symfony n'en pose aucun sur son refus.
# Pas de « Pragma » : le point d'entrée d'identity et de board pose déjà « Cache-Control » (comme Symfony), et
# Spring Security n'ajoute alors ni Pragma ni Expires.
for p in /api/me /api/boards; do
  h=$(curl -s -m 5 -D - -o /dev/null "$BASE$p" | tr -d '\r') || h=""
  spring=1
  grep -qE '^HTTP/[0-9.]+ 401( |$)' <<< "$h" || spring=0
  for e in 'x-content-type-options: nosniff' 'x-xss-protection: 0' 'x-frame-options: deny'; do
    grep -qix "$e" <<< "$h" || spring=0
  done
  [ "$spring" = 1 ] || bad "$p : la réponse ne vient pas d'un service Spring"
done

if w=$(docker logs --since "${MIN}m" "$PROJET-web-1" 2>&1); then
  # Les requêtes « curl » (sondes, contrôles) ne sont pas un essai.
  nav=$(grep -vE '" "curl/[^"]*" rt=' <<< "$w")
  while IFS='|' read -r geste motif; do
    n=$(grep -cE "\"$motif HTTP/[0-9.]+\" 200 " <<< "$nav")
    echo "essai | $geste : $n"
    [ "$n" -ge 1 ] || incomplet=1
  done << 'FIN'
connexion (identity)|POST /api/auth/login
profil enregistré (identity)|PATCH /api/me
accueil, tableaux (board)|GET /api/boards
tableau ouvert (board)|GET /api/boards/[0-9]+
tableau renommé (board)|PATCH /api/boards/[0-9]+
FIN
  x=$(grep -cE '" 5[0-9]{2} ' <<< "$w")
  echo "web sur $MIN min : 5xx : $x"
  [ "$x" = 0 ] || bad "$x réponses 5xx"
else bad "journal de web illisible (docker logs)"; fi

for s in identity board; do
  if l=$(docker logs --since "${MIN}m" "$PROJET-$s-1" 2>&1); then
    n=$(grep -cE ' ERROR |java\.lang\.OutOfMemoryError' <<< "$l")
    echo "$s : ERROR : $n"
    [ "$n" = 0 ] || bad "$n lignes d'erreur dans $s"
  else bad "journal de $s illisible (docker logs)"; fi
done

[ "$ko" = 0 ] || { echo "PREUVE identity et board-T1 : NON CONFORME"; exit 1; }
[ "$incomplet" = 0 ] || { echo "ESSAI INCOMPLET : finir les gestes et relancer"; exit 2; }
echo "PREUVE identity et board-T1 : CONFORME"
