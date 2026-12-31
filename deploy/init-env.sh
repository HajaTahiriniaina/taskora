#!/bin/bash
# Écrit d'un coup le .env de production, complet, à partir de .env.production.example (docs/production.md, §6) :
# tous les secrets et la paire VAPID sont créés ici, rien de secret n'est affiché.
# Usage : deploy/init-env.sh --domaine <nom> --email <adresse> --github <compte>
#           (--bucket <bucket des fichiers> [--region eu-west-3] | --fichiers-locaux)
#           [--bucket-copies <bucket des copies>] [--region-copies <région>]
# Ce qui manque est demandé. Les clés S3 et les adresses d'alerte sont toujours demandées, sans s'afficher
# (ou lues dans l'environnement : ATTACHMENT_AWS_*, BACKUP_S3_*, BACKUP_PING_URL, MONITOR_PING_URL).
# N'écrase jamais un .env. Compatible bash 3.2.
set -euo pipefail
umask 077

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
MODEL="$ROOT/.env.production.example"
OUT="$ROOT/.env"
die() {
  echo "init-env.sh: ERREUR : $*" >&2
  exit 1
}

domain="" email="" github="" bucket="" region="" copies="" copies_region="" local_files=""
while [ "$#" -gt 0 ]; do
  case "$1" in
    --fichiers-locaux) local_files=oui; shift; continue ;;
    --domaine) domain="${2:-}" ;;
    --email) email="${2:-}" ;;
    --github) github="${2:-}" ;;
    --bucket) bucket="${2:-}" ;;
    --region) region="${2:-}" ;;
    --bucket-copies) copies="${2:-}" ;;
    --region-copies) copies_region="${2:-}" ;;
    --sortie) OUT="${2:-}" ;;
    *) die "option inconnue : $1 (usage : en tête de deploy/init-env.sh)" ;;
  esac
  shift 2 || die "valeur manquante"
done
command -v openssl > /dev/null || die "openssl est nécessaire"
[ ! -e "$OUT" ] || die "$OUT existe déjà : le garder, ou le déplacer soi-même avant de recommencer"

terminal=""
[ ! -t 0 ] || terminal=oui
ask() { # variable, question
  local answer
  if [ -z "${!1}" ] && [ -n "$terminal" ]; then
    read -r -p "$2 : " answer
    printf -v "$1" '%s' "$answer"
  fi
}
ask_hidden() { # variable d'environnement, question
  local answer
  if [ -z "${!1:-}" ] && [ -n "$terminal" ]; then
    read -rs -p "$2 (rien ne s'affiche) : " answer
    echo
    printf -v "$1" '%s' "$answer"
  fi
}
valid() { # option, valeur, motif, forme attendue
  [[ "$2" =~ $3 ]] || die "$1 : $4"
}
# Valeurs que docker compose lirait autrement qu'écrites.
key() { # variable
  [ -n "${!1:-}" ] || die "$1 absente"
  [[ "${!1}" =~ ^[A-Za-z0-9/+=_.-]+$ ]] || die "$1 contient un caractère inattendu"
}

BUCKET_FORM='^[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]$'
ask domain "Nom du site, sans https:// (ex. vps-1234.hebergeur.net ou monsite.duckdns.org)"
valid --domaine "$domain" '^[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)*\.[A-Za-z][A-Za-z0-9-]+$' "un nom de domaine, pas une adresse IP"
ask email "Votre adresse e-mail (certificat HTTPS, notifications)"
valid --email "$email" '^[^[:space:]@"$#\\]+@[A-Za-z0-9.-]+\.[A-Za-z]+$' "une adresse e-mail"
ask github "Compte GitHub qui publie les images"
valid --github "$github" '^[A-Za-z0-9-]+$' "un nom de compte GitHub"
if [ -z "$local_files" ]; then
  ask bucket "Bucket S3 des fichiers joints"
  valid --bucket "$bucket" "$BUCKET_FORM" "un nom de bucket (ou --fichiers-locaux)"
  region="${region:-eu-west-3}"
  valid --region "$region" '^[a-z0-9-]+$' "une région AWS (ex. eu-west-3)"
  ask_hidden ATTACHMENT_AWS_ACCESS_KEY_ID "Clé des fichiers, AccessKeyId"
  ask_hidden ATTACHMENT_AWS_SECRET_ACCESS_KEY "Clé des fichiers, SecretAccessKey"
  key ATTACHMENT_AWS_ACCESS_KEY_ID
  key ATTACHMENT_AWS_SECRET_ACCESS_KEY
fi
ask copies "Bucket S3 des copies de sauvegarde (vide : aucune copie hors du serveur)"
if [ -n "$copies" ]; then
  valid --bucket-copies "$copies" "$BUCKET_FORM" "un nom de bucket"
  [ "$copies" != "$bucket" ] || die "--bucket-copies : un autre bucket que celui des fichiers"
  copies_region="${copies_region:-${region:-eu-west-3}}"
  valid --region-copies "$copies_region" '^[a-z0-9-]+$' "une région AWS (ex. eu-west-3)"
  ask_hidden BACKUP_S3_ACCESS_KEY_ID "Clé des copies, AccessKeyId"
  ask_hidden BACKUP_S3_SECRET_ACCESS_KEY "Clé des copies, SecretAccessKey"
  key BACKUP_S3_ACCESS_KEY_ID
  key BACKUP_S3_SECRET_ACCESS_KEY
  ask_hidden BACKUP_PING_URL "Adresse d'alerte des copies (vide : aucune)"
fi
ask_hidden MONITOR_PING_URL "Adresse d'alerte du serveur (vide : aucune)"

put() { printf -v "V_$1" '%s' "$2"; } # variable du modèle, valeur
put TASKORA_IMAGE_PREFIX "ghcr.io/$(printf '%s' "$github" | tr '[:upper:]' '[:lower:]')/taskora"
put TASKORA_DOMAIN "$domain"
put TASKORA_PUBLIC_URL "https://$domain"
put TASKORA_ACME_EMAIL "$email"
put NOTIFICATION_VAPID_SUBJECT "mailto:$email"
if [ -n "$local_files" ]; then
  put STORAGE_DRIVER local
  put COMPOSE_FILE "$(sed -n 's/^COMPOSE_FILE=//p' "$MODEL" \
    | sed -e 's/docker-compose.attachment-s3.yml/docker-compose.attachment-local.yml/' \
      -e 's/docker-compose.prod.yml/&:docker-compose.prod.attachment-local.yml/')"
  for name in AWS_S3_REGION AWS_S3_BUCKET AWS_S3_PREFIX ATTACHMENT_AWS_ACCESS_KEY_ID \
    ATTACHMENT_AWS_SECRET_ACCESS_KEY TASKORA_STORAGE_ORIGIN; do put "$name" ""; done
else
  put AWS_S3_BUCKET "$bucket"
  put AWS_S3_REGION "$region"
  put ATTACHMENT_AWS_ACCESS_KEY_ID "$ATTACHMENT_AWS_ACCESS_KEY_ID"
  put ATTACHMENT_AWS_SECRET_ACCESS_KEY "$ATTACHMENT_AWS_SECRET_ACCESS_KEY"
  put TASKORA_STORAGE_ORIGIN "https://$bucket.s3.$region.amazonaws.com"
fi
if [ -n "$copies" ]; then
  put BACKUP_S3_REPOSITORY "s3:https://s3.$copies_region.amazonaws.com/$copies/taskora"
  put BACKUP_S3_REGION "$copies_region"
  put BACKUP_S3_ACCESS_KEY_ID "$BACKUP_S3_ACCESS_KEY_ID"
  put BACKUP_S3_SECRET_ACCESS_KEY "$BACKUP_S3_SECRET_ACCESS_KEY"
  put BACKUP_PASSWORD "$(openssl rand -hex 32)"
  put BACKUP_PING_URL "${BACKUP_PING_URL:-}"
fi
put MONITOR_PING_URL "${MONITOR_PING_URL:-}"

# Paire VAPID (P-256) : point public de 65 octets et clé privée de 32, en base64url sans « = ».
base64url() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
pem="$(openssl ecparam -name prime256v1 -genkey -noout)"
put NOTIFICATION_VAPID_PUBLIC_KEY "$(openssl ec -pubout -outform DER 2> /dev/null <<< "$pem" | tail -c 65 | base64url)"
put NOTIFICATION_VAPID_PRIVATE_KEY "$(openssl ec -outform DER 2> /dev/null <<< "$pem" | dd bs=1 skip=7 count=32 2> /dev/null | base64url)"
[ "${#V_NOTIFICATION_VAPID_PUBLIC_KEY}" = 87 ] && [ "${#V_NOTIFICATION_VAPID_PRIVATE_KEY}" = 43 ] \
  || die "paire VAPID non créée (openssl)"

part="$(mktemp "$OUT.XXXXXX")"
trap 'rm -f "$part"' EXIT
while IFS= read -r line; do
  if [[ "$line" =~ ^([A-Z][A-Z0-9_]*)=(.*)$ ]]; then
    name="${BASH_REMATCH[1]}"
    value="V_$name"
    if [ -n "${!value+x}" ]; then
      line="$name=${!value}"
    elif [[ "${BASH_REMATCH[2]}" == change_me* ]]; then
      line="$name=$(openssl rand -hex 32)"
    fi
  fi
  printf '%s\n' "$line"
done < "$MODEL" > "$part"
if grep '^[A-Z].*change_me' "$part" > /dev/null; then die "le modèle contient une valeur que ce script ne connaît pas"; fi
# « ln » refuse d'écraser, même si un .env vient d'apparaître.
ln "$part" "$OUT" || die "$OUT non écrit"
echo "init-env.sh: $OUT écrit (droits 600). En garder une copie HORS du serveur : il n'est dans aucune sauvegarde."
echo "Ensuite : legal.json, puis deploy/check-config.sh"
