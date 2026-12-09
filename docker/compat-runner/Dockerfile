# Conteneur d'exécution des tests JUnit « compat » d'attachment-service (attachment-compat en CI, piles
# jetables taskora-att-t0-* en local) : JDK du build + client Docker et Compose (binaires statiques).
# Il est attaché au réseau « backend » du projet compose : l'émulateur S3 (http://s3:9090), Symfony
# (http://api:80), nginx (http://web:80 et :8088) et attachment-service y ont la MÊME adresse que pour
# api et attachment (URL présignées comparables), sans publier l'émulateur. Pilote local : le volume
# « uploads » du projet y est monté. StorageInteropCompatTest lance « docker compose -p <projet> exec »
# (socket Docker monté). Maven hors ligne (-o) : dépôt local préchauffé avant le démarrage.
# Jamais utilisé en exploitation ; aucun secret dans l'image.
FROM docker:29-cli@sha256:f65e9c50deb9606383e317aabf6ea5336a5e81721ff038de7ec988b998a6336c AS docker-cli

FROM eclipse-temurin:25-jdk@sha256:52caa0722fa695e3a66e032aaae9d3aac46662fdb8b63dfa81456050226eed75
COPY --from=docker-cli /usr/local/bin/docker /usr/local/bin/docker
COPY --from=docker-cli /usr/local/libexec/docker/cli-plugins/docker-compose /usr/local/libexec/docker/cli-plugins/docker-compose
