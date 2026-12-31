#!/bin/bash
# Contrôle de la configuration de production avant tout démarrage (SC-PROD-201, 304 et 510).
# Usage : deploy/check-config.sh [fichier .env]   (défaut : .env à la racine du dépôt)
# Code 0 : configuration complète ; 1 : refus, un message par défaut constaté ; 2 : usage.
# Nomme les variables et les champs fautifs, JAMAIS leur valeur. Comme docker compose, une variable de
# l'environnement du shell prime sur le fichier. Compatible bash 3.2.
set -euo pipefail
set -f # aucune valeur n'est développée en noms de fichiers

# shellcheck source=deploy/commun.sh
. "$(dirname "$0")/commun.sh"
[ "$#" -le 1 ] || { echo "usage : check-config.sh [fichier .env]" >&2; exit 2; }
ENV_FILE="${1:-$ROOT/.env}"
[ -r "$ENV_FILE" ] || { echo "configuration illisible : $ENV_FILE (copier .env.production.example)" >&2; exit 2; }
ENV_DIR="$(cd "$(dirname "$ENV_FILE")" && pwd)"

errors=0
refuse() {
  errors=$((errors + 1))
  echo "REFUS : $*" >&2
}

load_env "$ENV_FILE"

required() { # nom
  local value
  value="$(get "$1")"
  if [ -z "$value" ]; then
    refuse "$1 absent ou vide"
    return 1
  fi
  case "$value" in
    *change_me*)
      refuse "$1 contient encore « change_me »"
      return 1
      ;;
  esac
}

# ---- secrets ----
SECRETS="DB_PASSWORD DB_ROOT_PASSWORD IDENTITY_DB_PASSWORD BOARD_DB_PASSWORD ATTACHMENT_DB_PASSWORD
NOTIFICATION_DB_PASSWORD IMPORT_DB_PASSWORD JWT_PASSPHRASE INTERNAL_SECRET_IDENTITY_TO_BOARD
INTERNAL_SECRET_BOARD_TO_ATTACHMENT INTERNAL_SECRET_BOARD_TO_NOTIFICATION INTERNAL_SECRET_IMPORT_TO_BOARD
INTERNAL_SECRET_IMPORT_TO_ATTACHMENT SIGNUP_INVITE_SECRET"

driver="$(get STORAGE_DRIVER)"
case "$driver" in
  s3) SECRETS="$SECRETS ATTACHMENT_AWS_SECRET_ACCESS_KEY" ;;
  local) echo "ATTENTION : fichiers joints sur le disque du serveur (STORAGE_DRIVER=local) : seules les copies hors site les protègent." >&2 ;;
  *) refuse "STORAGE_DRIVER doit valoir s3 ou local" ;;
esac

vapid=""
for name in NOTIFICATION_VAPID_PUBLIC_KEY NOTIFICATION_VAPID_PRIVATE_KEY NOTIFICATION_VAPID_SUBJECT; do
  [ -z "$(get "$name")" ] || vapid=oui
done
if [ -n "$vapid" ]; then
  required NOTIFICATION_VAPID_PUBLIC_KEY || true
  required NOTIFICATION_VAPID_SUBJECT || true
  SECRETS="$SECRETS NOTIFICATION_VAPID_PRIVATE_KEY"
fi

# Sauvegardes hors site : tout ou rien. Un premier déploiement reste possible sans elles.
backups=""
for name in BACKUP_S3_REPOSITORY BACKUP_S3_ACCESS_KEY_ID BACKUP_S3_SECRET_ACCESS_KEY BACKUP_PASSWORD; do
  [ -z "$(get "$name")" ] || backups=oui
done
[ -z "$backups" ] || SECRETS="$SECRETS BACKUP_S3_SECRET_ACCESS_KEY BACKUP_PASSWORD"

seen_names=()
seen_values=()
for name in $SECRETS; do
  required "$name" || continue
  value="$(get "$name")"
  case "$value" in
    *'$'* | *[[:space:]]* | *\\*)
      refuse "$name contient « \$ », une espace ou « \\ », que docker compose pourrait transformer"
      ;;
  esac
  case "$name" in
    INTERNAL_SECRET_* | SIGNUP_INVITE_SECRET | BACKUP_PASSWORD)
      [ "${#value}" -ge 32 ] || refuse "$name doit faire au moins 32 caractères (openssl rand -hex 32)"
      ;;
  esac
  i=0
  while [ "$i" -lt "${#seen_names[@]}" ]; do
    [ "$value" != "${seen_values[$i]}" ] || refuse "$name et ${seen_names[$i]} doivent être différents"
    i=$((i + 1))
  done
  seen_names[$i]="$name"
  seen_values[$i]="$value"
done

# ---- inscription ----
case "$(get TASKORA_REGISTRATION)" in
  '' | invitation) ;;
  public)
    if [ "$(get TASKORA_PUBLIC_REGISTRATION_ACCEPTED)" != oui ]; then
      refuse "TASKORA_REGISTRATION=public ne doit pas servir sur Internet avant le lot 9 ; pour passer outre, poser TASKORA_PUBLIC_REGISTRATION_ACCEPTED=oui"
    else
      echo "ATTENTION : inscription publique, sans vérification d'e-mail ni protection contre les robots." >&2
    fi
    ;;
  *) refuse "TASKORA_REGISTRATION doit valoir invitation ou public" ;;
esac

# ---- adresse publique et certificat ----
# Noms réservés, sans certificat possible. TASKORA_DOMAINE_FICTIF=oui les admet : piles jetables de la CI seulement.
fictional() { # nom
  [ "$(get TASKORA_DOMAINE_FICTIF)" != oui ] || return 1
  [[ "$(printf '%s' "$1" | tr '[:upper:]' '[:lower:]')" =~ (^|\.)(test|example|invalid|localhost|local|lan|internal|home|example\.(com|net|org))$ ]]
}
if required TASKORA_DOMAIN; then
  domain="$(get TASKORA_DOMAIN)"
  if ! [[ "$domain" =~ ^[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+$ ]]; then
    refuse "TASKORA_DOMAIN doit être un nom de domaine seul"
  elif [[ "$domain" =~ \.[0-9]+$ ]]; then
    refuse "TASKORA_DOMAIN : une adresse IP n'est pas prise en charge, il faut un nom (docs/production.md, §2)"
  elif fictional "$domain"; then
    refuse "TASKORA_DOMAIN est encore un nom d'exemple : mettre le vrai nom du serveur"
  fi
fi
[ "$(get TASKORA_PUBLIC_URL)" = "https://$(get TASKORA_DOMAIN)" ] \
  || refuse "TASKORA_PUBLIC_URL doit valoir https://<TASKORA_DOMAIN>, sans chemin ni « / » final"
if required TASKORA_ACME_EMAIL; then
  [[ "$(get TASKORA_ACME_EMAIL)" =~ ^(internal|[^[:space:]@]+@[^[:space:]@]+\.[^[:space:]@]+)$ ]] \
    || refuse "TASKORA_ACME_EMAIL doit être une adresse e-mail"
  if [ "$(get TASKORA_DOMAINE_FICTIF)" != oui ] \
    && { [ "$(get TASKORA_ACME_EMAIL)" = internal ] || fictional "$(get TASKORA_ACME_EMAIL | sed 's/.*@//')"; }; then
    refuse "TASKORA_ACME_EMAIL doit être une vraie adresse e-mail"
  fi
fi

# ---- images ----
if required TASKORA_IMAGE_PREFIX; then
  [[ "$(get TASKORA_IMAGE_PREFIX)" =~ ^[a-z0-9.-]+(:[0-9]+)?(/[a-z0-9._-]+)+$ ]] \
    || refuse "TASKORA_IMAGE_PREFIX : registre et chemin en minuscules, sans étiquette (ghcr.io/<compte>/taskora)"
fi

# ---- fichiers compose et profils ----
files="$(get COMPOSE_FILE)"
case ":$files:" in
  :docker-compose.yml:*:docker-compose.prod.yml:*) ;;
  *) refuse "COMPOSE_FILE doit commencer par docker-compose.yml et contenir docker-compose.prod.yml" ;;
esac
for file in $(printf '%s' "$files" | tr ':' ' '); do
  case "$file" in
    docker-compose.yml | docker-compose.prod.yml | docker-compose.prod.attachment-local.yml) ;;
    docker-compose.attachment-s3.yml | docker-compose.attachment-local.yml) ;;
    docker-compose.import-egress.yml | docker-compose.notification-egress.yml) ;;
    docker-compose.images.yml) ;;
    *) refuse "COMPOSE_FILE contient un fichier non admis en production : $file" ;;
  esac
done
has_file() { case ":$files:" in *":$1:"*) return 0 ;; *) return 1 ;; esac; }
has_file docker-compose.images.yml || refuse "COMPOSE_FILE doit contenir docker-compose.images.yml"
if [ "$driver" = s3 ]; then
  has_file docker-compose.attachment-s3.yml && ! has_file docker-compose.attachment-local.yml \
    || refuse "COMPOSE_FILE : avec STORAGE_DRIVER=s3, docker-compose.attachment-s3.yml et non attachment-local"
elif [ "$driver" = local ]; then
  has_file docker-compose.attachment-local.yml && has_file docker-compose.prod.attachment-local.yml \
    || refuse "COMPOSE_FILE : avec STORAGE_DRIVER=local, ajouter docker-compose.attachment-local.yml et docker-compose.prod.attachment-local.yml"
fi

profiles=",$(get COMPOSE_PROFILES),"
for profile in identity board attachment notification import gateway; do
  case "$profiles" in
    *",$profile,"*) ;;
    *) refuse "COMPOSE_PROFILES : profil $profile absent" ;;
  esac
done
case "$profiles" in *,quality,*) refuse "COMPOSE_PROFILES : le profil quality ne va pas en production" ;; esac

case "$(get API_GATEWAY_UPSTREAM)" in
  '' | gateway:8080) ;;
  *) refuse "API_GATEWAY_UPSTREAM doit rester gateway:8080 : sans la gateway, aucune limite de connexion" ;;
esac
per_ip="$(get TASKORA_LOGIN_MAX_FAILURES_PER_IP)"
[[ "${per_ip:-30}" =~ ^[1-9][0-9]*$ ]] || refuse "TASKORA_LOGIN_MAX_FAILURES_PER_IP doit être un entier positif"

for name in NOTIFICATION_INTERNAL_URL STORAGE_INTERNAL_URL; do
  [ "$(get "$name")" = http://web:8088 ] || refuse "$name doit valoir http://web:8088"
done

# ---- stockage S3 ----
if [ "$driver" = s3 ]; then
  for name in AWS_S3_BUCKET AWS_S3_REGION ATTACHMENT_AWS_ACCESS_KEY_ID; do
    required "$name" || true
  done
  required TASKORA_STORAGE_ORIGIN || true
  [[ "$(get AWS_S3_PREFIX)" =~ ^[A-Za-z0-9._/-]*$ ]] || refuse "AWS_S3_PREFIX : lettres, chiffres, « . », « _ », « - » et « / »"
fi
# Recopiée dans la CSP de nginx : des origines seules, sans chemin ni autre caractère.
origins="$(get TASKORA_STORAGE_ORIGIN)"
for origin in $origins; do
  [[ "$origin" =~ ^https://[A-Za-z0-9.-]+(:[0-9]+)?$ ]] \
    || refuse "TASKORA_STORAGE_ORIGIN : liste d'origines https://hôte[:port], séparées par une espace"
done
public_url="$(get AWS_S3_PUBLIC_URL)"
if [ -n "$public_url" ]; then
  public_origin="$(printf '%s' "$public_url" | sed -n 's#^\(https://[^/]*\).*#\1#p')"
  case " $origins " in
    *" ${public_origin:-aucune} "*) ;;
    *) refuse "TASKORA_STORAGE_ORIGIN doit contenir l'origine de AWS_S3_PUBLIC_URL" ;;
  esac
fi

# ---- sauvegardes hors site et surveillance (docs/production.md) ----
if [ -n "$backups" ]; then
  required BACKUP_S3_ACCESS_KEY_ID || true
  if required BACKUP_S3_REPOSITORY; then
    [[ "$(get BACKUP_S3_REPOSITORY)" =~ ^s3:https?://[A-Za-z0-9.-]+(:[0-9]+)?/[A-Za-z0-9._/-]+$ ]] \
      || refuse "BACKUP_S3_REPOSITORY doit s'écrire s3:https://<hôte>/<bucket>/<dossier>"
    case "$(get BACKUP_S3_REPOSITORY)" in
      s3:http://*) echo "ATTENTION : BACKUP_S3_REPOSITORY sans TLS (les copies restent chiffrées)." >&2 ;;
    esac
  fi
  [ -n "$(get BACKUP_PING_URL)" ] \
    || echo "ATTENTION : BACKUP_PING_URL vide, l'arrêt des sauvegardes hors site ne préviendra personne." >&2
else
  echo "ATTENTION : production SANS SAUVEGARDE HORS SITE (BACKUP_*) : la perte du serveur perd la base$([ "$driver" != local ] || echo " et les fichiers joints")." >&2
fi
[ -n "$(get MONITOR_PING_URL)" ] \
  || echo "ATTENTION : production SANS ALERTE (MONITOR_PING_URL) : une panne ne préviendra personne." >&2
for name in BACKUP_PING_URL MONITOR_PING_URL; do
  value="$(get "$name")"
  [ -z "$value" ] || ping_url_valid "$value" || refuse "$name doit être une adresse https:// sans « ? » ni guillemet"
done
if [ -n "$(get BACKUP_PING_URL)" ] && [ "$(get BACKUP_PING_URL)" = "$(get MONITOR_PING_URL)" ]; then
  refuse "BACKUP_PING_URL et MONITOR_PING_URL doivent être différentes : un signal masquerait l'autre"
fi
for name in BACKUP_KEEP_DAILY BACKUP_KEEP_WEEKLY BACKUP_KEEP_MONTHLY BACKUP_LOCAL_KEEP BACKUP_LOCAL_MAX_DAYS \
  MONITOR_DISK_PERCENT MONITOR_MEMORY_PERCENT MONITOR_CERT_DAYS MONITOR_BACKUP_MAX_HOURS MONITOR_VERIFY_MAX_DAYS; do
  (number "$name" 1 > /dev/null 2>&1) || refuse "$name doit être un entier positif"
done

# ---- informations légales (format : mise-en-production.md, lot 6) ----
if required TASKORA_LEGAL_FILE; then
  legal="$(get TASKORA_LEGAL_FILE)"
  case "$legal" in /*) ;; *) legal="$ENV_DIR/$legal" ;; esac
  if ! command -v jq > /dev/null; then
    refuse "jq est nécessaire pour contrôler legal.json"
  elif [ ! -f "$legal" ] || [ ! -r "$legal" ] || ! jq -e 'type == "object"' "$legal" > /dev/null 2>&1; then
    refuse "legal.json (TASKORA_LEGAL_FILE) absent, illisible ou n'est pas un objet JSON"
  else
    for field in editorName editorAddress contactEmail publicationDirector hostName hostAddress hostContact \
      logRetention backupRetention legalBasis supervisoryAuthority dataCountry requestDelay; do
      # Seule exception : l'adresse d'un éditeur non professionnel, qui l'affirme par le booléen true.
      if [ "$field" = editorAddress ] && jq -e '.nonProfessionalEditor == true
        and (.editorAddress | . == null or (type == "string" and gsub("\\s"; "") == ""))' "$legal" > /dev/null 2>&1; then
        continue
      fi
      jq -e --arg f "$field" '.[$f] | type == "string" and (gsub("\\s"; "") != "")
        and (test("à compléter|change_me"; "i") | not) and (contains("À compléter") | not)' "$legal" > /dev/null 2>&1 \
        || refuse "legal.json : champ $field absent, vide ou à compléter"
    done
  fi
fi

if [ "$errors" -ne 0 ]; then
  echo "Configuration refusée : $errors défaut(s). Rien n'est démarré." >&2
  exit 1
fi
echo "Configuration de production complète."
