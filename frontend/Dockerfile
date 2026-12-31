# ---- Taskora Web (Angular 22) ----
FROM node:24-alpine@sha256:116b800c3754b440ee0aa3ed2f20f5bf3d99a554bfd9adeea09ea8017f6e85f5 AS build
WORKDIR /app
COPY package.json package-lock.json .npmrc ./
RUN npm ci --no-audit --no-fund
COPY . .
RUN npx ng build --configuration production

# nginx 1.30.9, branche stable ; avis de sécurité : https://nginx.org/en/security_advisories.html
FROM nginx:1.30-alpine@sha256:83cc137be6094da4a311e2882a048eb15d463ff06250f4c05dd611d27468bdce
# CVE-2026-140044, CVE-2026-38754 et CVE-2026-124747 (busybox, HIGH, corrigés en 1.37.0-r35) : image de base du
# 09/12/2026 encore en r31. Mise à niveau ciblée : retirer cette ligne quand l'image de base sera reconstruite.
RUN apk upgrade --no-cache busybox busybox-binsh ssl_client
# Commutations : fichier persistant /etc/nginx/taskora-upstreams/upstreams.conf (volume « web_upstreams » de
# docker-compose.yml), créé au premier démarrage depuis ces valeurs (surchargées par l'environnement),
# puis seule source : commutation par « taskora-upstream set », sans recréation. Les adresses des services
# sont fixes, dans nginx.conf.
ENV TRASH_PURGE_OWNER=board \
    API_GATEWAY_UPSTREAM=gateway:8080 \
    GATEWAY_LOGIN_LIMIT=off
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --chmod=0755 docker/taskora-upstream /usr/local/bin/taskora-upstream
COPY --chmod=0755 docker/15-taskora-upstreams.sh /docker-entrypoint.d/15-taskora-upstreams.sh
# En-têtes de sécurité et CSP de l'application, écrits au démarrage (TASKORA_STORAGE_ORIGIN).
COPY --chmod=0755 docker/16-taskora-headers.sh /docker-entrypoint.d/16-taskora-headers.sh
COPY --from=build /app/dist/frontend/browser /usr/share/nginx/html
# 80 : écoute publique ; 8088 : écoute interne du claim des invitations (U14) et du port de stockage
# de board-service (T4 d'attachment), jamais publiée par docker-compose.yml (documentaire).
EXPOSE 80 8088
