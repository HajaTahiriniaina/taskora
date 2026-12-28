#!/bin/bash
# Retour arrière de la gateway : tout /api/ de nouveau relayé par nginx aux amonts des tranches.
# Une seule clé : API_GATEWAY_UPSTREAM=legacy. Aucune donnée, aucun service recréé ; marche gateway arrêtée
# ou figée. Appelé par go-gateway.sh et check-gateway.sh ; lançable seul : bash retour-gateway.sh
# Ininterruptible : Ctrl-C (même double) et fermeture du terminal sont ignorés.
# Code 0 : retour confirmé et /api/ répond ; 1 : à vérifier à la main.
set -u -o pipefail
trap '' INT TERM HUP QUIT PIPE
OPS=$(cd "$(dirname "$0")" && pwd)
export D="${D_GATEWAY:-$HOME/taskora-backups/bascule-gateway}"
# shellcheck source=session.sh
. "$OPS/session.sh" || { echo "RETOUR NON FAIT (session.sh). Lancer à la main, depuis le checkout : docker compose exec -T web taskora-upstream set API_GATEWAY_UPSTREAM=legacy"; exit 1; }
# shellcheck source=commun-gateway.sh
. "$OPS/commun-gateway.sh" || { echo "RETOUR NON FAIT (commun-gateway.sh). Lancer à la main, depuis le checkout : docker compose exec -T web taskora-upstream set API_GATEWAY_UPSTREAM=legacy"; exit 1; }

echo "== RETOUR ARRIERE (API_GATEWAY_UPSTREAM=legacy)"
ok=0
for _ in 1 2 3; do
  r=$(hors docker compose exec -T web taskora-upstream set API_GATEWAY_UPSTREAM=legacy 2>&1)
  echo "$r"
  if a=$(hors docker compose exec -T web taskora-upstream show 2> /dev/null) && grep -qx 'API_GATEWAY_UPSTREAM=legacy' <<< "$a"; then
    ok=1
    break
  fi
  sleep 2
done
if [ "$ok" != 1 ]; then
  echo "RETOUR NON CONFIRME. Lancer à la main : $RETOUR_CMD"
  exit 1
fi
h=$(hors curl -s -m 5 -o /dev/null -w '%{http_code}' "$BASE/api/health")
b=$(hors curl -s -m 5 -o /dev/null -w '%{http_code}' "$BASE/api/boards")
echo "après retour : /api/health $h, /api/boards sans jeton $b"
echo "tout /api/ est de nouveau relayé aux tranches par nginx."
if ! sonde_gateway; then
  echo "La gateway ne répond pas (arrêtée ou figée). Les requêtes parties avant le retour peuvent attendre"
  echo "jusqu'à 300 s ; pour les libérer (elles recevront 502) : docker compose --profile gateway kill gateway"
fi
[ "$h" = 200 ] && [ "$b" = 401 ] || { echo "RETOUR fait mais /api/ ne répond pas comme attendu : transmettre cette sortie"; exit 1; }
echo "Puis, vous seul : API_GATEWAY_UPSTREAM=legacy dans le .env racine."
