# Outillage jetable du profil attachment (avis de Manuel §1.5 et §3 ; AT3 points 2 et 3) :
#   jwt-keys     crée la paire de clés JWT si elle manque (retrait de Symfony, voir jwt-keys.sh ; câblage
#                en compose : service jwt-keys de docker-compose.yml) ;
#   jwt-public   copie public.pem du volume jwt_keys vers le volume jwt_public (attachment ne monte
#                jamais jwt_keys, qui contient aussi private.pem en mode 644) ;
#   uploads-acl  ACL POSIX (surcouche attachment-local) : l'uid 10003 d'attachment-service lit, écrit et
#                supprime dans le volume uploads, y compris dans les dossiers AAAA/MM créés par api (root).
# Exécutés avec network_mode: none, système de fichiers en lecture seule, capacités minimales.
# Seul jwt-keys lit un secret (JWT_PASSPHRASE, par l'environnement) et écrit une clé privée.
FROM alpine:3.24@sha256:f59abe656b692d901e184be3445e084786602108599d2a51d229c0f5a48c71bf
# HIGH corrigées après l'image de base du 05/11/2026 : busybox (CVE-2026-140044, CVE-2026-38754, CVE-2026-124747) et
# OpenSSL (CVE-2026-107494, CVE-2026-124709). Retirer la mise à niveau quand l'image de base sera reconstruite.
RUN apk upgrade --no-cache busybox busybox-binsh ssl_client libcrypto3 libssl3 \
 && apk add --no-cache acl openssl
COPY jwt-keys.sh /usr/local/bin/jwt-keys
