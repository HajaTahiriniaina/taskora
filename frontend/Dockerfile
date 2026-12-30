# ---- Taskora Web (Angular 22) ----
FROM node:24-alpine@sha256:116b800c3754b440ee0aa3ed2f20f5bf3d99a554bfd9adeea09ea8017f6e85f5 AS build
WORKDIR /app
COPY package.json package-lock.json .npmrc ./
RUN npm ci --no-audit --no-fund
COPY . .
RUN npx ng build --configuration production

FROM nginx:1.29-alpine@sha256:5616878291a2eed594aee8db4dade5878cf7edcb475e59193904b198d9b830de
# Amonts : fichier persistant /etc/nginx/taskora-upstreams/upstreams.conf (volume « web_upstreams » de
# docker-compose.yml), créé au premier démarrage depuis ces valeurs (surchargées par l'environnement),
# puis seule source : commutation par « taskora-upstream set », sans recréation.
ENV IDENTITY_UPSTREAM=identity:8080 \
    IDENTITY_WRITE_FREEZE=off \
    BOARD_T1_UPSTREAM=board:8080 \
    BOARD_T2_UPSTREAM=board:8080 \
    BOARD_T3_UPSTREAM=board:8080 \
    BOARD_T4_UPSTREAM=board:8080 \
    BOARD_T5_UPSTREAM=board:8080 \
    ATTACHMENT_T1_UPSTREAM=attachment:8080 \
    ATTACHMENT_T2_UPSTREAM=attachment:8080 \
    ATTACHMENT_T3_UPSTREAM=attachment:8080 \
    ATTACHMENT_T4_UPSTREAM=attachment:8080 \
    TRASH_PURGE_OWNER=board \
    NOTIFICATION_T1_UPSTREAM=notification:8080 \
    NOTIFICATION_T2_UPSTREAM=notification:8080 \
    NOTIFICATION_T3_UPSTREAM=notification:8080 \
    IMPORT_T1_UPSTREAM=import:8080 \
    IMPORT_T2_UPSTREAM=import:8080 \
    API_GATEWAY_UPSTREAM=gateway:8080 \
    GATEWAY_LOGIN_LIMIT=off
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --chmod=0755 docker/taskora-upstream /usr/local/bin/taskora-upstream
COPY --chmod=0755 docker/15-taskora-upstreams.sh /docker-entrypoint.d/15-taskora-upstreams.sh
COPY --from=build /app/dist/frontend/browser /usr/share/nginx/html
# 80 : écoute publique ; 8088 : écoute interne du claim des invitations (U14) et du port de stockage
# de board-service (T4 d'attachment), jamais publiée par docker-compose.yml (documentaire).
EXPOSE 80 8088
