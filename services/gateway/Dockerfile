# syntax=docker/dockerfile:1
# gateway (G-ADR-9) : image multi-étapes, exécution non root.
# Contexte de build : services/  →  docker build -f gateway/Dockerfile services/

# ---------------------------------------------------------------- build
FROM eclipse-temurin:25-jdk@sha256:52caa0722fa695e3a66e032aaae9d3aac46662fdb8b63dfa81456050226eed75 AS build
WORKDIR /build
COPY mvnw pom.xml ./
COPY .mvn .mvn
COPY config/maven config/maven
COPY security-jwt/pom.xml security-jwt/
COPY gateway/pom.xml gateway/
# Réacteur complet : services/pom.xml déclare aussi identity-service et board-service (poms seuls).
COPY identity-service/pom.xml identity-service/
COPY board-service/pom.xml board-service/
COPY security-jwt/src security-jwt/src
COPY gateway/src gateway/src
# Miroir de Maven Central (CI seulement, vide par défaut) ; le wrapper est réessayé sur HTTP 429.
ARG MAVEN_MIRROR_URL=""
RUN --mount=type=cache,target=/root/.m2 sh config/maven/mvnw-retry.sh -B -ntp -q -pl gateway -am package -DskipTests \
 && cp gateway/target/gateway-*.jar /build/app.jar \
 && java -Djarmode=tools -jar /build/app.jar extract --layers --launcher --destination /build/extracted

# ---------------------------------------------------------------- exécution
FROM eclipse-temurin:25-jre@sha256:dfc3c9a1ed9f76349636383b3d207457dbf79738a392d6318a02a4f893931658
# CVE-2026-136270 (glibc) : mise à niveau ciblée, comme identity-service (retirer avec l'image de base corrigée).
# CVE-2026-150246 (shadow-utils, HIGH, corrigé en 1:4.17.4-2ubuntu3.2) : même traitement pour passwd et
# login.defs.
RUN apt-get update \
 && apt-get install -y --no-install-recommends --only-upgrade libc6 libc-bin libc-gconv-modules-extra locales passwd login.defs \
 && rm -rf /var/lib/apt/lists/*
# pebble (binaire Go de l'image de base, inutilisé) : CVE HIGH de la stdlib Go.
RUN rm -f /usr/bin/pebble
RUN groupadd --system --gid 10001 gateway \
 && useradd --system --uid 10001 --gid gateway --no-create-home --shell /usr/sbin/nologin gateway
WORKDIR /app
COPY --from=build --chown=10001:10001 /build/extracted/dependencies/ ./
COPY --from=build --chown=10001:10001 /build/extracted/spring-boot-loader/ ./
COPY --from=build --chown=10001:10001 /build/extracted/snapshot-dependencies/ ./
COPY --from=build --chown=10001:10001 /build/extracted/application/ ./
USER 10001:10001
# Réseau backend seulement (derrière nginx) : aucun port publié.
EXPOSE 8080
# Clé publique montée en lecture seule (volume jwt_keys), fichier d'amonts en lecture seule
# (volume web_upstreams) ; seul /tmp est inscriptible (système de fichiers en lecture seule).
# Mémoire (G-ADR-15) : tas et tampons directs bornés ensemble sous la limite du conteneur. Transport NIO :
# aucune bibliothèque native de Netty n'est extraite dans /tmp.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=40 -XX:MaxDirectMemorySize=128m -Dio.netty.transport.noNative=true -XX:+ExitOnOutOfMemoryError -Djava.io.tmpdir=/tmp" \
    JWT_PUBLIC_KEY_PATH=/run/taskora/jwt/public.pem \
    GATEWAY_UPSTREAMS_FILE=/run/taskora-switches/upstreams.conf \
    GATEWAY_UPSTREAMS_POLL=2s \
    GATEWAY_RESPONSE_TIMEOUT=300s \
    GATEWAY_LOGIN_LIMIT_ENABLED=false
# Sans curl dans l'image JRE : requête HTTP minimale par /dev/tcp (bash).
HEALTHCHECK --interval=10s --timeout=3s --start-period=40s --retries=5 \
  CMD bash -c 'exec 3<>/dev/tcp/127.0.0.1/8080 && printf "GET /actuator/health HTTP/1.0\r\nHost: localhost\r\n\r\n" >&3 && grep -q "\"UP\"" <&3'
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
# Commit des sources, relu par go-gateway.sh sur le conteneur ; « unknown » si non fourni. En fin d'image :
# aucune couche coûteuse après.
ARG SOURCE_REVISION=""
LABEL org.opencontainers.image.revision="${SOURCE_REVISION:-unknown}"
