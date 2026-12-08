# Outillage jetable du profil attachment (avis de Manuel §1.5 et §3 ; AT3 points 2 et 3) :
#   jwt-public   copie public.pem du volume jwt_keys vers le volume jwt_public (attachment ne monte
#                jamais jwt_keys, qui contient aussi private.pem en mode 644) ;
#   uploads-acl  ACL POSIX (surcouche attachment-local) : l'uid 10003 d'attachment-service lit, écrit et
#                supprime dans le volume uploads, y compris dans les dossiers AAAA/MM créés par api (root).
# Exécutés avec network_mode: none, système de fichiers en lecture seule, capacités minimales.
# Aucun secret n'est lu ni écrit ici.
FROM alpine:3.24@sha256:f59abe656b692d901e184be3445e084786602108599d2a51d229c0f5a48c71bf
RUN apk add --no-cache acl
