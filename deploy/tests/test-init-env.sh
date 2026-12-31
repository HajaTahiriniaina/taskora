#!/bin/bash
# SC-PROD-516 : tests de deploy/init-env.sh, sans Docker ni réseau. Compatible bash 3.2 (macOS).
# Usage : deploy/tests/test-init-env.sh ; code 0 si tout est vert.
set -u -o pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
T="$(mktemp -d)" || exit 1
trap 'rm -rf "${T:?}"' EXIT
N=0
K=0
ok() { N=$((N + 1)); }
bad() {
  K=$((K + 1))
  echo "ECHEC $1"
}
ENV_FILE="$T/env"
run() { # [VAR=valeur…] -- options d'init-env.sh ; jamais de terminal
  local vars=()
  while [ "$1" != -- ]; do vars+=("$1"); shift; done
  shift
  O="$(env -i PATH="$PATH" HOME="$T" ${vars[@]+"${vars[@]}"} /bin/bash "$ROOT/deploy/init-env.sh" --sortie "$ENV_FILE" "$@" 2>&1 < /dev/null)"
  R=$?
}
passes() { if [ "$R" = 0 ]; then ok; else bad "$1 : code $R : $O"; fi; }
fails() {
  if [ "$R" != 0 ]; then ok; else bad "$1 : accepté : $O"; fi
  case "$O" in *"$2"*) ok ;; *) bad "$1 : « $2 » absent : $O" ;; esac
  if [ -e "$ENV_FILE" ]; then bad "$1 : fichier écrit"; else ok; fi
}
val() { sed -n "s/^$1=//p" "$ENV_FILE"; }
is() { if [ "$(val "$2")" = "$3" ]; then ok; else bad "$1 : $2 inattendu"; fi; }

KEYS=(ATTACHMENT_AWS_ACCESS_KEY_ID=AKIAFACTICE1 ATTACHMENT_AWS_SECRET_ACCESS_KEY=cle/factice+1
  BACKUP_S3_ACCESS_KEY_ID=AKIAFACTICE2 BACKUP_S3_SECRET_ACCESS_KEY=cle/factice+2
  BACKUP_PING_URL=https://battement.exemple.test/copies MONITOR_PING_URL=https://battement.exemple.test/serveur)
OPTIONS=(--domaine essai.duckdns.org --email moi@monsite.fr --github MonCompte --bucket mes-fichiers --region eu-west-3 --bucket-copies mes-copies)

run "${KEYS[@]}" -- "${OPTIONS[@]}"
passes "configuration S3"
is "domaine" TASKORA_DOMAIN essai.duckdns.org
is "adresse" TASKORA_PUBLIC_URL https://essai.duckdns.org
is "compte en minuscules" TASKORA_IMAGE_PREFIX ghcr.io/moncompte/taskora
is "origine" TASKORA_STORAGE_ORIGIN https://mes-fichiers.s3.eu-west-3.amazonaws.com
is "préfixe des fichiers" AWS_S3_PREFIX taskora
is "dépôt des copies" BACKUP_S3_REPOSITORY s3:https://s3.eu-west-3.amazonaws.com/mes-copies/taskora
is "clé des fichiers" ATTACHMENT_AWS_SECRET_ACCESS_KEY cle/factice+1
is "clé des copies" BACKUP_S3_SECRET_ACCESS_KEY cle/factice+2
is "inscription" TASKORA_REGISTRATION invitation
is "sujet VAPID" NOTIFICATION_VAPID_SUBJECT mailto:moi@monsite.fr
# macOS ne connaît pas « stat -c ».
case "$(ls -l "$ENV_FILE")" in -rw-------*) ok ;; *) bad "droits du fichier" ;; esac
if grep '^[A-Z].*change_me' "$ENV_FILE" > /dev/null; then bad "valeur à remplir laissée"; else ok; fi
if [ "$(val NOTIFICATION_VAPID_PUBLIC_KEY | tr -d '\n' | wc -c | tr -d ' ')" = 87 ]; then ok; else bad "clé VAPID publique"; fi
if [ "$(val NOTIFICATION_VAPID_PRIVATE_KEY | tr -d '\n' | wc -c | tr -d ' ')" = 43 ]; then ok; else bad "clé VAPID privée"; fi
# Aucun secret affiché, ni généré, ni fourni.
while IFS='=' read -r name value; do
  case "$name" in
    *PASSWORD | *PASSPHRASE | *SECRET* | *PRIVATE_KEY | *PING_URL | *ACCESS_KEY*)
      [ -n "$value" ] || continue
      case "$O" in *"$value"*) bad "$name affiché" ;; *) ok ;; esac
      ;;
  esac
done < "$ENV_FILE"
# Chaque variable du modèle est là, une seule fois.
if [ "$(sed -n 's/^\([A-Z][A-Z0-9_]*\)=.*/\1/p' "$ENV_FILE")" = "$(sed -n 's/^\([A-Z][A-Z0-9_]*\)=.*/\1/p' "$ROOT/.env.production.example")" ]; then ok; else bad "variables différentes du modèle"; fi

# Le résultat passe le contrôle, avec un legal.json complet.
cp "$ROOT/docs/legal.example.json" "$T/legal.json"
checked() { # libellé
  sed "s#^TASKORA_LEGAL_FILE=.*#TASKORA_LEGAL_FILE=$T/legal.json#" "$ENV_FILE" > "$T/controle"
  O="$(env -i PATH="$PATH" /bin/bash "$ROOT/deploy/check-config.sh" "$T/controle" 2>&1)"
  R=$?
  passes "$1"
}
checked "contrôle de la configuration S3"

# Jamais d'écrasement.
before="$(cat "$ENV_FILE")"
run "${KEYS[@]}" -- "${OPTIONS[@]}"
if [ "$R" != 0 ] && [ "$(cat "$ENV_FILE")" = "$before" ]; then ok; else bad "fichier existant écrasé"; fi
first="$(val DB_PASSWORD)"
rm "$ENV_FILE"
run "${KEYS[@]}" -- "${OPTIONS[@]}"
if [ "$(val DB_PASSWORD)" != "$first" ]; then ok; else bad "secrets identiques d'une fois à l'autre"; fi
rm "$ENV_FILE"

# Fichiers sur le serveur, sans copies.
run -- --domaine essai.duckdns.org --email moi@monsite.fr --github moncompte --fichiers-locaux
passes "fichiers locaux"
is "pilote local" STORAGE_DRIVER local
case "$(val COMPOSE_FILE)" in *docker-compose.attachment-local.yml*docker-compose.prod.yml:docker-compose.prod.attachment-local.yml:docker-compose.images.yml) ok ;; *) bad "COMPOSE_FILE local : $(val COMPOSE_FILE)" ;; esac
is "pas de copies" BACKUP_PASSWORD ""
checked "contrôle de la configuration locale"
rm "$ENV_FILE"

# Refus : valeur manquante ou invalide, rien n'est écrit.
run "${KEYS[@]}" -- --domaine essai.duckdns.org --email moi@monsite.fr --github moncompte
fails "bucket manquant" "--bucket"
run -- "${OPTIONS[@]}"
fails "clés manquantes" ATTACHMENT_AWS_ACCESS_KEY_ID
run "${KEYS[@]}" -- "${OPTIONS[@]}" --domaine 203.0.113.7
fails "adresse IP" "--domaine"
run "${KEYS[@]}" -- "${OPTIONS[@]}" --bucket 'a b'
fails "bucket invalide" "--bucket"
run "${KEYS[@]}" -- "${OPTIONS[@]}" --bucket-copies mes-fichiers
fails "même bucket" "--bucket-copies"
run "${KEYS[@]}" ATTACHMENT_AWS_SECRET_ACCESS_KEY='a$b' -- "${OPTIONS[@]}"
fails "clé que compose transformerait" ATTACHMENT_AWS_SECRET_ACCESS_KEY
run -- --inconnue
fails "option inconnue" "usage"

echo "init-env : $N OK, $K échec(s)"
[ "$K" = 0 ] && [ "$N" -gt 0 ]
