#!/usr/bin/env bash
# Doublures des e2e @tranches (docs/ci/requests/frontend-e2e-tranches.md) : faux service push et faux
# Trello, un nginx en TLS sur des réseaux internes. Mêmes recettes que les répétitions
# (docs/ops/scripts/rehearsal-notification-t2.sh ; rehearsal-import-t1.sh, PR #99). Pile jetable seulement.
#
#   e2e-doubles.sh prepare       écrit dans E2E_DOUBLES_DIR une autorité et un certificat jetables, le
#                                magasin de confiance des JVM et la configuration de nginx
#   e2e-doubles.sh check         les deux réseaux de sortie sont internes : aucune route vers Internet
#   e2e-doubles.sh proof         les deux doublures ont reçu les appels attendus (nombres seulement)
#
# Variables : E2E_DOUBLES_DIR (prepare) ; PROJECT (check, proof ; « taskora » refusé).
set -euo pipefail

fail() {
  echo "::error::$*" >&2
  exit 1
}

prepare() {
  local dir="${E2E_DOUBLES_DIR:?}" prive
  mkdir -p "$dir"
  prive="$(mktemp -d)"
  openssl req -x509 -newkey rsa:2048 -nodes -keyout "$prive/ca.key" -out "$dir/ca.crt" -days 2 \
    -subj /CN=taskora-e2e-ca 2> /dev/null || fail "autorité de test"
  openssl req -newkey rsa:2048 -nodes -keyout "$dir/srv.key" -out "$prive/srv.csr" \
    -subj /CN=taskora-e2e-doubles 2> /dev/null || fail "clé des doublures"
  printf 'subjectAltName=DNS:fcm.googleapis.com,DNS:api.trello.com,DNS:trello.com\n' > "$prive/san"
  openssl x509 -req -in "$prive/srv.csr" -CA "$dir/ca.crt" -CAkey "$prive/ca.key" -set_serial 1 \
    -out "$dir/srv.crt" -days 2 -extfile "$prive/san" 2> /dev/null || fail "certificat des doublures"
  rm -f "$prive/ca.key" "$prive/srv.csr" "$prive/san"
  rmdir "$prive"
  # Seule autorité admise par les deux JVM : un vrai service externe serait refusé.
  keytool -importcert -noprompt -alias e2e -file "$dir/ca.crt" -keystore "$dir/truststore.p12" \
    -storetype PKCS12 -storepass changeit > /dev/null 2>&1 || fail "magasin de confiance de test"
  cat > "$dir/doubles.conf" <<'CONF'
events {}
http {
  # Ni en-tête d'autorisation ni jeton : méthode, chemin, statut et en-têtes d'envoi push.
  log_format doubles '$host $request_method $uri $status enc=$http_content_encoding ttl=$http_ttl';
  access_log /dev/stdout doubles;
  ssl_certificate /doubles/srv.crt;
  ssl_certificate_key /doubles/srv.key;
  map $http_authorization $connu {
    default 0;
    # Clé ET jeton factices de frontend/e2e/support/tranches.ts.
    "~oauth_consumer_key=\"0123456789abcdef0123456789abcdef\", oauth_token=\"(jetonFactice){6}\"" 1;
  }
  # Comme un vrai service push : 401 sans signature VAPID (présence et forme ; signature non vérifiée).
  map $http_authorization $vapid {
    default 0;
    "~^vapid t=[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+, ?k=[A-Za-z0-9_-]{87}$" 1;
  }
  server {
    listen 443 ssl;
    server_name fcm.googleapis.com;
    if ($vapid = 0) { return 401; }
    location /fcm/send/refuse { return 403; }
    location /fcm/send/parti { return 410; }
    location /fcm/send/ { return 201; }
    location / { return 404; }
  }
  server {
    listen 443 ssl;
    server_name api.trello.com trello.com;
    default_type application/json;
    location = /1/members/me {
      if ($connu = 0) { return 401 '{}'; }
      return 200 '{"fullName":"Compte simulé","username":"simule"}';
    }
    location ~ ^/1/cards/[a-f0-9]+/attachments/[a-f0-9]+/download/absent {
      if ($connu = 0) { return 401 '{}'; }
      return 404 '{}';
    }
    location ~ ^/1/cards/[a-f0-9]+/attachments/[a-f0-9]+/download/ {
      if ($connu = 0) { return 401 '{}'; }
      default_type application/octet-stream;
      return 200 'fichier-simule';
    }
    location / { return 404 '{}'; }
  }
}
CONF
  chmod 755 "$dir"
  # Lus par nginx et par les uid 10004 et 10005 ; valeurs jetables, valables deux jours.
  chmod 644 "$dir/ca.crt" "$dir/srv.crt" "$dir/srv.key" "$dir/truststore.p12" "$dir/doubles.conf"
}

check() {
  local network internal
  for network in push_egress import-egress; do
    internal="$(docker network inspect -f '{{.Internal}}' "${PROJECT}_$network")" || fail "réseau $network introuvable"
    [ "$internal" = true ] || fail "réseau $network ouvert vers Internet"
  done
  echo "push_egress et import-egress : réseaux internes."
}

proof() {
  local id log status=0 label pattern n
  id="$(docker ps -q --filter "label=com.docker.compose.project=$PROJECT" --filter "label=com.docker.compose.service=e2e-doubles")"
  [ -n "$id" ] || fail "doublures non démarrées dans $PROJECT"
  log="$(docker logs "$id" 2>&1)" || fail "journal des doublures illisible"
  while IFS='|' read -r label pattern; do
    n="$(grep -cE "$pattern" <<< "$log" || true)"
    echo "$label : $n"
    [ "$n" -gt 0 ] || status=1
  done <<'LIST'
push accepté, chiffré|^fcm\.googleapis\.com POST /fcm/send/[^ ]+ 201 enc=aes128gcm ttl=[0-9]+$
push refusé|^fcm\.googleapis\.com POST /fcm/send/refuse[^ ]* 403
Trello, compte vérifié|^api\.trello\.com GET /1/members/me 200
Trello, identifiants refusés|^api\.trello\.com GET /1/members/me 401
Trello, fichier copié|trello\.com GET /1/cards/[^ ]+ 200
Trello, fichier absent|trello\.com GET /1/cards/[^ ]+ 404
LIST
  [ "$status" -eq 0 ] || fail "une doublure n'a pas reçu un appel attendu"
}

case "${1:-}" in
  prepare) prepare ;;
  check | proof)
    [ "${PROJECT:?}" != taskora ] || fail "PROJECT=taskora refusé : pile jetable exigée"
    "$1"
    ;;
  *) fail "usage : e2e-doubles.sh prepare | check | proof" ;;
esac
