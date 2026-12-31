#!/usr/bin/env bash
# Configuration de production JETABLE pour la CI : .env (secrets aléatoires) et legal.json factice.
# Refuse hors CI et n'écrase jamais un fichier existant.
# Usage : ci-env.sh <dépôt> <préfixe d'images>
set -euo pipefail

[ "${CI:-}" = true ] || { echo "ci-env.sh : réservé à la CI" >&2; exit 1; }
repo="${1:?dépôt}"
prefix="${2:?préfixe d images}"
env_file="$repo/.env"
legal="$repo/legal.json"
[ ! -e "$env_file" ] && [ ! -e "$legal" ] || { echo "ci-env.sh : .env ou legal.json existe déjà" >&2; exit 1; }

printf '%s\n' '{"editorName":"Exemple","editorAddress":"1 rue Exemple","contactEmail":"contact@exemple.test",' \
  '"publicationDirector":"Exemple","hostName":"Exemple","hostAddress":"2 rue Exemple","hostContact":"contact@exemple.test",' \
  '"logRetention":"Exemple","backupRetention":"Exemple","legalBasis":"Exemple","supervisoryAuthority":"Exemple",' \
  '"dataCountry":"Exemple","requestDelay":"Exemple"}' > "$legal"

umask 077
{
  echo "COMPOSE_PROJECT_NAME=taskora-ci-prod"
  echo "COMPOSE_FILE=docker-compose.yml:docker-compose.attachment-local.yml:docker-compose.import-egress.yml:docker-compose.notification-egress.yml:docker-compose.prod.yml:docker-compose.prod.attachment-local.yml:docker-compose.images.yml"
  echo "COMPOSE_PROFILES=identity,board,attachment,notification,import,gateway"
  echo "TASKORA_DOMAIN=taskora.exemple.test"
  echo "TASKORA_PUBLIC_URL=https://taskora.exemple.test"
  echo "TASKORA_ACME_EMAIL=internal"
  echo "TASKORA_DOMAINE_FICTIF=oui"
  # Mode public : la pile de CI crée ses comptes par l'API, sans lien d'invitation.
  echo "TASKORA_REGISTRATION=public"
  echo "TASKORA_PUBLIC_REGISTRATION_ACCEPTED=oui"
  echo "TASKORA_LEGAL_FILE=$legal"
  echo "TASKORA_IMAGE_PREFIX=$prefix"
  echo "TASKORA_LOGIN_MAX_FAILURES_PER_IP=15"
  echo "STORAGE_DRIVER=local"
  echo "NOTIFICATION_INTERNAL_URL=http://web:8088"
  echo "STORAGE_INTERNAL_URL=http://web:8088"
  echo "BOARD_GRANT_COMMENT_FILES=on"
  echo "BOARD_GRANT_TRELLO_IMPORT=on"
  echo "ATTACHMENT_GRANT_TRELLO_FILES=on"
  for name in DB_PASSWORD DB_ROOT_PASSWORD IDENTITY_DB_PASSWORD BOARD_DB_PASSWORD ATTACHMENT_DB_PASSWORD \
    NOTIFICATION_DB_PASSWORD IMPORT_DB_PASSWORD JWT_PASSPHRASE INTERNAL_SECRET_IDENTITY_TO_BOARD \
    INTERNAL_SECRET_BOARD_TO_ATTACHMENT INTERNAL_SECRET_BOARD_TO_NOTIFICATION INTERNAL_SECRET_IMPORT_TO_BOARD \
    INTERNAL_SECRET_IMPORT_TO_ATTACHMENT SIGNUP_INVITE_SECRET; do
    echo "$name=$(openssl rand -hex 32)"
  done
} > "$env_file"
echo "ci-env.sh : configuration jetable écrite"
