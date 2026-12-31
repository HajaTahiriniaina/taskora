# syntax=docker/dockerfile:1
# attachment-service : image multi-étapes, exécution non root (A-ATT-7, A-ATT-8 ; docs/ci/requests/backend.md AT2, AT3).
# Contexte de build : services/  →  docker build -f attachment-service/Dockerfile services/

# ---------------------------------------------------------------- build
# JDK Temurin 25 + wrapper Maven (mêmes images épinglées que board-service et identity-service).
FROM eclipse-temurin:25-jdk@sha256:52caa0722fa695e3a66e032aaae9d3aac46662fdb8b63dfa81456050226eed75 AS build
WORKDIR /build
COPY mvnw pom.xml ./
COPY .mvn .mvn
COPY config/maven config/maven
# Les trois modules : le parent les déclare (attachment-service par le profil « attachment-module »,
# activé par la présence de son pom.xml, A-ATT-8). Seules les sources d'attachment-service sont copiées.
COPY identity-service/pom.xml identity-service/
COPY board-service/pom.xml board-service/
COPY attachment-service/pom.xml attachment-service/
COPY attachment-service/src/main attachment-service/src/main
# Miroir de Maven Central (CI seulement, vide par défaut) ; le wrapper est réessayé sur HTTP 429.
ARG MAVEN_MIRROR_URL=""
RUN --mount=type=cache,target=/root/.m2 sh config/maven/mvnw-retry.sh -B -ntp -q -pl attachment-service -am package -DskipTests -Dmaven.test.skip=true \
 && cp attachment-service/target/attachment-service-*.jar /build/app.jar \
 && java -Djarmode=tools -jar /build/app.jar extract --layers --launcher --destination /build/extracted

# ---------------------------------------------------------------- exécution
FROM eclipse-temurin:25-jre@sha256:dfc3c9a1ed9f76349636383b3d207457dbf79738a392d6318a02a4f893931658
# CVE-2026-136270 (glibc, HIGH, corrigé en 2.43-2ubuntu2.8) : l'étiquette 25-jre n'est pas encore
# reconstruite par Adoptium (digest du 09/12/2026 encore en 2.43-2ubuntu2.7). Mise à niveau ciblée des
# seuls paquets glibc ; sans effet une fois l'image de base reconstruite : retirer ce bloc à ce moment-là.
# CVE-2026-150246 (shadow-utils, HIGH, corrigé en 1:4.17.4-2ubuntu3.2) : même traitement pour passwd et
# login.defs.
RUN apt-get -o Acquire::Retries=3 update \
 && apt-get install -y --no-install-recommends --only-upgrade libc6 libc-bin libc-gconv-modules-extra locales passwd login.defs \
 && rm -rf /var/lib/apt/lists/*
# pebble (binaire Go de l'image de base Ubuntu, inutilisé par nos services) : CVE HIGH de la stdlib Go
# (CVE-2026-97044 et voisines), non corrigées au digest du 16/12/2026 (encore en go1.27.3).
RUN rm -f /usr/bin/pebble
# uid/gid 10003, distinct d'identity et de board (10001) : l'ACL du volume uploads (pilote local)
# ne vise que ce service. /tmp de l'image n'est PAS modifié (1777) : le volume disque attachment_tmp
# monté sur /tmp en reprend le mode à sa création (avis de Manuel §2.1).
RUN groupadd --system --gid 10003 attachment \
 && useradd --system --uid 10003 --gid attachment --no-create-home --shell /usr/sbin/nologin attachment
WORKDIR /app
COPY --from=build --chown=10003:10003 /build/extracted/dependencies/ ./
COPY --from=build --chown=10003:10003 /build/extracted/spring-boot-loader/ ./
COPY --from=build --chown=10003:10003 /build/extracted/snapshot-dependencies/ ./
COPY --from=build --chown=10003:10003 /build/extracted/application/ ./
USER 10003:10003
# 8080 : API (routée par nginx, tranche par tranche, à partir de T1) ; 8091 : gestion (/actuator/health, jamais publié).
EXPOSE 8080 8091
# Clé PUBLIQUE seule (volume jwt_public, copiée par le service jetable jwt-public) ; ni clé privée ni passphrase.
# JVM à 75 % de mem_limit (1g dans compose, justifié dans A-ATT-7) ; arrêt net sur OutOfMemoryError.
# Messages de la JVM sur l'erreur standard : la sortie standard est aux commandes, qui sont lues (SC-ATTACH-070).
# UsePerfData : son fichier de /tmp est pris par le service en marche quand une commande partage le volume.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError --enable-native-access=ALL-UNNAMED -XX:-UsePerfData -XX:+DisplayVMOutputToStderr -Xlog:disable -Xlog:all=warning:stderr" \
    JWT_PUBLIC_KEY_PATH=/run/taskora/jwt/public.pem
# Sans curl dans l'image JRE : requête HTTP minimale par /dev/tcp (bash). La santé ne dépend pas du stockage.
HEALTHCHECK --interval=10s --timeout=3s --start-period=40s --retries=5 \
  CMD bash -c 'exec 3<>/dev/tcp/127.0.0.1/8091 && printf "GET /actuator/health HTTP/1.0\r\nHost: localhost\r\n\r\n" >&3 && grep -q "\"UP\"" <&3'
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
# Révision du code de l'image (A-ATT-27 point 4), après les couches coûteuses : le cache reste valable.
ARG SOURCE_REVISION=""
LABEL org.opencontainers.image.revision="${SOURCE_REVISION:-unknown}"
