# syntax=docker/dockerfile:1
# board-service : image multi-étapes, exécution non root (B-ADR-12, docs/ci/requests/backend.md).
# Contexte de build : services/  →  docker build -f board-service/Dockerfile services/

# ---------------------------------------------------------------- build
# JDK Temurin 25 + wrapper Maven (mêmes images épinglées qu'identity-service).
FROM eclipse-temurin:25-jdk@sha256:52caa0722fa695e3a66e032aaae9d3aac46662fdb8b63dfa81456050226eed75 AS build
WORKDIR /build
COPY mvnw pom.xml ./
COPY .mvn .mvn
COPY config/maven config/maven
COPY identity-service/pom.xml identity-service/
COPY board-service/pom.xml board-service/
COPY board-service/src board-service/src
# Miroir de Maven Central (CI seulement, vide par défaut) ; le wrapper est réessayé sur HTTP 429.
ARG MAVEN_MIRROR_URL=""
RUN --mount=type=cache,target=/root/.m2 sh config/maven/mvnw-retry.sh -B -ntp -q -pl board-service -am package -DskipTests \
 && cp board-service/target/board-service-*.jar /build/app.jar \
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
RUN groupadd --system --gid 10001 board \
 && useradd --system --uid 10001 --gid board --no-create-home --shell /usr/sbin/nologin board
WORKDIR /app
COPY --from=build --chown=10001:10001 /build/extracted/dependencies/ ./
COPY --from=build --chown=10001:10001 /build/extracted/spring-boot-loader/ ./
COPY --from=build --chown=10001:10001 /build/extracted/snapshot-dependencies/ ./
COPY --from=build --chown=10001:10001 /build/extracted/application/ ./
USER 10001:10001
# 8080 : API (routée par nginx, tranche par tranche) ; 8091 : management (/actuator/health, jamais publié).
EXPOSE 8080 8091
# Clé PUBLIQUE seule, montée en lecture seule (volume jwt_keys) ; ni clé privée ni passphrase (B-ADR-2).
# Pas d'appel natif (FFM) dans board-service : --enable-native-access n'est pas nécessaire (contrairement
# à identity, qui charge libcrypt pour bcrypt).
# Tas à 60 % de mem_limit (1024m dans compose, soit environ 614 Mio ; I-ADR-11) : à 75 % le tas suivait la
# limite et le pic cumulé de SC-IMPORT-050 dépassait 921 Mio faute de marge hors tas.
# Messages de la JVM sur l'erreur standard : la sortie standard est aux commandes, qui sont lues (SC-ATTACH-070).
# UsePerfData : son fichier de /tmp est pris par le service en marche quand une commande partage le volume.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+ExitOnOutOfMemoryError -XX:-UsePerfData -XX:+DisplayVMOutputToStderr -Xlog:disable -Xlog:all=warning:stderr" \
    JWT_PUBLIC_KEY_PATH=/run/taskora/jwt/public.pem
# Sans curl dans l'image JRE : requête HTTP minimale par /dev/tcp (bash).
HEALTHCHECK --interval=10s --timeout=3s --start-period=40s --retries=5 \
  CMD bash -c 'exec 3<>/dev/tcp/127.0.0.1/8091 && printf "GET /actuator/health HTTP/1.0\r\nHost: localhost\r\n\r\n" >&3 && grep -q "\"UP\"" <&3'
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
