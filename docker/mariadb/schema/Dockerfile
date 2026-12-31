# Image « db-schema » (lot 4) : contrôle d'écart puis Flyway sur le schéma « taskora ».
# Contexte : docker/mariadb.   docker build -f docker/mariadb/schema/Dockerfile docker/mariadb
# Base : la même image que « database » (client MariaDB, bash, awk), même empreinte. Flyway et son JRE sont
# copiés de l'image officielle (amd64 et arm64). Rien n'est téléchargé hors registre.
FROM mariadb:11.8@sha256:e1d5495f445654134f226f55a41ce0da227116f6f27f283101f405c794d841fc

COPY --from=flyway/flyway:13.15.0@sha256:9066bae496d1a249a5e70d181e6cf9e0cf3541f7aa9c910c9be28c80cae2e824 /flyway /flyway
COPY --from=flyway/flyway:13.15.0@sha256:9066bae496d1a249a5e70d181e6cf9e0cf3541f7aa9c910c9be28c80cae2e824 /opt/java/openjdk /opt/java/openjdk

# Outils inutiles ici, chacun porteur de vulnérabilités HIGH : gosu (bibliothèque standard de Go), utilisé par la
# seule entrée de l'image MariaDB ; pilotes SQL Server et Google Cloud de Flyway (mssql-jdbc, guava).
# glibc et shadow-utils (CVE-2026-136270, CVE-2026-150246) : mise à niveau ciblée, à retirer quand l'image de base
# sera reconstruite.
RUN rm -f /usr/local/bin/gosu /flyway/drivers/mssql-jdbc-*.jar \
 && rm -rf /flyway/drivers/gcp \
 && apt-get -o Acquire::Retries=3 update \
 && apt-get install -y --no-install-recommends --only-upgrade libc6 libc-bin login passwd \
 && rm -rf /var/lib/apt/lists/*

# Dossier créé à part : « COPY --chmod » peut appliquer son mode au dossier parent qu'il crée.
RUN mkdir -p /taskora && chmod 0755 /taskora
# Référence figée à la construction : la version 1 du schéma.
COPY --chmod=0644 initdb.d/05-taskora-schema.sql /taskora/reference.sql
COPY --chmod=0755 migrations /taskora/migrations
COPY --chmod=0755 schema/db-schema.sh /usr/local/bin/db-schema

# Système de fichiers en lecture seule à l'exécution : tout ce que Java écrit va dans /tmp.
# REDGATE_DISABLE_TELEMETRY : toute valeur non vide coupe la télémétrie de Flyway (documentation Redgate).
ENV PATH="/flyway:${PATH}" \
    JAVA_HOME=/opt/java/openjdk \
    JAVA_ARGS="-Duser.home=/tmp" \
    HOME=/tmp \
    REDGATE_DISABLE_TELEMETRY=true

# La construction échoue si un outil attendu manque.
RUN command -v bash awk mariadb >/dev/null && test -x /flyway/flyway && "$JAVA_HOME/bin/java" -version

USER 999:999
ENTRYPOINT ["db-schema"]
CMD ["migrate"]
